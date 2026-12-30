package com.example.engine

import com.example.data.ColorLookPreset
import com.example.data.UpscalerMode
import com.example.data.VideoEnhanceConfig
import com.example.data.VideoScaleMode
import kotlin.math.abs

/**
 * Compile-time feature selection for the fused present shader.
 *
 * The present pass is the one shader that runs on every pixel of every displayed frame, so its
 * effects are compiled in as `#define`s instead of being branch-guarded by uniforms: a disabled
 * effect costs exactly zero instructions, and only the handful of distinct combinations the user
 * actually selects are ever compiled (see [PresentShaderSource]).
 */
data class PresentShaderKey(
    val useCas: Boolean = false,
    val useAnime4k: Boolean = false,
    val useDeband: Boolean = false,
    val useHdrToneMap: Boolean = false,
    val colorLook: ColorLookPreset = ColorLookPreset.NONE
) {
    /** Short, stable cache key (also used in shader-variant log lines). */
    val variantId: String
        get() = buildString {
            append(if (useCas) 'c' else '-')
            append(if (useAnime4k) 'a' else '-')
            append(if (useDeband) 'd' else '-')
            append(if (useHdrToneMap) 'h' else '-')
            append(colorLook.ordinal)
        }

    val isBase: Boolean get() = this == BASE

    /** The `#define` preamble passed to the shader compiler ahead of the fragment source. */
    val defines: String
        get() = buildString {
            append("#define ENABLE_CAS ").append(if (useCas) 1 else 0).append('\n')
            append("#define ENABLE_ANIME4K ").append(if (useAnime4k) 1 else 0).append('\n')
            append("#define ENABLE_DEBAND ").append(if (useDeband) 1 else 0).append('\n')
            append("#define ENABLE_HDR_TONEMAP ").append(if (useHdrToneMap) 1 else 0).append('\n')
            append("#define COLOR_LOOK_PRESET ").append(colorLook.ordinal).append('\n')
        }

    companion object {
        val BASE = PresentShaderKey()

        /**
         * Effective key for a frame. [enhance] must already have thermal shedding applied
         * (see [ThermalPostFx.shed]); [hdrSource] is true when ExoPlayer reported PQ/HLG transfer
         * for the current track.
         */
        fun forConfig(enhance: VideoEnhanceConfig, hdrSource: Boolean): PresentShaderKey {
            val clean = enhance.sanitized()
            return PresentShaderKey(
                // NEURAL_SR replaces the source texture with the TFLite 2x frame when its model is
                // installed; the CAS stage then adds the same light sharpening as the fallback path,
                // so both variants share the compiled CAS defines.
                useCas = clean.upscalerMode == UpscalerMode.CAS_SHARP ||
                    clean.upscalerMode == UpscalerMode.NEURAL_SR,
                useAnime4k = clean.upscalerMode == UpscalerMode.ANIME4K_LITE,
                useDeband = clean.debandEnabled,
                useHdrToneMap = hdrSource && clean.hdrToneMapEnabled,
                colorLook = clean.colorLook
            )
        }
    }
}

/** Builds the final fragment source for a present-shader variant. */
object PresentShaderSource {
    fun fragmentSource(key: PresentShaderKey): String =
        key.defines + OpticalFlowShaders.MCFI_WARP_PRESENT_FS
}

/**
 * Ambient glow (Ambilight) policy and constants.
 *
 * The glow only makes sense when there are letterbox pillars to paint into: FIT mode with a video
 * aspect that actually differs from the viewport aspect. When the video fills the screen the pass is
 * skipped entirely, so it costs nothing in the common case.
 */
object AmbientGlow {
    const val DOWNSAMPLE_W = 16
    const val DOWNSAMPLE_H = 9
    /** Weight of the newest frame in the temporal EMA: 0.85 * previous + 0.15 * current. */
    const val EMA_CURRENT_WEIGHT = 0.15f
    const val MIN_ASPECT_DIFFERENCE = 0.05f

    fun shouldRender(
        enabled: Boolean,
        scaleMode: VideoScaleMode,
        videoAspect: Float,
        viewAspect: Float
    ): Boolean {
        if (!enabled || scaleMode != VideoScaleMode.FIT) return false
        if (videoAspect <= 0f || viewAspect <= 0f) return false
        return abs(videoAspect - viewAspect) > MIN_ASPECT_DIFFERENCE
    }
}
