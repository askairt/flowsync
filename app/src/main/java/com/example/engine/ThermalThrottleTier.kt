package com.example.engine

import com.example.data.UpscalerMode
import com.example.data.VideoEnhanceConfig

/**
 * Device thermal pressure, mapped to the interpolation work the engine is allowed to do.
 *
 * Pure Kotlin on purpose: [fromThermalStatus] takes the raw `PowerManager` status integer, so the
 * mapping is unit-testable on the JVM without touching the Android thermal APIs.
 */
enum class ThermalThrottleTier(
    val label: String,
    /** Run the fine refinement level of the coarse-to-fine matcher. */
    val allowsFineLevel: Boolean,
    /** Frame interpolation (motion compensated synthesis) is permitted at all. */
    val allowsInterpolation: Boolean,
    /** Expensive post-FX (Anime4K-lite, debanding, ambient glow) may run. */
    val allowsPostEffects: Boolean
) {
    /** Full 2-level coarse-to-fine GPU flow. */
    NONE("Full 2-level", allowsFineLevel = true, allowsInterpolation = true, allowsPostEffects = true),

    /** Coarse level only: the fine pass is skipped to cut GPU time roughly in half. */
    MODERATE("Coarse flow only", allowsFineLevel = false, allowsInterpolation = true, allowsPostEffects = false),

    /** Native passthrough: no flow, no interpolation, until the device cools down. */
    SEVERE("Native passthrough", allowsFineLevel = false, allowsInterpolation = false, allowsPostEffects = false);

    companion object {
        // Mirrors PowerManager.THERMAL_STATUS_* without importing android.os.
        private const val STATUS_NONE = 0
        private const val STATUS_LIGHT = 1
        private const val STATUS_MODERATE = 2
        private const val STATUS_SEVERE = 3
        private const val STATUS_CRITICAL = 4
        private const val STATUS_EMERGENCY = 5
        private const val STATUS_SHUTDOWN = 6

        /** Maps a `PowerManager.getCurrentThermalStatus()` value (or a listener callback). */
        fun fromThermalStatus(status: Int): ThermalThrottleTier = when (status) {
            STATUS_NONE, STATUS_LIGHT -> NONE
            STATUS_MODERATE -> MODERATE
            STATUS_SEVERE, STATUS_CRITICAL, STATUS_EMERGENCY, STATUS_SHUTDOWN -> SEVERE
            // Unknown / future values must never silently disable interpolation.
            else -> NONE
        }
    }
}

/**
 * Decides which post-processing effects actually run under thermal pressure.
 *
 * The user's saved [VideoEnhanceConfig] is never rewritten: shedding is applied per frame on the way
 * to the renderer, so the effects come back automatically once the device cools down.
 */
object ThermalPostFx {

    /**
     * MODERATE sheds the costly per-pixel work first (Anime4K-lite, debanding, ambient glow) while
     * keeping the cheap CAS sharpener and colour look; SEVERE drops every enhance stage.
     */
    fun shed(config: VideoEnhanceConfig, tier: ThermalThrottleTier): VideoEnhanceConfig {
        val clean = config.sanitized()
        if (tier.allowsPostEffects) return clean
        // Neural SR is the heaviest post effect of all (per-frame TFLite inference), so it sheds
        // first together with Anime4K-lite; NEURAL_SR then decodes as CAS Sharp downstream.
        val shedHeavy = clean.copy(
            upscalerMode = if (clean.upscalerMode == UpscalerMode.ANIME4K_LITE ||
                clean.upscalerMode == UpscalerMode.NEURAL_SR
            ) {
                UpscalerMode.OFF
            } else {
                clean.upscalerMode
            },
            debandEnabled = false,
            ambientGlowEnabled = false
        )
        if (tier.allowsInterpolation) return shedHeavy
        // SEVERE: native passthrough only; keep the colour look and tone-map because they are a
        // handful of ALU ops and dropping them would visibly change the picture mid-playback.
        return shedHeavy.copy(upscalerMode = UpscalerMode.OFF)
    }
}
