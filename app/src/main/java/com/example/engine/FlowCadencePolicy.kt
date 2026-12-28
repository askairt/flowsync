package com.example.engine

/**
 * Pure-JVM work-gating and anime duplicate-frame cadence policies for [SvpGlRenderer].
 */
enum class FlowWorkMode(val runsFineLevel: Boolean, val runsAnyFlow: Boolean) {
    /** Full 2-level coarse-to-fine GPU block matching (80x45 -> 160x90). */
    FULL_2L(runsFineLevel = true, runsAnyFlow = true),

    /** Coarse-only 1-level GPU flow (used under MODERATE thermals or >= 50 FPS sources). */
    COARSE_ONLY_1L(runsFineLevel = false, runsAnyFlow = true),

    /** Near-static frame pair: skip flow computation and reuse previous/zero motion. */
    SKIP_STATIC(runsFineLevel = false, runsAnyFlow = false)
}

object FlowWorkGate {
    /** Mean |prev - curr| luma threshold below which a frame pair is considered static. */
    const val STATIC_MEAN_DIFF_THRESHOLD = 0.008f

    /** Sources at or above this rate (e.g. 60 FPS on a 120 Hz panel) only need coarse 2x flow. */
    const val HIGH_FPS_COARSE_THRESHOLD = 50f

    fun decide(
        sourceFps: Float,
        thermalTier: ThermalThrottleTier,
        meanLumaDiff: Float
    ): FlowWorkMode {
        if (!thermalTier.allowsInterpolation) return FlowWorkMode.SKIP_STATIC
        if (!thermalTier.allowsFineLevel) return FlowWorkMode.COARSE_ONLY_1L
        if (meanLumaDiff.isFinite() && meanLumaDiff in 0f..<STATIC_MEAN_DIFF_THRESHOLD) {
            return FlowWorkMode.SKIP_STATIC
        }
        if (sourceFps.isFinite() && sourceFps >= HIGH_FPS_COARSE_THRESHOLD) {
            return FlowWorkMode.COARSE_ONLY_1L
        }
        return FlowWorkMode.FULL_2L
    }
}

/**
 * Tracks consecutive duplicate frames common in 2D anime animated on twos (12 unique fps in 24 fps)
 * or threes (8 unique fps in 24 fps). When a duplicate arrives, the renderer preserves the previous
 * unique frame and interpolates smoothly across the true unique pair interval instead of creating
 * a "stutter-smooth-stutter" cadence.
 */
class AnimeCadenceTracker(
    private val duplicateMeanDiffThreshold: Float = DUPLICATE_MEAN_DIFF_THRESHOLD,
    private val maxHeldDuplicates: Int = MAX_HELD_DUPLICATES
) {
    data class Decision(
        val isDuplicate: Boolean,
        val effectiveIntervalNs: Long,
        val heldDuplicateCount: Int
    )

    private var lastUniquePtsNs: Long = 0L
    private var lastEffectiveIntervalNs: Long = DEFAULT_INTERVAL_NS
    private var heldDuplicates: Int = 0

    fun reset() {
        lastUniquePtsNs = 0L
        lastEffectiveIntervalNs = DEFAULT_INTERVAL_NS
        heldDuplicates = 0
    }

    fun onFrame(ptsNs: Long, baseIntervalNs: Long, meanLumaDiff: Float): Decision {
        val safeBase = baseIntervalNs.coerceIn(MIN_INTERVAL_NS, MAX_INTERVAL_NS)
        val canTreatAsDuplicate = lastUniquePtsNs > 0L &&
            heldDuplicates < maxHeldDuplicates &&
            meanLumaDiff.isFinite() &&
            meanLumaDiff in 0f..<duplicateMeanDiffThreshold

        if (canTreatAsDuplicate) {
            heldDuplicates++
            val stretched = (safeBase * (heldDuplicates + 1)).coerceAtMost(MAX_EFFECTIVE_INTERVAL_NS)
            lastEffectiveIntervalNs = stretched
            return Decision(
                isDuplicate = true,
                effectiveIntervalNs = stretched,
                heldDuplicateCount = heldDuplicates
            )
        }

        val measuredInterval = if (lastUniquePtsNs > 0L && ptsNs > lastUniquePtsNs) {
            (ptsNs - lastUniquePtsNs).coerceIn(MIN_INTERVAL_NS, MAX_EFFECTIVE_INTERVAL_NS)
        } else {
            safeBase
        }
        lastUniquePtsNs = ptsNs
        lastEffectiveIntervalNs = measuredInterval
        heldDuplicates = 0
        return Decision(
            isDuplicate = false,
            effectiveIntervalNs = measuredInterval,
            heldDuplicateCount = 0
        )
    }

    fun currentEffectiveIntervalNs(): Long = lastEffectiveIntervalNs

    companion object {
        const val DUPLICATE_MEAN_DIFF_THRESHOLD = 0.004f
        const val MAX_HELD_DUPLICATES = 4
        const val DEFAULT_INTERVAL_NS = 41_666_667L // 24 fps
        const val MIN_INTERVAL_NS = 4_000_000L
        const val MAX_INTERVAL_NS = 120_000_000L
        const val MAX_EFFECTIVE_INTERVAL_NS = 250_000_000L
    }
}
