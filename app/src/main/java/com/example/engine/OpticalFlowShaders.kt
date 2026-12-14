package com.example.engine

/**
 * Upgraded OpenGL ES shaders for FlowSync's SVP-style Multi-Level Pyramid MCFI pipeline.
 *
 * Tuned for Qualcomm Adreno & ARM Mali GPUs:
 * - Multi-Level Coarse-to-Fine Image Pyramid (80x45 -> 160x90 -> 320x180) tracks wide fast camera
 *   pans (up to 18% of frame width/height per frame) as well as fine object motion.
 * - Uses `highp` FP32 for all UV coordinates and motion vectors to eliminate slow-pan stepping,
 *   paired with `mediump` FP16 for pixel color & luma taps (2x ALU speed on Adreno).
 * - Computes true Bidirectional Flow (Forward prev->curr AND Backward curr->prev) and performs
 *   forward-backward consistency checking for SVP-style Single-Sided Occlusion Fill.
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
            // 5-tap pre-filtered luma reduces aliasing during coarse pyramid tracking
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

    // Pass 2b: 4-tap Box Downsample + Spatial Gradients for building coarser pyramid levels (160x90, 80x45)
    const val DOWNSAMPLE_LUMA_GRAD_FS = """
        precision mediump float;
        uniform sampler2D uSrcPyrTex;
        uniform highp vec2 uSrcTexelSize;
        varying highp vec2 vTexCoord;

        void main() {
            highp vec2 h = uSrcTexelSize * 0.5;
            mediump float y0 = texture2D(uSrcPyrTex, vTexCoord + vec2(-h.x, -h.y)).r;
            mediump float y1 = texture2D(uSrcPyrTex, vTexCoord + vec2( h.x, -h.y)).r;
            mediump float y2 = texture2D(uSrcPyrTex, vTexCoord + vec2(-h.x,  h.y)).r;
            mediump float y3 = texture2D(uSrcPyrTex, vTexCoord + vec2( h.x,  h.y)).r;
            mediump float avgY = (y0 + y1 + y2 + y3) * 0.25;

            mediump float yl = texture2D(uSrcPyrTex, vTexCoord - vec2(uSrcTexelSize.x * 2.0, 0.0)).r;
            mediump float yr = texture2D(uSrcPyrTex, vTexCoord + vec2(uSrcTexelSize.x * 2.0, 0.0)).r;
            mediump float yd = texture2D(uSrcPyrTex, vTexCoord - vec2(0.0, uSrcTexelSize.y * 2.0)).r;
            mediump float yu = texture2D(uSrcPyrTex, vTexCoord + vec2(0.0, uSrcTexelSize.y * 2.0)).r;

            mediump float gx = clamp((yr - yl) * 0.5 + 0.5, 0.0, 1.0);
            mediump float gy = clamp((yu - yd) * 0.5 + 0.5, 0.0, 1.0);
            gl_FragColor = vec4(avgY, gx, gy, 1.0);
        }
    """

    // Pass 3a: Coarse Pyramid Level (80x45) Wide Multi-Scale Block Matching + Iterative Lucas-Kanade
    // Captures large fast camera pans & action sweeps across up to 18% of screen width/height per frame.
    const val PYR_FLOW_COARSE_FS = """
        precision highp float;
        uniform sampler2D uPrevLuma;
        uniform sampler2D uCurrLuma;
        uniform highp vec2 uLevelTexelSize;
        uniform highp float uMaxFlowUv;
        uniform highp float uFlowBias;
        uniform highp float uFlowScale;
        varying highp vec2 vTexCoord;

        mediump float patchSad(highp vec2 uv, highp vec2 offset) {
            highp vec2 s = uLevelTexelSize * 1.25;
            highp vec2 t = clamp(uv + offset, vec2(0.004), vec2(0.996));
            mediump float err = abs(texture2D(uPrevLuma, uv).r - texture2D(uCurrLuma, t).r);
            err += abs(texture2D(uPrevLuma, uv + vec2( s.x, 0.0)).r - texture2D(uCurrLuma, t + vec2( s.x, 0.0)).r);
            err += abs(texture2D(uPrevLuma, uv + vec2(-s.x, 0.0)).r - texture2D(uCurrLuma, t + vec2(-s.x, 0.0)).r);
            err += abs(texture2D(uPrevLuma, uv + vec2(0.0,  s.y)).r - texture2D(uCurrLuma, t + vec2(0.0,  s.y)).r);
            err += abs(texture2D(uPrevLuma, uv + vec2(0.0, -s.y)).r - texture2D(uCurrLuma, t + vec2(0.0, -s.y)).r);
            return err * 0.2;
        }

        void tryOffset(highp vec2 uv, highp vec2 cand, inout highp vec2 bestVec, inout mediump float bestErr) {
            mediump float err = patchSad(uv, cand);
            if (err < bestErr) {
                bestErr = err;
                bestVec = cand;
            }
        }

        void main() {
            // Very slight tie-breaker only for identical noise patches (does NOT suppress slow pans)
            highp vec2 bestVec = vec2(0.0);
            mediump float bestErr = patchSad(vTexCoord, vec2(0.0)) - 0.0015;

            // Outer ring (~12% UV) + Mid ring (~6% UV) + Inner ring (~2.5% UV)
            highp float rOuter = uMaxFlowUv * 0.68;
            highp float rMid   = uMaxFlowUv * 0.34;
            highp float rInner = uLevelTexelSize.x * 2.2;

            // 8 directions at outer ring
            tryOffset(vTexCoord, vec2( rOuter, 0.0), bestVec, bestErr);
            tryOffset(vTexCoord, vec2(-rOuter, 0.0), bestVec, bestErr);
            tryOffset(vTexCoord, vec2(0.0,  rOuter * 0.85), bestVec, bestErr);
            tryOffset(vTexCoord, vec2(0.0, -rOuter * 0.85), bestVec, bestErr);
            tryOffset(vTexCoord, vec2( rOuter,  rOuter * 0.85) * 0.71, bestVec, bestErr);
            tryOffset(vTexCoord, vec2(-rOuter,  rOuter * 0.85) * 0.71, bestVec, bestErr);
            tryOffset(vTexCoord, vec2( rOuter, -rOuter * 0.85) * 0.71, bestVec, bestErr);
            tryOffset(vTexCoord, vec2(-rOuter, -rOuter * 0.85) * 0.71, bestVec, bestErr);

            // 8 directions at mid ring
            tryOffset(vTexCoord, vec2( rMid, 0.0), bestVec, bestErr);
            tryOffset(vTexCoord, vec2(-rMid, 0.0), bestVec, bestErr);
            tryOffset(vTexCoord, vec2(0.0,  rMid * 0.85), bestVec, bestErr);
            tryOffset(vTexCoord, vec2(0.0, -rMid * 0.85), bestVec, bestErr);
            tryOffset(vTexCoord, vec2( rMid,  rMid * 0.85) * 0.71, bestVec, bestErr);
            tryOffset(vTexCoord, vec2(-rMid,  rMid * 0.85) * 0.71, bestVec, bestErr);
            tryOffset(vTexCoord, vec2( rMid, -rMid * 0.85) * 0.71, bestVec, bestErr);
            tryOffset(vTexCoord, vec2(-rMid, -rMid * 0.85) * 0.71, bestVec, bestErr);

            // Local refinement diamond around best coarse match
            highp vec2 anchor = bestVec;
            tryOffset(vTexCoord, anchor + vec2( rInner, 0.0), bestVec, bestErr);
            tryOffset(vTexCoord, anchor + vec2(-rInner, 0.0), bestVec, bestErr);
            tryOffset(vTexCoord, anchor + vec2(0.0,  rInner), bestVec, bestErr);
            tryOffset(vTexCoord, anchor + vec2(0.0, -rInner), bestVec, bestErr);

            // 2-step Lucas-Kanade gradient refinement
            for (int iter = 0; iter < 2; iter++) {
                vec4 pData = texture2D(uPrevLuma, vTexCoord);
                vec4 cData = texture2D(uCurrLuma, clamp(vTexCoord + bestVec, vec2(0.002), vec2(0.998)));
                mediump float ix = (pData.g - 0.5) * 2.0 + (cData.g - 0.5);
                mediump float iy = (pData.b - 0.5) * 2.0 + (cData.b - 0.5);
                mediump float it = cData.r - pData.r;
                mediump float denom = ix * ix + iy * iy + 0.012;
                highp vec2 delta = -vec2(ix, iy) * (it / denom) * uLevelTexelSize * 0.85;
                delta = clamp(delta, -uLevelTexelSize * 1.6, uLevelTexelSize * 1.6);
                bestVec = clamp(bestVec + delta, vec2(-uMaxFlowUv), vec2(uMaxFlowUv));
            }

            mediump float finalErr = patchSad(vTexCoord, bestVec);
            mediump float conf = clamp(1.0 - finalErr * 3.2, 0.0, 1.0);
            highp vec2 normMv = clamp(bestVec / uMaxFlowUv, vec2(-1.0), vec2(1.0));
            highp vec2 enc = normMv * uFlowScale + uFlowBias;
            gl_FragColor = vec4(enc.x, enc.y, conf, clamp(finalErr * 2.5, 0.0, 1.0));
        }
    """

    // Pass 3b: Fine Pyramid Refinement (160x90 and 320x180)
    // Uses SVP-style multi-neighbor spatial predictor selection from the coarser level,
    // followed by fine local diamond search and 2-iteration sub-pixel Lucas-Kanade refinement.
    const val PYR_FLOW_REFINE_FS = """
        precision highp float;
        uniform sampler2D uPrevLuma;
        uniform sampler2D uCurrLuma;
        uniform sampler2D uCoarseFlow;
        uniform highp vec2 uLevelTexelSize;
        uniform highp vec2 uCoarseTexelSize;
        uniform highp float uSearchRadiusMul;
        uniform highp float uMaxFlowUv;
        uniform highp float uFlowBias;
        uniform highp float uFlowScale;
        varying highp vec2 vTexCoord;

        highp vec2 decodeFlow(highp vec2 raw) {
            return ((raw - uFlowBias) / uFlowScale) * uMaxFlowUv;
        }

        mediump float patchSad(highp vec2 uv, highp vec2 offset) {
            highp vec2 s = uLevelTexelSize * 1.35;
            highp vec2 t = clamp(uv + offset, vec2(0.002), vec2(0.998));
            mediump float err = abs(texture2D(uPrevLuma, uv).r - texture2D(uCurrLuma, t).r);
            err += abs(texture2D(uPrevLuma, uv + vec2( s.x, 0.0)).r - texture2D(uCurrLuma, t + vec2( s.x, 0.0)).r);
            err += abs(texture2D(uPrevLuma, uv + vec2(-s.x, 0.0)).r - texture2D(uCurrLuma, t + vec2(-s.x, 0.0)).r);
            err += abs(texture2D(uPrevLuma, uv + vec2(0.0,  s.y)).r - texture2D(uCurrLuma, t + vec2(0.0,  s.y)).r);
            err += abs(texture2D(uPrevLuma, uv + vec2(0.0, -s.y)).r - texture2D(uCurrLuma, t + vec2(0.0, -s.y)).r);
            return err * 0.2;
        }

        void tryCand(highp vec2 uv, highp vec2 cand, inout highp vec2 bestVec, inout mediump float bestErr) {
            highp vec2 c = clamp(cand, vec2(-uMaxFlowUv), vec2(uMaxFlowUv));
            mediump float err = patchSad(uv, c);
            if (err < bestErr) {
                bestErr = err;
                bestVec = c;
            }
        }

        void main() {
            // SVP-style spatial predictor candidates from coarser pyramid level (+ zero predictor)
            highp vec2 predC = decodeFlow(texture2D(uCoarseFlow, vTexCoord).rg);
            highp vec2 predL = decodeFlow(texture2D(uCoarseFlow, vTexCoord - vec2(uCoarseTexelSize.x, 0.0)).rg);
            highp vec2 predR = decodeFlow(texture2D(uCoarseFlow, vTexCoord + vec2(uCoarseTexelSize.x, 0.0)).rg);
            highp vec2 predU = decodeFlow(texture2D(uCoarseFlow, vTexCoord + vec2(0.0, uCoarseTexelSize.y)).rg);
            highp vec2 predD = decodeFlow(texture2D(uCoarseFlow, vTexCoord - vec2(0.0, uCoarseTexelSize.y)).rg);

            highp vec2 bestVec = predC;
            mediump float bestErr = patchSad(vTexCoord, predC);

            tryCand(vTexCoord, predL, bestVec, bestErr);
            tryCand(vTexCoord, predR, bestVec, bestErr);
            tryCand(vTexCoord, predU, bestVec, bestErr);
            tryCand(vTexCoord, predD, bestVec, bestErr);
            tryCand(vTexCoord, vec2(0.0), bestVec, bestErr);

            // Fine multi-ring refinement around winning predictor
            highp vec2 step1 = uLevelTexelSize * (2.2 * uSearchRadiusMul);
            highp vec2 step2 = uLevelTexelSize * (0.9 * uSearchRadiusMul);

            highp vec2 anchor1 = bestVec;
            tryCand(vTexCoord, anchor1 + vec2( step1.x, 0.0), bestVec, bestErr);
            tryCand(vTexCoord, anchor1 + vec2(-step1.x, 0.0), bestVec, bestErr);
            tryCand(vTexCoord, anchor1 + vec2(0.0,  step1.y), bestVec, bestErr);
            tryCand(vTexCoord, anchor1 + vec2(0.0, -step1.y), bestVec, bestErr);

            highp vec2 anchor2 = bestVec;
            tryCand(vTexCoord, anchor2 + vec2( step2.x, 0.0), bestVec, bestErr);
            tryCand(vTexCoord, anchor2 + vec2(-step2.x, 0.0), bestVec, bestErr);
            tryCand(vTexCoord, anchor2 + vec2(0.0,  step2.y), bestVec, bestErr);
            tryCand(vTexCoord, anchor2 + vec2(0.0, -step2.y), bestVec, bestErr);

            // 2-iteration symmetric Lucas-Kanade sub-pixel refinement
            for (int iter = 0; iter < 2; iter++) {
                vec4 pData = texture2D(uPrevLuma, vTexCoord);
                vec4 cData = texture2D(uCurrLuma, clamp(vTexCoord + bestVec, vec2(0.002), vec2(0.998)));
                mediump float ix = (pData.g - 0.5) + (cData.g - 0.5);
                mediump float iy = (pData.b - 0.5) + (cData.b - 0.5);
                mediump float it = cData.r - pData.r;
                mediump float gradSq = ix * ix + iy * iy + 0.01;
                highp vec2 lkDelta = -vec2(ix, iy) * (it / gradSq) * uLevelTexelSize * 0.9;
                lkDelta = clamp(lkDelta, -uLevelTexelSize * 1.4, uLevelTexelSize * 1.4);
                bestVec = clamp(bestVec + lkDelta, vec2(-uMaxFlowUv), vec2(uMaxFlowUv));
            }

            mediump float finalErr = patchSad(vTexCoord, bestVec);
            mediump float conf = clamp(1.0 - finalErr * 3.4, 0.0, 1.0);
            highp vec2 normMv = clamp(bestVec / uMaxFlowUv, vec2(-1.0), vec2(1.0));
            highp vec2 enc = normMv * uFlowScale + uFlowBias;
            gl_FragColor = vec4(enc.x, enc.y, conf, clamp(finalErr * 2.5, 0.0, 1.0));
        }
    """

    // Pass 4: Bidirectional Flow Regularization, Forward-Backward Occlusion Analysis & Zero-Stall Scene Cut Detection
    // Outputs:
    //   .rg = regularized forward motion vector (encoded via uFlowBias / uFlowScale)
    //   .b  = confidence (0.0 signals hard scene cut!)
    //   .a  = occlusion balance [0.0..1.0]: 0.5 = bidirectional 50/50, 0.0 = favor prev, 1.0 = favor curr
    const val FLOW_BIDIR_FUSION_FS = """
        precision highp float;
        uniform sampler2D uFwdFlowTex;
        uniform sampler2D uBwdFlowTex;
        uniform sampler2D uCoarsePrevLuma;
        uniform sampler2D uCoarseCurrLuma;
        uniform highp vec2 uFlowTexelSize;
        uniform highp float uMaxFlowUv;
        uniform highp float uSceneCutThreshold;
        uniform highp float uFlowBias;
        uniform highp float uFlowScale;
        varying highp vec2 vTexCoord;

        highp vec2 decodeFlow(highp vec2 raw) {
            return ((raw - uFlowBias) / uFlowScale) * uMaxFlowUv;
        }

        void main() {
            // Zero-stall GPU global scene-cut check on 80x45 luma level (12 distributed samples)
            mediump float globalDiff = 0.0;
            for (int sy = 0; sy < 3; sy++) {
                highp float py = 0.2 + float(sy) * 0.3;
                for (int sx = 0; sx < 4; sx++) {
                    highp float px = 0.125 + float(sx) * 0.25;
                    globalDiff += abs(
                        texture2D(uCoarsePrevLuma, vec2(px, py)).r -
                        texture2D(uCoarseCurrLuma, vec2(px, py)).r
                    );
                }
            }
            globalDiff /= 12.0;
            if (globalDiff > uSceneCutThreshold) {
                // Encode 0 vector + confidence=0.0 to signal crisp scene cut
                gl_FragColor = vec4(uFlowBias, uFlowBias, 0.0, 0.5);
                return;
            }

            vec4 c = texture2D(uFwdFlowTex, vTexCoord);
            vec4 l = texture2D(uFwdFlowTex, vTexCoord - vec2(uFlowTexelSize.x, 0.0));
            vec4 r = texture2D(uFwdFlowTex, vTexCoord + vec2(uFlowTexelSize.x, 0.0));
            vec4 d = texture2D(uFwdFlowTex, vTexCoord - vec2(0.0, uFlowTexelSize.y));
            vec4 u = texture2D(uFwdFlowTex, vTexCoord + vec2(0.0, uFlowTexelSize.y));

            highp vec2 mvC = decodeFlow(c.rg);
            highp vec2 mvL = decodeFlow(l.rg);
            highp vec2 mvR = decodeFlow(r.rg);
            highp vec2 mvD = decodeFlow(d.rg);
            highp vec2 mvU = decodeFlow(u.rg);

            // Edge-aware confidence-weighted smoothing (preserves crisp moving object edges)
            mediump float wc = c.b + 0.18;
            mediump float wl = (l.b + 0.05) * exp(-c.a * 2.0);
            mediump float wr = (r.b + 0.05) * exp(-c.a * 2.0);
            mediump float wd = (d.b + 0.05) * exp(-c.a * 2.0);
            mediump float wu = (u.b + 0.05) * exp(-c.a * 2.0);
            mediump float wSum = wc + wl + wr + wd + wu;

            highp vec2 smoothFwd = (mvC * wc + mvL * wl + mvR * wr + mvD * wd + mvU * wu) / wSum;

            // Forward-backward consistency & occlusion analysis:
            // Compare forward mv(prev->curr) against backward mv(curr->prev) at both endpoints
            highp vec2 fwdTargetUv = clamp(vTexCoord + smoothFwd, vec2(0.002), vec2(0.998));
            vec4 bwdAtTarget = texture2D(uBwdFlowTex, fwdTargetUv);
            highp vec2 mvBwdAtTarget = decodeFlow(bwdAtTarget.rg);

            vec4 bwdHere = texture2D(uBwdFlowTex, vTexCoord);
            highp vec2 mvBwdHere = decodeFlow(bwdHere.rg);

            // Consistency: mvFwd + mvBwd(x + mvFwd) should be ~0 on non-occluded pixels
            highp float fbMismatch = length(smoothFwd + mvBwdAtTarget) / max(uMaxFlowUv * 0.18, 0.001);

            // Pick best consistent vector if backward flow is more confident in disoccluded zones
            highp vec2 finalMv = smoothFwd;
            if (c.b + 0.12 < bwdHere.b && fbMismatch > 0.6) {
                finalMv = -mvBwdHere;
            }

            // Compute occlusion balance for SVP Single-Sided Occlusion Fill:
            // c.b = forward match quality (prev valid); bwdAtTarget.b = backward match quality (curr valid)
            mediump float errDiff = clamp((bwdAtTarget.b - c.b) * 1.8, -1.0, 1.0);
            mediump float occStrength = clamp(fbMismatch * 0.75, 0.0, 1.0);
            mediump float occBalance = clamp(0.5 + 0.5 * errDiff * occStrength, 0.0, 1.0);

            mediump float flowDivergence = (length(mvL - mvR) + length(mvU - mvD)) / max(uMaxFlowUv * 0.25, 0.001);
            mediump float avgConf = clamp(
                ((c.b * 2.0 + l.b + r.b + d.b + u.b) / 6.0) * (1.0 - clamp(flowDivergence * 0.25, 0.0, 0.5)),
                0.04,
                1.0
            );

            highp vec2 normMv = clamp(finalMv / uMaxFlowUv, vec2(-1.0), vec2(1.0));
            highp vec2 enc = normMv * uFlowScale + uFlowBias;
            gl_FragColor = vec4(enc.x, enc.y, avgConf, occBalance);
        }
    """

    // Pass 5: Full-Resolution Bidirectional MCFI Warp + Single-Sided SVP Occlusion Fill + Split A/B + Vector Overlay
    const val MCFI_WARP_PRESENT_FS = """
        precision highp float;
        uniform sampler2D uPrevTex;
        uniform sampler2D uCurrTex;
        uniform sampler2D uFlowTex;

        uniform float uAlpha;
        uniform float uMaxFlowUv;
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
        uniform float uIsBidirGpuFlow;
        uniform float uPictureContrast;
        uniform float uPictureSaturation;
        uniform float uPictureWarmth;
        uniform float uPictureSharpness;
        uniform highp vec2 uVideoTexelSize;

        varying highp vec2 vTexCoord;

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

            vec4 flowSample = texture2D(uFlowTex, uv);
            bool gpuSceneCut = (uIsBidirGpuFlow > 0.5) && (flowSample.b < 0.02);

            // Native passthrough or crisp Scene Cut (prevents morphing smear across hard cuts)
            if (uInterpolationEnabled < 0.5 || uSceneCut > 0.5 || gpuSceneCut) {
                bool usePrev = uAlpha < 0.5;
                mediump vec3 cutColor = usePrev ? rawPrev : rawCurr;
                gl_FragColor = vec4(applyPictureGrade(cutColor, uv, usePrev), 1.0);
                return;
            }

            // Shape phase alpha according to SVP Profile
            float shapedAlpha = mix(step(0.5, uAlpha), uAlpha, uBlendCurve);

            // Decode high-precision motion vector
            highp vec2 mv = ((flowSample.rg - uFlowBias) / uFlowScale) * uMaxFlowUv;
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

            // SVP Single-Sided Occlusion Fill (when GPU bidirectional occlusion balance is available):
            // Instead of dropping back to choppy raw frames at object edges, favor whichever warped frame
            // is un-occluded at this exact sub-frame pixel.
            mediump float blendWeight = shapedAlpha;
            mediump float occlusionMask = 0.0;

            if (uIsBidirGpuFlow > 0.5) {
                mediump float occBalance = flowSample.a; // 0.0 = favor prev, 0.5 = balanced, 1.0 = favor curr
                mediump float occBias = (occBalance - 0.5) * 2.0;
                if (occBias > 0.1) {
                    blendWeight = mix(shapedAlpha, 1.0, occBias * 0.85);
                } else if (occBias < -0.1) {
                    blendWeight = mix(shapedAlpha, 0.0, (-occBias) * 0.85);
                }
                // Only engage raw-frame artifact masking on extreme unrecoverable mismatch (e.g. transparency/cuts)
                mediump float severeErr = max(0.0, warpErr - rawErr * 0.95);
                occlusionMask = clamp((severeErr * 2.4 + (1.0 - confidence) * 0.22) * uArtifactMaskStrength, 0.0, 0.72);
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
            }

            mediump vec3 mcfiColor = mix(warpedPrev, warpedCurr, blendWeight);
            mediump vec3 fallbackBlend = mix(rawPrev, rawCurr, shapedAlpha);
            mediump vec3 fallbackNearest = (shapedAlpha < 0.5) ? rawPrev : rawCurr;
            mediump vec3 artifactSafe = mix(fallbackBlend, fallbackNearest, 0.45 * uArtifactMaskStrength);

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
}
