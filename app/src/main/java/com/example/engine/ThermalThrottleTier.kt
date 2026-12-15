package com.example.engine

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
    val allowsInterpolation: Boolean
) {
    /** Full 2-level coarse-to-fine GPU flow. */
    NONE("Full 2-level", allowsFineLevel = true, allowsInterpolation = true),

    /** Coarse level only: the fine pass is skipped to cut GPU time roughly in half. */
    MODERATE("Coarse flow only", allowsFineLevel = false, allowsInterpolation = true),

    /** Native passthrough: no flow, no interpolation, until the device cools down. */
    SEVERE("Native passthrough", allowsFineLevel = false, allowsInterpolation = false);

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
