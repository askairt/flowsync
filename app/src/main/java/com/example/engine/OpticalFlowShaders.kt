package com.example.engine

/**
 * OpenGL ES shaders for FlowSync's SVP-style MCFI pipeline.
 *
 * Tuned for Qualcomm Adreno & ARM Mali GPUs:
 * - 2-level coarse-to-fine dense block matching: an 80x45 wide LDSP/SDSP search (radius ±8 coarse
 *   px) seeds a 160x90 local refinement with two-stage parabolic sub-pixel fitting; the combined
 *   radius covers up to 10% of frame width per frame, and vectors that need more are flagged
 *   low-confidence instead of being truncated.
 * - Uses `highp` FP32 for all UV coordinates and motion vectors to eliminate slow-pan stepping,
 *   paired with `mediump` FP16 for pixel color & luma taps (2x ALU speed on Adreno).
 * - Deliberately single-direction (no bidirectional fusion): the earlier forward+backward pyramid
 *   fusion shredded warps on real Mali/Adreno devices. Occlusion confidence comes from the median
 *   pass' divergence signal instead.
 * - Supports native GLES 3.0 `RGBA16F` half-float flow textures (with seamless `RGBA8` fallback)
 *   via `uFlowBias` / `uFlowScale`.
 */
object OpticalFlowShaders {

    const val SIMPLE_QUAD_VS = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        varying highp vec2 vTexCoord;
        void main() {
            vTexCoord = aTexCoord;
            gl_Position = vec4(aPosition, 0.0, 1.0);
        }
    """

    const val EXTERNAL_OES_VS = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        uniform mat4 uTexMatrix;
        varying highp vec2 vTexCoord;
        void main() {
            vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            gl_Position = vec4(aPosition, 0.0, 1.0);
        }
    """

    const val PRESENT_ASPECT_VS = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        uniform vec2 uAspectScale;
        uniform float uManualZoom;
        uniform vec2 uPanOffset;
        varying highp vec2 vTexCoord;
        void main() {
            vTexCoord = aTexCoord;
            gl_Position = vec4(
                aPosition.x * uAspectScale.x * uManualZoom + uPanOffset.x,
                aPosition.y * uAspectScale.y * uManualZoom + uPanOffset.y,
                0.0,
                1.0
            );
        }
    """

    // Pass 1: Copy ExoPlayer SurfaceTexture (OES) into standard 2D RGBA frame texture
    const val EXTERNAL_TO_RGBA_FS = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uExternalTex;
        varying highp vec2 vTexCoord;
        void main() {
            gl_FragColor = texture2D(uExternalTex, vTexCoord);
        }
    """

    // Pass 2a: Extract Luminance + Spatial Gradients (Y, Ix, Iy, 1.0) from full-res RGB frame
    const val LUMA_GRADIENT_FS = """
        precision mediump float;
        uniform sampler2D uSourceTex;
        uniform highp vec2 uTexelSize;
        varying highp vec2 vTexCoord;

        mediump float luma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        void main() {
            // 5-tap pre-filtered luma reduces aliasing during block matching
            mediump float c  = luma(texture2D(uSourceTex, vTexCoord).rgb);
            mediump float l  = luma(texture2D(uSourceTex, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb);
            mediump float r  = luma(texture2D(uSourceTex, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb);
            mediump float d  = luma(texture2D(uSourceTex, vTexCoord - vec2(0.0, uTexelSize.y)).rgb);
            mediump float u  = luma(texture2D(uSourceTex, vTexCoord + vec2(0.0, uTexelSize.y)).rgb);

            mediump float avgY = c * 0.40 + (l + r + d + u) * 0.15;
            mediump float gx = clamp((r - l) * 0.5 + 0.5, 0.0, 1.0);
            mediump float gy = clamp((u - d) * 0.5 + 0.5, 0.0, 1.0);
            gl_FragColor = vec4(avgY, gx, gy, 1.0);
        }
    """

    // Pass 5: Full-Resolution Bidirectional MCFI Warp + Single-Sided SVP Occlusion Fill + Split A/B + Vector Overlay
    const val MCFI_WARP_PRESENT_FS = """
        precision highp float;
        uniform sampler2D uPrevTex;
        uniform sampler2D uCurrTex;
        uniform sampler2D uFlowTex;
        uniform sampler2D uCutTex;

        uniform float uCutThreshold;
        uniform float uAlpha;
        // Per-axis flow range: the 160x90 estimation grid has more vertical than horizontal
        // headroom for the same +/-16 px search radius, so one scalar wasted half of it.
        uniform highp vec2 uMaxFlowUv;
        uniform float uArtifactMaskStrength;
        uniform float uBlendCurve;
        uniform float uShutterBlur;
        uniform float uInterpolationEnabled;
        uniform float uSceneCut;
        uniform float uSplitCompare;
        uniform float uSplitPos;
        uniform float uShowVectors;
        uniform float uVectorGridCount;
        uniform float uFlowBias;
        uniform float uFlowScale;
        // Exact dimensions of uFlowTex in texels: 160x90 on the GPU fine level (BM2L), 80x45 on
        // the thermally throttled coarse-only level (BM1L), or the CPU estimator's flow grid.
        // Needed so the weighted 4-tap fetch below can address texel centres directly.
        uniform highp vec2 uFlowTexSize;
        uniform float uIsBidirGpuFlow;
        uniform float uPictureContrast;
        uniform float uPictureSaturation;
        uniform float uPictureWarmth;
        uniform float uPictureSharpness;
        uniform highp vec2 uVideoTexelSize;
        // Shared strength (0..1) for the upscaler, deband and Anime4K-lite stages.
        uniform mediump float uEnhanceStrength;
        // Colour metadata for accurate HDR EOTF / gamut mapping in hdrToneMap():
        // uColorTransfer: 0 = SDR, 1 = PQ (HDR10 / ST.2084), 2 = HLG
        // uColorSpace:    0 = BT.709, 1 = BT.2020, 2 = BT.601
        // uHdrPassthrough: >0.5 skips SDR tone-mapping when presenting to an HDR panel
        uniform int uColorTransfer;
        uniform int uColorSpace;
        uniform float uHdrPassthrough;

        varying highp vec2 vTexCoord;

        const mediump vec3 LUMA_RGB = vec3(0.2126, 0.7152, 0.0722);

        mediump vec3 applyPictureGrade(mediump vec3 color, highp vec2 uv, bool usePrevForSharp) {
            mediump vec3 c = color;
            if (uPictureSharpness > 0.01) {
                highp vec2 dx = vec2(uVideoTexelSize.x, 0.0);
                highp vec2 dy = vec2(0.0, uVideoTexelSize.y);
                mediump vec3 centerRef;
                mediump vec3 n1;
                mediump vec3 n2;
                mediump vec3 n3;
                mediump vec3 n4;
                if (usePrevForSharp) {
                    centerRef = texture2D(uPrevTex, uv).rgb;
                    n1 = texture2D(uPrevTex, clamp(uv + dx, vec2(0.001), vec2(0.999))).rgb;
                    n2 = texture2D(uPrevTex, clamp(uv - dx, vec2(0.001), vec2(0.999))).rgb;
                    n3 = texture2D(uPrevTex, clamp(uv + dy, vec2(0.001), vec2(0.999))).rgb;
                    n4 = texture2D(uPrevTex, clamp(uv - dy, vec2(0.001), vec2(0.999))).rgb;
                } else {
                    centerRef = texture2D(uCurrTex, uv).rgb;
                    n1 = texture2D(uCurrTex, clamp(uv + dx, vec2(0.001), vec2(0.999))).rgb;
                    n2 = texture2D(uCurrTex, clamp(uv - dx, vec2(0.001), vec2(0.999))).rgb;
                    n3 = texture2D(uCurrTex, clamp(uv + dy, vec2(0.001), vec2(0.999))).rgb;
                    n4 = texture2D(uCurrTex, clamp(uv - dy, vec2(0.001), vec2(0.999))).rgb;
                }
                mediump vec3 blur4 = (n1 + n2 + n3 + n4) * 0.25;
                mediump vec3 detail = clamp(centerRef - blur4, vec3(-0.18), vec3(0.18));
                c += detail * (uPictureSharpness * 1.15);
            }
            c = (c - 0.5) * uPictureContrast + 0.5;
            mediump float lumaVal = dot(c, vec3(0.2126, 0.7152, 0.0722));
            c = mix(vec3(lumaVal), c, uPictureSaturation);
            c.r += uPictureWarmth * 0.085;
            c.g += uPictureWarmth * 0.015;
            c.b -= uPictureWarmth * 0.085;
            return clamp(c, 0.0, 1.0);
        }

        // ---------------------------------------------------------------------------------------
        // v1.7.0 fused enhance stage. Every variant below is selected at COMPILE time by the
        // #define preamble (see PresentShaderKey), so a disabled effect costs zero instructions
        // and every colour/deband/CAS/tone-map calculation runs in mediump (2x FP16 throughput).
        // ---------------------------------------------------------------------------------------

#if ENABLE_HDR_TONEMAP
        // Physically-grounded HDR10 (PQ ST.2084) / HLG -> SDR pipeline (GLSL ES 1.00 safe):
        //   1. EOTF decode to linear light (PQ normalized to 203-nit SDR white, or HLG inverse OETF)
        //   2. BT.2020 -> BT.709 3x3 gamut conversion when uColorSpace == 1
        //   3. Narkowicz ACES filmic shoulder curve to compress highlights smoothly
        //   4. Linear -> sRGB OETF encode before output
        // Skipped when uHdrPassthrough > 0.5 so capable HDR panels receive the untouched signal.
        highp vec3 pqToLinearSdr(highp vec3 e) {
            highp vec3 v = clamp(e, vec3(0.0), vec3(1.0));
            const highp float m1 = 0.1593017578125;
            const highp float m2 = 78.84375;
            const highp float c1 = 0.8359375;
            const highp float c2 = 18.8515625;
            const highp float c3 = 18.6875;
            highp vec3 vp = pow(max(v, vec3(0.0)), vec3(1.0 / m2));
            highp vec3 num = max(vp - vec3(c1), vec3(0.0));
            highp vec3 den = max(vec3(c2) - c3 * vp, vec3(1e-6));
            highp vec3 nits = 10000.0 * pow(num / den, vec3(1.0 / m1));
            return max(nits / 203.0, vec3(0.0));
        }

        highp float hlgToLinearCh(highp float e) {
            highp float v = clamp(e, 0.0, 1.0);
            const highp float a = 0.17883277;
            const highp float b = 0.28466892;
            const highp float c = 0.55991073;
            if (v <= 0.5) {
                return (v * v) / 3.0;
            }
            return (exp((v - c) / a) + b) / 12.0;
        }

        highp vec3 bt2020ToBt709(highp vec3 c) {
            return max(vec3(
                 1.6605 * c.r - 0.5876 * c.g - 0.0728 * c.b,
                -0.1246 * c.r + 1.1329 * c.g - 0.0083 * c.b,
                -0.0182 * c.r - 0.1006 * c.g + 1.1187 * c.b
            ), vec3(0.0));
        }

        highp float linearToSrgbCh(highp float x) {
            highp float v = clamp(x, 0.0, 1.0);
            if (v <= 0.0031308) {
                return v * 12.92;
            }
            return 1.055 * pow(v, 1.0 / 2.4) - 0.055;
        }

        mediump vec3 hdrToneMap(mediump vec3 color) {
            if (uHdrPassthrough > 0.5) {
                return color;
            }
            highp vec3 lin;
            if (uColorTransfer == 1) {
                lin = pqToLinearSdr(color);
            } else if (uColorTransfer == 2) {
                lin = vec3(
                    hlgToLinearCh(color.r),
                    hlgToLinearCh(color.g),
                    hlgToLinearCh(color.b)
                );
            } else {
                lin = max(color, vec3(0.0)) * 1.35;
            }
            if (uColorSpace == 1) {
                lin = bt2020ToBt709(lin);
            }
            highp vec3 mapped = (lin * (2.51 * lin + 0.03)) / (lin * (2.43 * lin + 0.59) + 0.14);
            if (uColorTransfer == 1 || uColorTransfer == 2) {
                return clamp(vec3(
                    linearToSrgbCh(mapped.r),
                    linearToSrgbCh(mapped.g),
                    linearToSrgbCh(mapped.b)
                ), 0.0, 1.0);
            }
            return clamp(mapped, 0.0, 1.0);
        }
#endif

#if ENABLE_DEBAND
        // 8-bit debanding: average the four diagonal neighbours of the nearest real frame, but only
        // where the area is already flat (so real edges stay crisp), then add a sub-LSB hash dither
        // to break the last visible contour.
        mediump vec3 debandStage(mediump vec3 color, highp vec2 uv, bool usePrev) {
            highp vec2 d = uVideoTexelSize * 1.5;
            mediump vec3 n1;
            mediump vec3 n2;
            mediump vec3 n3;
            mediump vec3 n4;
            if (usePrev) {
                n1 = texture2D(uPrevTex, clamp(uv + vec2(d.x, d.y), vec2(0.001), vec2(0.999))).rgb;
                n2 = texture2D(uPrevTex, clamp(uv + vec2(-d.x, d.y), vec2(0.001), vec2(0.999))).rgb;
                n3 = texture2D(uPrevTex, clamp(uv + vec2(d.x, -d.y), vec2(0.001), vec2(0.999))).rgb;
                n4 = texture2D(uPrevTex, clamp(uv + vec2(-d.x, -d.y), vec2(0.001), vec2(0.999))).rgb;
            } else {
                n1 = texture2D(uCurrTex, clamp(uv + vec2(d.x, d.y), vec2(0.001), vec2(0.999))).rgb;
                n2 = texture2D(uCurrTex, clamp(uv + vec2(-d.x, d.y), vec2(0.001), vec2(0.999))).rgb;
                n3 = texture2D(uCurrTex, clamp(uv + vec2(d.x, -d.y), vec2(0.001), vec2(0.999))).rgb;
                n4 = texture2D(uCurrTex, clamp(uv + vec2(-d.x, -d.y), vec2(0.001), vec2(0.999))).rgb;
            }
            mediump vec3 avg = (n1 + n2 + n3 + n4) * 0.25;
            mediump float diff = dot(abs(color - avg), vec3(0.3333));
            mediump float flatness = 1.0 - smoothstep(0.020, 0.085, diff);
            mediump float strength = (0.45 + 0.55 * uEnhanceStrength) * flatness;
            mediump vec3 blended = mix(color, avg, clamp(strength, 0.0, 0.85));
            highp float hash = fract(sin(dot(floor(uv * 4096.0), vec2(12.9898, 78.233))) * 43758.5453);
            blended += (hash - 0.5) * 0.008;
            return clamp(blended, 0.0, 1.0);
        }
#endif

#if ENABLE_CAS
        // CAS Sharp (AMD contrast-adaptive sharpening): sharpen by the local high-pass difference
        // and soft-limit the result to the min/max envelope of the 5-tap neighbourhood, so edges
        // gain crispness without ringing or haloing.
        mediump vec3 casSharpen(mediump vec3 color, highp vec2 uv, bool usePrev) {
            highp vec2 dx = vec2(uVideoTexelSize.x, 0.0);
            highp vec2 dy = vec2(0.0, uVideoTexelSize.y);
            mediump vec3 n1;
            mediump vec3 n2;
            mediump vec3 n3;
            mediump vec3 n4;
            if (usePrev) {
                n1 = texture2D(uPrevTex, clamp(uv + dx, vec2(0.001), vec2(0.999))).rgb;
                n2 = texture2D(uPrevTex, clamp(uv - dx, vec2(0.001), vec2(0.999))).rgb;
                n3 = texture2D(uPrevTex, clamp(uv + dy, vec2(0.001), vec2(0.999))).rgb;
                n4 = texture2D(uPrevTex, clamp(uv - dy, vec2(0.001), vec2(0.999))).rgb;
            } else {
                n1 = texture2D(uCurrTex, clamp(uv + dx, vec2(0.001), vec2(0.999))).rgb;
                n2 = texture2D(uCurrTex, clamp(uv - dx, vec2(0.001), vec2(0.999))).rgb;
                n3 = texture2D(uCurrTex, clamp(uv + dy, vec2(0.001), vec2(0.999))).rgb;
                n4 = texture2D(uCurrTex, clamp(uv - dy, vec2(0.001), vec2(0.999))).rgb;
            }
            mediump vec3 mn = min(min(min(n1, n2), min(n3, n4)), color);
            mediump vec3 mx = max(max(max(n1, n2), max(n3, n4)), color);
            mediump vec3 avg = (n1 + n2 + n3 + n4) * 0.25;
            mediump vec3 detail = color - avg;
            mediump float sharp = mix(0.18, 1.0, clamp(uEnhanceStrength, 0.0, 1.0));
            mediump vec3 sharpened = color + detail * sharp;
            return clamp(sharpened, mn - 0.035, mx + 0.035);
        }
#endif

#if ENABLE_ANIME4K
        // Anime4K-lite: 5-tap edge steepening. Where the local contrast says "drawn line", the
        // bright side of the line is pushed brighter and the dark side darker, thinning strokes
        // the way Anime4K's line-darkening passes do - without a CNN or an extra pass.
        mediump vec3 anime4kLite(mediump vec3 color, highp vec2 uv, bool usePrev) {
            highp vec2 dx = vec2(uVideoTexelSize.x, 0.0);
            highp vec2 dy = vec2(0.0, uVideoTexelSize.y);
            mediump vec3 n1;
            mediump vec3 n2;
            mediump vec3 n3;
            mediump vec3 n4;
            if (usePrev) {
                n1 = texture2D(uPrevTex, clamp(uv + dx, vec2(0.001), vec2(0.999))).rgb;
                n2 = texture2D(uPrevTex, clamp(uv - dx, vec2(0.001), vec2(0.999))).rgb;
                n3 = texture2D(uPrevTex, clamp(uv + dy, vec2(0.001), vec2(0.999))).rgb;
                n4 = texture2D(uPrevTex, clamp(uv - dy, vec2(0.001), vec2(0.999))).rgb;
            } else {
                n1 = texture2D(uCurrTex, clamp(uv + dx, vec2(0.001), vec2(0.999))).rgb;
                n2 = texture2D(uCurrTex, clamp(uv - dx, vec2(0.001), vec2(0.999))).rgb;
                n3 = texture2D(uCurrTex, clamp(uv + dy, vec2(0.001), vec2(0.999))).rgb;
                n4 = texture2D(uCurrTex, clamp(uv - dy, vec2(0.001), vec2(0.999))).rgb;
            }
            mediump float lc = dot(color, LUMA_RGB);
            mediump float l1 = dot(n1, LUMA_RGB);
            mediump float l2 = dot(n2, LUMA_RGB);
            mediump float l3 = dot(n3, LUMA_RGB);
            mediump float l4 = dot(n4, LUMA_RGB);
            mediump float lmin = min(min(min(l1, l2), min(l3, l4)), lc);
            mediump float lmax = max(max(max(l1, l2), max(l3, l4)), lc);
            mediump float edge = smoothstep(0.035, 0.16, lmax - lmin);
            mediump float strength = edge * mix(0.30, 1.0, clamp(uEnhanceStrength, 0.0, 1.0));
            mediump vec3 result = color;
            if (lc >= lmax - 0.002) {
                result = mix(color, color * 1.16 + 0.015, strength);
            } else if (lc <= lmin + 0.002) {
                result = mix(color, color * 0.80, strength);
            } else {
                mediump float y = dot(color, LUMA_RGB);
                result = mix(color, mix(vec3(y), color, 1.10), strength * 0.6);
            }
            return clamp(result, 0.0, 1.0);
        }
#endif

#if COLOR_LOOK_PRESET > 0
        mediump vec3 applyColorLook(mediump vec3 color) {
            mediump vec3 c = color;
#if COLOR_LOOK_PRESET == 1
            // OLED Punch: deeper blacks, stronger contrast and saturation.
            c = (c - 0.5) * 1.10 + 0.5;
            mediump float y1 = dot(c, LUMA_RGB);
            c = mix(vec3(y1), c, 1.16);
            c = max(c - 0.006, vec3(0.0)) * 1.012;
#elif COLOR_LOOK_PRESET == 2
            // Anime Vibrant: punchy saturation, slightly firmer contrast.
            mediump float y2 = dot(c, LUMA_RGB);
            c = mix(vec3(y2), c, 1.32);
            c = (c - 0.5) * 1.05 + 0.5;
#elif COLOR_LOOK_PRESET == 3
            // Warm 35mm: warm highlights, gently lifted blacks, filmic saturation.
            mediump float y3 = dot(c, LUMA_RGB);
            c = mix(vec3(y3), c, 0.94);
            c = c * vec3(1.06, 1.01, 0.92) + vec3(0.022, 0.012, 0.0);
            c = (c - 0.5) * 1.04 + 0.5;
#elif COLOR_LOOK_PRESET == 4
            // Night Eye-Care: warm, dimmed, low-blue for dark-room viewing.
            mediump float y4 = dot(c, LUMA_RGB);
            c = mix(vec3(y4), c, 0.82);
            c = c * vec3(1.02, 0.93, 0.76) * 0.90;
#endif
            return clamp(c, 0.0, 1.0);
        }
#endif

        // One call site for every enhancement: tone-map -> deband -> upscaler -> colour look.
        mediump vec3 applyEnhanceStage(mediump vec3 color, highp vec2 uv, bool usePrev) {
            mediump vec3 c = color;
#if ENABLE_HDR_TONEMAP
            c = hdrToneMap(c);
#endif
#if ENABLE_DEBAND
            c = debandStage(c, uv, usePrev);
#endif
#if ENABLE_CAS
            c = casSharpen(c, uv, usePrev);
#endif
#if ENABLE_ANIME4K
            c = anime4kLite(c, uv, usePrev);
#endif
#if COLOR_LOOK_PRESET > 0
            c = applyColorLook(c);
#endif
            return clamp(c, 0.0, 1.0);
        }

        // Confidence- & divergence-weighted 4-tap bilinear motion-vector fetch (SmoothMotion-style).
        // A raw texture2D() on the flow texture averages the vectors of the four blocks around the
        // sample point with plain bilinear weights — including the blocks on the OTHER side of a
        // sharp moving silhouette (hands, hair, collars). Warping with such a blended vector tears
        // both sides of the edge towards each other. Sampling the four texel centres explicitly
        // and weighting each tap by its bilinear weight TIMES its quality (confidence, penalised
        // by the divergence/occlusion signal) lets trustworthy taps dominate the blend without any
        // extra flow pass. GLSL ES 1.00: texel centres come from uFlowTexSize, never from
        // ES 3.0-only builtins, so the shader still links cleanly on GLES 2.0.
        vec4 sampleMotionWeighted(highp vec2 uv) {
            highp vec2 texel = 1.0 / max(uFlowTexSize, vec2(1.0));
            highp vec2 grid = uv * uFlowTexSize - vec2(0.5);
            highp vec2 base = floor(grid);
            highp vec2 f = fract(grid);

            // The four surrounding flow texel centres (p00 = lower-left ... p11 = upper-right).
            highp vec2 p00 = (base + vec2(0.5, 0.5)) * texel;
            highp vec2 p10 = (base + vec2(1.5, 0.5)) * texel;
            highp vec2 p01 = (base + vec2(0.5, 1.5)) * texel;
            highp vec2 p11 = (base + vec2(1.5, 1.5)) * texel;

            vec4 t00 = texture2D(uFlowTex, p00);
            vec4 t10 = texture2D(uFlowTex, p10);
            vec4 t01 = texture2D(uFlowTex, p01);
            vec4 t11 = texture2D(uFlowTex, p11);

            // Per-tap quality: never zero (a fully silenced tap would distort the normalisation),
            // but low-confidence blocks and blocks flagged divergent/occluded barely vote. In the
            // single-direction flow every backend stores divergence/occlusion in .a; a bidirectional
            // GPU flow would store an occlusion *balance* there (0.5 = balanced), which says nothing
            // about quality, so only the confidence applies.
            mediump float q00 = max(t00.b, 0.05);
            mediump float q10 = max(t10.b, 0.05);
            mediump float q01 = max(t01.b, 0.05);
            mediump float q11 = max(t11.b, 0.05);
            if (uIsBidirGpuFlow < 0.5) {
                q00 *= clamp(1.0 - 0.75 * t00.a, 0.0, 1.0);
                q10 *= clamp(1.0 - 0.75 * t10.a, 0.0, 1.0);
                q01 *= clamp(1.0 - 0.75 * t01.a, 0.0, 1.0);
                q11 *= clamp(1.0 - 0.75 * t11.a, 0.0, 1.0);
            }

            highp float w00 = (1.0 - f.x) * (1.0 - f.y);
            highp float w10 = f.x * (1.0 - f.y);
            highp float w01 = (1.0 - f.x) * f.y;
            highp float w11 = f.x * f.y;

            // Blend the ENCODED vectors: the bias/scale mapping is linear/monotonic, so blending
            // .rg here decodes to exactly the quality-weighted mean of the decoded vectors.
            highp float wSum = w00 * q00 + w10 * q10 + w01 * q01 + w11 * q11;
            highp vec2 blendedRg =
                t00.rg * (w00 * q00) + t10.rg * (w10 * q10) +
                t01.rg * (w01 * q01) + t11.rg * (w11 * q11);
            blendedRg /= max(wSum, 1e-4);

            // Keep the per-pixel quality signals CONSERVATIVE so downstream gates never dilute:
            // the confidence collapses to ~0 on a hard cut (flowSample.b < 0.02 fallback) and the
            // divergence drives the occlusion mask — a weighted average of either would let a
            // boundary pixel sneak past a gate that every one of its taps actually failed.
            mediump float minConf = min(min(t00.b, t10.b), min(t01.b, t11.b));
            mediump float confidence = min(minConf, wSum);
            mediump float divergence = max(max(t00.a, t10.a), max(t01.a, t11.a));
            if (uIsBidirGpuFlow > 0.5) {
                // Occlusion balance is directional, not a badness score: keep the plain bilinear
                // mean so the occBias blend stays centred where the four taps disagree.
                divergence = (t00.a * w00 + t10.a * w10 + t01.a * w01 + t11.a * w11);
            }

            return vec4(blendedRg, confidence, divergence);
        }

        void main() {
            highp vec2 uv = vTexCoord;

            mediump vec3 rawPrev = texture2D(uPrevTex, uv).rgb;
            mediump vec3 rawCurr = texture2D(uCurrTex, uv).rgb;

            // Left side of Split-Screen A/B Compare: authentic un-interpolated source FPS!
            if (uSplitCompare > 0.5) {
                float distToLine = abs(uv.x - uSplitPos);
                if (distToLine < 0.0028) {
                    gl_FragColor = vec4(0.92, 0.31, 0.14, 1.0);
                    return;
                }
                if (uv.x < uSplitPos) {
                    gl_FragColor = vec4(applyPictureGrade(rawPrev, uv, true), 1.0);
                    return;
                }
            }

            // Native-frame bypass: when this VSync lands on a real decoded frame (alpha at either end
            // of its interval), when interpolation is off, or when the frame is a scene cut, skip
            // the flow fetch and the whole bidirectional warp and go straight to the enhance stage.
            // At 2x cadence that removes the flow math from roughly half of all presented frames.
            bool nativeFrame = uInterpolationEnabled < 0.5 ||
                uSceneCut > 0.5 ||
                uAlpha <= 0.02 ||
                uAlpha >= 0.98;

            if (nativeFrame) {
                bool usePrev = uAlpha < 0.5;
                mediump vec3 cutColor = usePrev ? rawPrev : rawCurr;
                mediump vec3 gradedFrame = applyPictureGrade(cutColor, uv, usePrev);
                gl_FragColor = vec4(applyEnhanceStage(gradedFrame, uv, usePrev), 1.0);
                return;
            }

            vec4 flowSample = sampleMotionWeighted(uv);
            // Confidence collapses to ~0 on a hard cut (and on very bad matches), which is a reliable
            // per-pixel cue to fall back to real frames for GPU and CPU flows alike.
            bool gpuSceneCut = flowSample.b < 0.02;
            // Frame-level cut test: a 1x1 mean |prev-curr| luma probe bails out for the WHOLE frame,
            // so well-textured parts of a cut frame are not warped across the cut.
            mediump float frameCutMean = texture2D(uCutTex, vec2(0.5, 0.5)).r;
            bool globalSceneCut = frameCutMean > uCutThreshold;

            // Crisp scene-cut passthrough (prevents morphing smear across hard cuts)
            if (gpuSceneCut || globalSceneCut) {
                bool usePrev = uAlpha < 0.5;
                mediump vec3 cutColor = usePrev ? rawPrev : rawCurr;
                mediump vec3 gradedFrame = applyPictureGrade(cutColor, uv, usePrev);
                gl_FragColor = vec4(applyEnhanceStage(gradedFrame, uv, usePrev), 1.0);
                return;
            }

            // Shape phase alpha according to SVP Profile
            // Continuous easing: a raw step() blended against uAlpha produced a ~0.1 blend-weight
            // jump at exactly uAlpha == 0.5, which shows up as a mid-interval cadence "pop".
            float shapedAlpha = mix(smoothstep(0.0, 1.0, uAlpha), uAlpha, uBlendCurve);

            // Decode high-precision motion vector (per-axis range, same bias/scale as the encoder)
            highp vec2 mv = ((flowSample.rg - uFlowBias) / uFlowScale) * uMaxFlowUv;
            // A bad tap (NaN/Inf, or an FP16 value outside the encoded range) must never tear the
            // frame: sanitize and re-clamp into the legal per-axis search window.
            if (any(notEqual(mv, mv))) {
                mv = vec2(0.0);
            }
            mv = clamp(mv / uMaxFlowUv, vec2(-1.0), vec2(1.0)) * uMaxFlowUv;
            mediump float confidence = flowSample.b;

            // Sub-pixel dead-zone only for tiny thermal noise (< 0.25 px at 1080p)
            if (length(mv) < 0.00018) {
                mv = vec2(0.0);
            }

            // Bidirectional Motion-Compensated Warping:
            highp vec2 uvPrev = clamp(uv - mv * shapedAlpha, vec2(0.001), vec2(0.999));
            highp vec2 uvCurr = clamp(uv + mv * (1.0 - shapedAlpha), vec2(0.001), vec2(0.999));

            mediump vec3 warpedPrev = texture2D(uPrevTex, uvPrev).rgb;
            mediump vec3 warpedCurr = texture2D(uCurrTex, uvCurr).rgb;

            mediump float warpErr = dot(abs(warpedPrev - warpedCurr), vec3(0.3333));
            mediump float rawErr  = dot(abs(rawPrev - rawCurr), vec3(0.3333));

            // Absolute warped-vs-warped disagreement. At a foreground/background occlusion boundary
            // (a hand crossing a high-contrast sleeve, a collar edge) one endpoint's warp resolves
            // to the occluder and the other to the background, so the two warped colours stay far
            // apart no matter how the temporal blend is weighted. Averaging them is exactly what
            // paints a smear/tear of the wrong garment there, so gate that case hard towards the
            // nearest real frame - independent of the user's artifact-mask strength.
            mediump float occlusionBoundary = smoothstep(0.16, 0.46, warpErr);

            // SVP Single-Sided Occlusion Fill (when GPU bidirectional occlusion balance is available):
            // Instead of dropping back to choppy raw frames at object edges, favor whichever warped frame
            // is un-occluded at this exact sub-frame pixel.
            mediump float blendWeight = shapedAlpha;
            mediump float occlusionMask = 0.0;

            // Speed-aware safety: a wrong vector is both more likely and far more visible on fast
            // motion, and the cheap two-frame fallback blend (rawPrev/rawCurr mix) itself ghosts there.
            // As motion approaches the search limit, push the fallback toward the NEAREST real frame
            // and raise the mask floor, trading a little smoothness for a clean edge.
            mediump float flowMagnitude = clamp(
                length(mv / max(uMaxFlowUv, vec2(0.0001))), 0.0, 1.4);
            // Thin fast limbs (hands, arms, sticks) live in the upper part of this ramp; catching them
            // earlier keeps them on the cleanest real frame instead of a warped tear.
            mediump float fastMotion = smoothstep(0.12, 0.55, flowMagnitude);

            if (uIsBidirGpuFlow > 0.5) {
                mediump float occBalance = flowSample.a; // 0.0 = favor prev, 0.5 = balanced, 1.0 = favor curr
                // Nudge the temporal blend toward the un-occluded frame instead of hard-overriding it.
                // An unconditional 0/1 override flips the result per-pixel between the two warped
                // frames wherever the occlusion estimate is noisy, which reads as patchy tearing.
                mediump float occBias = clamp((occBalance - 0.5) * 2.0, -1.0, 1.0);
                blendWeight = clamp(shapedAlpha + occBias * 0.45, 0.0, 1.0);
                // Artifact gate: combine the *relative* warp improvement with an *absolute* mismatch
                // floor and a low-confidence penalty. Relying only on max(0, warpErr - rawErr*0.95)
                // collapses to ~0 wherever the raw frames also disagree — i.e. exactly at occlusions
                // and motion boundaries — so it never masked the ghosting those pixels produce.
                mediump float absMismatch = max(0.0, warpErr - 0.05);
                mediump float severeErr = max(0.0, warpErr - rawErr * 0.95);
                occlusionMask = clamp(
                    (absMismatch * 1.4 + severeErr * 1.6 + (1.0 - confidence) * 0.5) * uArtifactMaskStrength,
                    0.0,
                    0.85
                );
                // Hard low-confidence gate: an untrustworthy vector must never be warped at full
                // weight, so force a fallback toward the nearest real frame in that case.
                occlusionMask = max(occlusionMask, 1.0 - smoothstep(0.05, 0.16, confidence));
            } else {
                mediump float divergence = flowSample.a;
                occlusionMask = clamp(
                    (warpErr * 2.6 + divergence * 0.80 + (1.0 - confidence) * 0.40) * uArtifactMaskStrength,
                    0.0,
                    0.85
                );
                if (warpErr < rawErr * 0.78) {
                    occlusionMask *= 0.40;
                }
                occlusionMask = max(occlusionMask, fastMotion * 0.55);
                // Occlusion boundaries are the one place a partially-blended pixel is always wrong.
                occlusionMask = max(occlusionMask, occlusionBoundary * 0.95);
            }

            // Hard, flow-agnostic safety gate: when warping the two interval endpoints produces
            // frames that disagree MORE than the raw frames themselves, the motion vector is actively
            // harming the picture — the classic signature of a wrong/aliased flow in repetitive or
            // low-texture regions. Fall back to the real frames there regardless of the user's
            // artifact-mask strength; this is what prevents a handful of catastrophic flow outliers
            // from turning the whole picture into shredded noise.
            mediump float hardRegression = max(0.0, warpErr - rawErr * 0.92);
            occlusionMask = max(occlusionMask, smoothstep(0.0, 0.03, hardRegression));

            mediump vec3 mcfiColor = mix(warpedPrev, warpedCurr, blendWeight);
            mediump vec3 fallbackBlend = mix(rawPrev, rawCurr, shapedAlpha);
            mediump vec3 fallbackNearest = (shapedAlpha < 0.5) ? rawPrev : rawCurr;
            mediump vec3 artifactSafe = mix(
                fallbackBlend,
                fallbackNearest,
                max(
                    max(0.45 * uArtifactMaskStrength, fastMotion * 0.85),
                    occlusionBoundary * 0.90
                )
            );

            mediump vec3 finalColor = mix(mcfiColor, artifactSafe, occlusionMask);

            // Optional 180-degree Film Shutter Blend: directional 5-tap blur strictly along motion vector mv
            if (uShutterBlur > 0.01 && length(mv) > 0.0005) {
                highp vec2 blurSpan = mv * uShutterBlur;
                highp vec2 prevShift = mv * shapedAlpha;
                highp vec2 curShift = mv * (1.0 - shapedAlpha);

                highp vec2 p1 = clamp(uv - prevShift - blurSpan * 0.45, vec2(0.001), vec2(0.999));
                highp vec2 c1 = clamp(uv + curShift - blurSpan * 0.45, vec2(0.001), vec2(0.999));
                highp vec2 p2 = clamp(uv - prevShift + blurSpan * 0.45, vec2(0.001), vec2(0.999));
                highp vec2 c2 = clamp(uv + curShift + blurSpan * 0.45, vec2(0.001), vec2(0.999));
                highp vec2 p3 = clamp(uv - prevShift - blurSpan * 0.90, vec2(0.001), vec2(0.999));
                highp vec2 c3 = clamp(uv + curShift - blurSpan * 0.90, vec2(0.001), vec2(0.999));
                highp vec2 p4 = clamp(uv - prevShift + blurSpan * 0.90, vec2(0.001), vec2(0.999));
                highp vec2 c4 = clamp(uv + curShift + blurSpan * 0.90, vec2(0.001), vec2(0.999));

                mediump vec3 s1 = mix(texture2D(uPrevTex, p1).rgb, texture2D(uCurrTex, c1).rgb, blendWeight);
                mediump vec3 s2 = mix(texture2D(uPrevTex, p2).rgb, texture2D(uCurrTex, c2).rgb, blendWeight);
                mediump vec3 s3 = mix(texture2D(uPrevTex, p3).rgb, texture2D(uCurrTex, c3).rgb, blendWeight);
                mediump vec3 s4 = mix(texture2D(uPrevTex, p4).rgb, texture2D(uCurrTex, c4).rgb, blendWeight);

                mediump vec3 shutterColor = finalColor * 0.32 + (s1 + s2) * 0.22 + (s3 + s4) * 0.12;
                finalColor = mix(finalColor, shutterColor, 1.0 - occlusionMask * 0.5);
            }

            // Lightweight in-shader picture tuning (contrast, saturation, warmth, optional sharpening)
            finalColor = applyPictureGrade(finalColor, uv, shapedAlpha < 0.5);
            // ...then the fused enhance stage (tone-map, deband, upscaler, colour look).
            finalColor = applyEnhanceStage(finalColor, uv, shapedAlpha < 0.5);

            // Optional SVP Live Motion Vector Overlay
            if (uShowVectors > 0.5) {
                vec2 gridUv = uv * vec2(uVectorGridCount, uVectorGridCount * 0.5625);
                vec2 cellCenter = (floor(gridUv) + 0.5) / vec2(uVectorGridCount, uVectorGridCount * 0.5625);
                vec2 localPos = fract(gridUv) - 0.5;

                vec4 cellFlow = texture2D(uFlowTex, cellCenter);
                highp vec2 cellMv = ((cellFlow.rg - uFlowBias) / uFlowScale) * uMaxFlowUv;
                vec2 dir = cellMv * 14.0;
                float dirLen = length(dir);

                if (dirLen > 0.03) {
                    vec2 clampedDir = dir / max(1.0, dirLen / 0.45);
                    float proj = clamp(dot(localPos, clampedDir) / max(dot(clampedDir, clampedDir), 0.0001), 0.0, 1.0);
                    float distToSeg = length(localPos - clampedDir * proj);
                    float lineMask = smoothstep(0.055, 0.02, distToSeg);
                    float occHighlight = (uIsBidirGpuFlow > 0.5) ? abs(cellFlow.a - 0.5) * 2.0 : cellFlow.a;
                    vec3 arrowColor = mix(
                        vec3(0.0, 0.90, 1.0),
                        vec3(1.0, 0.70, 0.0),
                        clamp(dirLen * 1.4 + occHighlight * 0.65, 0.0, 1.0)
                    );
                    finalColor = mix(finalColor, arrowColor, lineMask * 0.85);
                } else {
                    float dotMask = smoothstep(0.05, 0.02, length(localPos));
                    finalColor = mix(finalColor, vec3(0.0, 0.85, 1.0), dotMask * 0.25);
                }
            }

            gl_FragColor = vec4(finalColor, 1.0);
        }
    """

    // Pass 6: Component-wise 3x3 median on the fused flow field (outlier rejection).
    // This is the step the CPU estimator has always had (and why it stays clean) but the GPU path
    // was missing. A confidence-weighted average (the fusion pass) does NOT reject outliers: one
    // wild vector skews the average and shreds the warp. The median exchange network is ported
    // verbatim from qshiqshi/obs-optical-flow (GPL-2.0 reference), which also applies it per level.
    // Channel-wise median is valid on the encoded .rg because the bias/scale mapping is monotonic.
    const val FLOW_MEDIAN_FS = """
        precision highp float;
        uniform sampler2D uFlowTex;
        uniform highp vec2 uTexelSize;
        uniform highp float uFlowBias;
        uniform highp float uFlowScale;
        uniform highp vec2 uMaxFlowUv;
        varying highp vec2 vTexCoord;

        highp vec2 decodeFlow(highp vec2 raw) {
            return ((raw - uFlowBias) / uFlowScale) * uMaxFlowUv;
        }

        void main() {
            highp vec2 t = uTexelSize;
            vec4 p0 = texture2D(uFlowTex, vTexCoord + vec2(-t.x, -t.y));
            vec4 p1 = texture2D(uFlowTex, vTexCoord + vec2( 0.0, -t.y));
            vec4 p2 = texture2D(uFlowTex, vTexCoord + vec2( t.x, -t.y));
            vec4 p3 = texture2D(uFlowTex, vTexCoord + vec2(-t.x,  0.0));
            vec4 p4 = texture2D(uFlowTex, vTexCoord);
            vec4 p5 = texture2D(uFlowTex, vTexCoord + vec2( t.x,  0.0));
            vec4 p6 = texture2D(uFlowTex, vTexCoord + vec2(-t.x,  t.y));
            vec4 p7 = texture2D(uFlowTex, vTexCoord + vec2( 0.0,  t.y));
            vec4 p8 = texture2D(uFlowTex, vTexCoord + vec2( t.x,  t.y));

            // Divergence / field-smoothness measure from the raw neighbourhood, computed before the
            // median reorders the samples. Written to .a so the present pass gets the same occlusion
            // signal the CPU estimator provides (this is what removes thin edge halos / lag).
            highp vec2 c = decodeFlow(p4.rg);
            highp vec2 l = decodeFlow(p3.rg);
            highp vec2 r = decodeFlow(p5.rg);
            highp vec2 u = decodeFlow(p7.rg);
            highp vec2 d = decodeFlow(p1.rg);
            // Normalize per axis so the divergence keeps the same meaning as before the split
            // (a fraction of each axis' own search range) instead of quietly rescaling.
            highp vec2 axisRange = max(uMaxFlowUv, vec2(0.0001));
            highp vec2 dHoriz = (l - r) / axisRange;
            highp vec2 dVert = (u - d) / axisRange;
            mediump float diverg = clamp(
                (length(dHoriz) + length(dVert)) / 0.25, 0.0, 1.0);

            vec4 tmp;
            tmp = min(p1, p2); p2 = max(p1, p2); p1 = tmp;
            tmp = min(p4, p5); p5 = max(p4, p5); p4 = tmp;
            tmp = min(p7, p8); p8 = max(p7, p8); p7 = tmp;
            tmp = min(p0, p1); p1 = max(p0, p1); p0 = tmp;
            tmp = min(p3, p4); p4 = max(p3, p4); p3 = tmp;
            tmp = min(p6, p7); p7 = max(p6, p7); p6 = tmp;
            tmp = min(p1, p2); p2 = max(p1, p2); p1 = tmp;
            tmp = min(p4, p5); p5 = max(p4, p5); p4 = tmp;
            tmp = min(p7, p8); p8 = max(p7, p8); p7 = tmp;
            tmp = min(p0, p3); p3 = max(p0, p3); p0 = tmp;
            tmp = min(p5, p8); p8 = max(p5, p8); p5 = tmp;
            tmp = min(p4, p7); p7 = max(p4, p7); p4 = tmp;
            tmp = min(p3, p6); p6 = max(p3, p6); p3 = tmp;
            tmp = min(p1, p4); p4 = max(p1, p4); p1 = tmp;
            tmp = min(p2, p5); p5 = max(p2, p5); p2 = tmp;
            tmp = min(p4, p7); p7 = max(p4, p7); p4 = tmp;
            tmp = min(p4, p2); p2 = max(p4, p2); p4 = tmp;
            tmp = min(p6, p4); p4 = max(p6, p4); p6 = tmp;
            tmp = min(p4, p2); p2 = max(p4, p2); p4 = tmp;

            gl_FragColor = vec4(p4.rgb, diverg);
        }
    """

    // Pass A: pack the luma of both frames into one RGBA8 texture (R = prev, G = curr).
    // Rendering this pass at 80x45 is also the coarse-level downsample (bilinear minification).
    // The block matcher below is a direct GPU port of CpuMotionEstimator, the estimator that has
    // always produced clean results; the coarse level only widens its search cheaply.
    const val LUMA_PACK_FS = """
        precision mediump float;
        uniform sampler2D uPrevFrame;
        uniform sampler2D uCurrFrame;
        varying highp vec2 vTexCoord;
        mediump float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
        void main() {
            mediump float a = luma(texture2D(uPrevFrame, vTexCoord).rgb);
            mediump float b = luma(texture2D(uCurrFrame, vTexCoord).rgb);
            gl_FragColor = vec4(a, b, 0.0, 1.0);
        }
    """

    // Pass B: dense block-matching motion estimation — direct GPU port of CpuMotionEstimator.
    // Dense 4x4-tap SAD, zero-motion static bias, Large/Small Diamond Search (LDSP/SDSP) and
    // parabolic sub-pixel refinement, all per pixel. Output layout matches the 8-bit CPU flow
    // (bias 0.5 / scale 0.5) so the same present-pass decode path can be reused.
    const val BLOCK_MATCH_FS = """
        precision highp float;
        uniform sampler2D uLuma;
        uniform highp vec2 uTexel;
        uniform highp float uRadius;
        uniform highp float uStaticBias;
        // Per-axis encoded range: (16/160, 16/90) on the 160x90 grid
        uniform highp vec2 uMaxFlowUv;
        uniform highp float uFlowBias;
        uniform highp float uFlowScale;
        varying highp vec2 vTexCoord;

        mediump float sadAt(highp vec2 uv, highp vec2 offsetPx) {
            highp vec2 off = offsetPx * uTexel;
            mediump float e = 0.0;
            for (int j = 0; j < 4; j++) {
                for (int i = 0; i < 4; i++) {
                    highp vec2 o = vec2(float(i) - 1.5, float(j) - 1.5) * uTexel;
                    highp vec2 t = clamp(uv + off + o, vec2(0.004), vec2(0.996));
                    e += abs(texture2D(uLuma, uv + o).r - texture2D(uLuma, t).g);
                }
            }
            return e;
        }

        void tryCand(highp vec2 uv, highp vec2 candPx, inout highp vec2 bestVec, inout mediump float bestErr) {
            highp vec2 c = clamp(candPx, vec2(-uRadius), vec2(uRadius));
            mediump float e = sadAt(uv, c);
            if (e < bestErr) { bestErr = e; bestVec = c; }
        }

        void main() {
            highp vec2 uv = vTexCoord;
            highp vec2 best = vec2(0.0);
            // Zero-motion baseline with a small static bias (matches the CPU estimator).
            mediump float bestErr = sadAt(uv, vec2(0.0)) - uStaticBias;

            // Coarse Large Diamond Search (LDSP), radius-2 steps covering the full search radius.
            for (int iter = 0; iter < 9; iter++) {
                highp vec2 c = best;
                tryCand(uv, c + vec2( 0.0, -2.0), best, bestErr);
                tryCand(uv, c + vec2( 2.0,  0.0), best, bestErr);
                tryCand(uv, c + vec2( 1.0, -1.0), best, bestErr);
                tryCand(uv, c + vec2( 0.0,  2.0), best, bestErr);
                tryCand(uv, c + vec2(-1.0,  1.0), best, bestErr);
                tryCand(uv, c + vec2(-2.0,  0.0), best, bestErr);
                tryCand(uv, c + vec2(-1.0, -1.0), best, bestErr);
                tryCand(uv, c + vec2( 1.0,  1.0), best, bestErr);
                if (abs(best.x - c.x) < 0.001 && abs(best.y - c.y) < 0.001) break;
            }

            // Fine Small Diamond Search (SDSP).
            highp vec2 c2 = best;
            tryCand(uv, c2 + vec2( 0.0, -1.0), best, bestErr);
            tryCand(uv, c2 + vec2( 1.0,  0.0), best, bestErr);
            tryCand(uv, c2 + vec2( 0.0,  1.0), best, bestErr);
            tryCand(uv, c2 + vec2(-1.0,  0.0), best, bestErr);

            // Parabolic sub-pixel refinement along X and Y.
            mediump float sL = sadAt(uv, best + vec2(-1.0, 0.0));
            mediump float sR = sadAt(uv, best + vec2( 1.0, 0.0));
            mediump float sU = sadAt(uv, best + vec2(0.0, -1.0));
            mediump float sD = sadAt(uv, best + vec2(0.0,  1.0));
            highp vec2 sub = vec2(0.0);
            mediump float denomX = sL - 2.0 * bestErr + sR;
            mediump float denomY = sU - 2.0 * bestErr + sD;
            if (abs(denomX) > 0.0001) sub.x = clamp(0.5 * (sL - sR) / denomX, -0.5, 0.5);
            if (abs(denomY) > 0.0001) sub.y = clamp(0.5 * (sU - sD) / denomY, -0.5, 0.5);
            highp vec2 bestSub = best + sub;

            // Second, half-pixel parabolic pass for finer sub-pixel alignment (kills the residual
            // faint double-edge that reads as a "frame delay").
            mediump float eC = sadAt(uv, bestSub);
            mediump float eL = sadAt(uv, bestSub + vec2(-0.5, 0.0));
            mediump float eR = sadAt(uv, bestSub + vec2( 0.5, 0.0));
            mediump float eU = sadAt(uv, bestSub + vec2(0.0, -0.5));
            mediump float eD = sadAt(uv, bestSub + vec2(0.0, 0.5));
            highp vec2 sub2 = vec2(0.0);
            mediump float denom2X = eL - 2.0 * eC + eR;
            mediump float denom2Y = eU - 2.0 * eC + eD;
            if (abs(denom2X) > 0.0001) sub2.x = clamp(0.5 * (eL - eR) / denom2X, -0.5, 0.5) * 0.5;
            if (abs(denom2Y) > 0.0001) sub2.y = clamp(0.5 * (eU - eD) / denom2Y, -0.5, 0.5) * 0.5;
            highp vec2 bestRefined = bestSub + sub2;

            highp vec2 mvUv = bestRefined * uTexel;
            highp vec2 normRaw = mvUv / max(uMaxFlowUv, vec2(0.0001));
            // The flow texture can only carry +/-uMaxFlowUv per axis. A vector that needs more gets
            // truncated by the clamp below, and warping with that truncated length is exactly what
            // produces the sliding double-image on fast pans. Check each axis against its own
            // limit and drop the confidence so the present pass falls back to a real frame.
            mediump vec2 over = step(vec2(1.0), abs(normRaw));
            mediump float clipped = max(over.x, over.y);
            highp vec2 normMv = clamp(normRaw, vec2(-1.0), vec2(1.0));
            mediump float normErr = max(0.0, bestErr) / 16.0;
            mediump float conf = clamp(1.0 - normErr * 3.5, 0.0, 1.0);
            conf *= (1.0 - clipped);
            // uFlowBias/uFlowScale select the storage format: 0.5/0.5 for RGBA8, 0.0/1.0 for RGBA16F.
            gl_FragColor = vec4(normMv * uFlowScale + uFlowBias, conf, 0.5);
        }
    """

    // Pass B2: fine-level refinement of the coarse block match (true coarse-to-fine, single
    // direction - no bidirectional fusion, which is what shredded warps on Mali/Adreno).
    // The coarse level already searched the full radius on the half-resolution grid, so this pass
    // only walks a tight local diamond seeded by the upsampled coarse vector, then applies the same
    // two-stage parabolic sub-pixel fit and confidence gate as the coarse pass.
    const val BLOCK_MATCH_REFINE_FS = """
        precision highp float;
        uniform sampler2D uLuma;
        uniform sampler2D uCoarseFlow;
        uniform highp vec2 uTexel;
        uniform highp float uRadius;
        uniform highp float uStaticBias;
        uniform highp vec2 uMaxFlowUv;
        uniform highp float uFlowBias;
        uniform highp float uFlowScale;
        uniform highp float uCoarseBias;
        uniform highp float uCoarseScale;
        varying highp vec2 vTexCoord;

        mediump float sadAt(highp vec2 uv, highp vec2 offsetPx) {
            highp vec2 off = offsetPx * uTexel;
            mediump float e = 0.0;
            for (int j = 0; j < 4; j++) {
                for (int i = 0; i < 4; i++) {
                    highp vec2 o = vec2(float(i) - 1.5, float(j) - 1.5) * uTexel;
                    highp vec2 t = clamp(uv + off + o, vec2(0.004), vec2(0.996));
                    e += abs(texture2D(uLuma, uv + o).r - texture2D(uLuma, t).g);
                }
            }
            return e;
        }

        void tryCand(highp vec2 uv, highp vec2 candPx, inout highp vec2 bestVec, inout mediump float bestErr) {
            highp vec2 c = clamp(candPx, vec2(-uRadius), vec2(uRadius));
            mediump float e = sadAt(uv, c);
            if (e < bestErr) { bestErr = e; bestVec = c; }
        }

        void main() {
            highp vec2 uv = vTexCoord;

            // Upsample the coarse median through bilinear sampling, then convert its UV-space vector
            // back into fine-grid pixels. Both levels store flow in UV, so the physical scale is
            // unchanged and one decode works for either storage format.
            highp vec2 coarseRaw = texture2D(uCoarseFlow, uv).rg;
            highp vec2 coarseVecUv = ((coarseRaw - uCoarseBias) / uCoarseScale) * uMaxFlowUv;
            highp vec2 seedPx = clamp(coarseVecUv / uTexel, vec2(-uRadius), vec2(uRadius));

            highp vec2 best = seedPx;
            mediump float bestErr = sadAt(uv, best);
            // Guarantee the refinement can never do worse than not moving at all.
            mediump float zeroErr = sadAt(uv, vec2(0.0)) - uStaticBias;
            if (zeroErr < bestErr) { best = vec2(0.0); bestErr = zeroErr; }

            // Tight Large Diamond Search (radius-2 steps) around the coarse seed.
            for (int iter = 0; iter < 4; iter++) {
                highp vec2 c = best;
                tryCand(uv, c + vec2( 0.0, -2.0), best, bestErr);
                tryCand(uv, c + vec2( 2.0,  0.0), best, bestErr);
                tryCand(uv, c + vec2( 1.0, -1.0), best, bestErr);
                tryCand(uv, c + vec2( 0.0,  2.0), best, bestErr);
                tryCand(uv, c + vec2(-1.0,  1.0), best, bestErr);
                tryCand(uv, c + vec2(-2.0,  0.0), best, bestErr);
                tryCand(uv, c + vec2(-1.0, -1.0), best, bestErr);
                tryCand(uv, c + vec2( 1.0,  1.0), best, bestErr);
                if (abs(best.x - c.x) < 0.001 && abs(best.y - c.y) < 0.001) break;
            }

            // Wrong-basin escape: on fast pans the half-resolution seed can land on a periodic
            // structure or an occluder, and a local refinement can never leave that basin. If the
            // seeded result is not clearly better than standing still, redo the wide diamond search
            // from zero on this pixel only (rare, so the cost is negligible).
            if (bestErr > zeroErr * 2.2) {
                best = vec2(0.0);
                bestErr = zeroErr;
                for (int iter = 0; iter < 6; iter++) {
                    highp vec2 c0 = best;
                    tryCand(uv, c0 + vec2( 0.0, -2.0), best, bestErr);
                    tryCand(uv, c0 + vec2( 2.0,  0.0), best, bestErr);
                    tryCand(uv, c0 + vec2( 1.0, -1.0), best, bestErr);
                    tryCand(uv, c0 + vec2( 0.0,  2.0), best, bestErr);
                    tryCand(uv, c0 + vec2(-1.0,  1.0), best, bestErr);
                    tryCand(uv, c0 + vec2(-2.0,  0.0), best, bestErr);
                    tryCand(uv, c0 + vec2(-1.0, -1.0), best, bestErr);
                    tryCand(uv, c0 + vec2( 1.0,  1.0), best, bestErr);
                    if (abs(best.x - c0.x) < 0.001 && abs(best.y - c0.y) < 0.001) break;
                }
            }

            highp vec2 c2 = best;
            tryCand(uv, c2 + vec2( 0.0, -1.0), best, bestErr);
            tryCand(uv, c2 + vec2( 1.0,  0.0), best, bestErr);
            tryCand(uv, c2 + vec2( 0.0,  1.0), best, bestErr);
            tryCand(uv, c2 + vec2(-1.0,  0.0), best, bestErr);

            mediump float sL = sadAt(uv, best + vec2(-1.0, 0.0));
            mediump float sR = sadAt(uv, best + vec2( 1.0, 0.0));
            mediump float sU = sadAt(uv, best + vec2(0.0, -1.0));
            mediump float sD = sadAt(uv, best + vec2(0.0,  1.0));
            highp vec2 sub = vec2(0.0);
            mediump float denomX = sL - 2.0 * bestErr + sR;
            mediump float denomY = sU - 2.0 * bestErr + sD;
            if (abs(denomX) > 0.0001) sub.x = clamp(0.5 * (sL - sR) / denomX, -0.5, 0.5);
            if (abs(denomY) > 0.0001) sub.y = clamp(0.5 * (sU - sD) / denomY, -0.5, 0.5);
            highp vec2 bestSub = best + sub;

            mediump float eC = sadAt(uv, bestSub);
            mediump float eL = sadAt(uv, bestSub + vec2(-0.5, 0.0));
            mediump float eR = sadAt(uv, bestSub + vec2( 0.5, 0.0));
            mediump float eU = sadAt(uv, bestSub + vec2(0.0, -0.5));
            mediump float eD = sadAt(uv, bestSub + vec2(0.0, 0.5));
            highp vec2 sub2 = vec2(0.0);
            mediump float denom2X = eL - 2.0 * eC + eR;
            mediump float denom2Y = eU - 2.0 * eC + eD;
            if (abs(denom2X) > 0.0001) sub2.x = clamp(0.5 * (eL - eR) / denom2X, -0.5, 0.5) * 0.5;
            if (abs(denom2Y) > 0.0001) sub2.y = clamp(0.5 * (eU - eD) / denom2Y, -0.5, 0.5) * 0.5;
            highp vec2 bestRefined = bestSub + sub2;

            highp vec2 mvUv = bestRefined * uTexel;
            highp vec2 normRaw = mvUv / max(uMaxFlowUv, vec2(0.0001));
            mediump vec2 over = step(vec2(1.0), abs(normRaw));
            mediump float clipped = max(over.x, over.y);
            highp vec2 normMv = clamp(normRaw, vec2(-1.0), vec2(1.0));
            mediump float normErr = max(0.0, bestErr) / 16.0;
            mediump float conf = clamp(1.0 - normErr * 3.5, 0.0, 1.0);
            conf *= (1.0 - clipped);
            gl_FragColor = vec4(normMv * uFlowScale + uFlowBias, conf, 0.5);
        }
    """

    // Pass C: 1x1 frame-level cut probe. Averages |prev - curr| luma over a 16-tap stratified grid
    // of the packed luma texture (R = prev, G = curr) so the present pass can reject interpolation
    // for the whole frame across a hard cut. One 1x1 draw + one texture fetch per output pixel.
    const val CUT_MEAN_FS = """
        precision highp float;
        uniform sampler2D uLuma;
        varying highp vec2 vTexCoord;
        void main() {
            mediump float acc = 0.0;
            for (int j = 0; j < 4; j++) {
                for (int i = 0; i < 4; i++) {
                    highp vec2 p = (vec2(float(i), float(j)) + 0.5) / 4.0;
                    vec4 s = texture2D(uLuma, p);
                    acc += abs(s.r - s.g);
                }
            }
            mediump float mean = acc / 16.0;
            gl_FragColor = vec4(mean, mean, mean, 1.0);
        }
    """

    // v1.7.0 Ambient glow (Ambilight), pass 1: downsample the current frame to 16x9 and blend it
    // with the previous glow (temporal EMA 0.85 * prev + 0.15 * curr) so hard cuts breathe instead
    // of strobing. Sampling 9 taps per cell is plenty at this resolution; the whole pass is < 0.05 ms.
    const val AMBIENT_DOWNSAMPLE_FS = """
        precision mediump float;
        uniform sampler2D uFrameTex;
        uniform sampler2D uPrevGlowTex;
        uniform mediump float uEmaCurrent;
        uniform highp vec2 uFrameTexel;
        varying highp vec2 vTexCoord;

        void main() {
            // 3x3 box around the cell centre (16x9 cells over the whole frame).
            mediump vec3 acc = vec3(0.0);
            for (int j = -1; j <= 1; j++) {
                for (int i = -1; i <= 1; i++) {
                    highp vec2 p = clamp(
                        vTexCoord + vec2(float(i) * uFrameTexel.x * 24.0, float(j) * uFrameTexel.y * 24.0),
                        vec2(0.002),
                        vec2(0.998)
                    );
                    acc += texture2D(uFrameTex, p).rgb;
                }
            }
            mediump vec3 current = acc / 9.0;
            mediump vec3 previous = texture2D(uPrevGlowTex, vTexCoord).rgb;
            mediump vec3 mixed = previous * (1.0 - uEmaCurrent) + current * uEmaCurrent;
            gl_FragColor = vec4(mixed, 1.0);
        }
    """

    // v1.7.0 Ambient glow, pass 2: stretch the 16x9 glow over the whole viewport behind the video
    // quad with a soft vignette falloff, so the letterbox bars pick up the picture's colour.
    const val AMBIENT_PRESENT_FS = """
        precision mediump float;
        uniform sampler2D uGlowTex;
        uniform mediump float uGlowIntensity;
        varying highp vec2 vTexCoord;

        void main() {
            mediump vec3 glow = texture2D(uGlowTex, vTexCoord).rgb;
            highp vec2 centered = vTexCoord - vec2(0.5);
            mediump float falloff = 1.0 - smoothstep(0.28, 0.78, length(centered));
            // Lift the glow so dim scenes still show a hint of colour, then scale by the user's
            // intensity and the vignette.
            mediump vec3 lifted = pow(max(glow, vec3(0.0)), vec3(0.8));
            mediump vec3 outColor = lifted * falloff * uGlowIntensity * 0.9 + vec3(0.010, 0.012, 0.016);
            gl_FragColor = vec4(clamp(outColor, 0.0, 1.0), 1.0);
        }
    """

    // Experimental neural SR input stage: plain bilinear copy of the current frame texture into
    // the TFLite model's input resolution (see SvpGlRenderer.renderNeuralSrFrame).
    const val SR_COPY_FS = """
        precision mediump float;
        uniform sampler2D uTex;
        varying highp vec2 vTexCoord;
        void main() {
            gl_FragColor = texture2D(uTex, vTexCoord);
        }
    """
}
