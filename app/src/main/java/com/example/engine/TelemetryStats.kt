package com.example.engine

import kotlin.math.abs

/**
 * Fixed-bucket FPS sampler for the optical telemetry HUD.
 *
 * The renderer used to flush a sample on the first frame *after* 300 ms of wall time and divide the
 * frame count by the elapsed time. Because the check runs only once per rendered frame, the bucket
 * length varied by one frame period every time (300–316 ms at 120 Hz, 300–321 ms at 48 fps), which
 * injected a few percent of noise into every sample with no smoothing at all — visible as a jagged
 * sparkline. This class keeps the same measurement but:
 *
 *  - counts into a fixed bucket so consecutive samples are comparable,
 *  - never emits a sample for a bucket with zero frames (paused / buffering / seek windows), which
 *    was the source of the deep dips in the graph.
 */
class FpsWindowSampler(
    private val bucketNs: Long = DEFAULT_BUCKET_NS,
    private val historyLimit: Int = DEFAULT_HISTORY_LIMIT
) {
    private var started = false
    private var windowStartNs = 0L
    private var framesInWindow = 0
    private val samples = ArrayDeque<Float>()

    /** Adds one rendered frame; returns a completed FPS sample when the bucket closes. */
    fun onFrameRendered(nowNs: Long, isPlaying: Boolean = true): Float? {
        if (!started) {
            started = true
            windowStartNs = nowNs
            framesInWindow = 1
            return null
        }
        framesInWindow++
        val elapsedNs = nowNs - windowStartNs
        if (elapsedNs < bucketNs) return null

        val frames = framesInWindow
        val elapsed = elapsedNs
        windowStartNs = nowNs
        framesInWindow = 0

        // A bucket that only contains a couple of frames means the player was not actually running
        // (buffering, seek, pause). Reporting it would draw a false dip, so drop it instead.
        if (!isPlaying || frames < MIN_FRAMES_PER_BUCKET) return null

        val fps = frames * 1_000_000_000f / elapsed.toFloat()
        if (fps.isNaN() || fps.isInfinite()) return null
        if (samples.size >= historyLimit) samples.removeFirst()
        samples.addLast(fps)
        return fps
    }

    fun history(): List<Float> = samples.toList()

    fun reset() {
        started = false
        windowStartNs = 0L
        framesInWindow = 0
        samples.clear()
    }

    companion object {
        const val DEFAULT_BUCKET_NS = 500_000_000L
        const val DEFAULT_HISTORY_LIMIT = 28
        const val MIN_FRAMES_PER_BUCKET = 4
    }
}

/**
 * Source-cadence estimator for the SVP pipeline.
 *
 * The old estimate was an EMA over decoded-frame PTS deltas (`0.82/0.18`), so one outlier interval
 * (seek, post-buffer burst) moved it for ~10 frames. A plain median is not enough either: when a
 * decoder drops frames (measured on a 30 fps YouTube stream: PTS deltas of 33 ms and 50 ms roughly
 * 60/40), the median itself flips between 33 and 50 ms and the HUD reports 30 → 20 → 25 fps,
 * dragging target FPS and interpolation gating with it.
 *
 * This estimator reports the shortest well-supported interval of a recent window: frames can only
 * arrive *slower* than the content cadence, never faster, so the short interval is the true rate and
 * the long ones are drops. Hysteresis keeps a single stray interval from flipping the readout.
 */
class SourceCadenceEstimator(
    private val windowSize: Int = 21,
    private val switchStreak: Int = 2,
    private val toleranceFraction: Float = 0.12f,
    private val supportFraction: Float = 0.2f
) {
    private val intervals = ArrayDeque<Long>()
    private var committedNs = 0L
    private var pendingNs = 0L
    private var pendingStreak = 0

    /** Feeds one decoded-frame interval. Returns the cadence to use, in nanoseconds. */
    fun add(intervalNs: Long): Long {
        if (intervalNs !in MIN_INTERVAL_NS..MAX_INTERVAL_NS) return committedNs
        if (intervals.size >= windowSize) intervals.removeFirst()
        intervals.addLast(intervalNs)
        val mode = supportedMinIntervalNs() ?: return committedNs

        if (committedNs == 0L) {
            committedNs = mode
            return committedNs
        }
        if (abs(mode - committedNs) <= (committedNs * toleranceFraction).toLong()) {
            // Same cadence (jitter / single dropped frame) — nothing to switch to.
            pendingNs = 0L
            pendingStreak = 0
            return committedNs
        }
        if (pendingNs != 0L && abs(mode - pendingNs) <= (pendingNs * toleranceFraction).toLong()) {
            pendingStreak++
        } else {
            pendingNs = mode
            pendingStreak = 1
        }
        if (pendingStreak >= switchStreak) {
            committedNs = mode
            pendingNs = 0L
            pendingStreak = 0
        }
        return committedNs
    }

    fun cadenceNs(): Long = committedNs

    val hasEstimate: Boolean get() = committedNs > 0L

    fun sampleCount(): Int = intervals.size

    fun clear() {
        intervals.clear()
        committedNs = 0L
        pendingNs = 0L
        pendingStreak = 0
    }

    /**
     * Shortest 1 ms interval bucket with real support in the window.
     *
     * A stream cannot deliver frames *faster* than its own cadence, so the shortest well-supported
     * interval is the content frame rate; longer intervals are dropped frames. Requiring support
     * (at least [supportFraction] of the window) keeps a single duplicate/oddly-timestamped frame
     * from being reported as a faster cadence.
     */
    private fun supportedMinIntervalNs(): Long? {
        if (intervals.isEmpty()) return null
        val buckets = HashMap<Long, MutableList<Long>>()
        for (interval in intervals) {
            buckets.getOrPut(interval / 1_000_000L) { mutableListOf() }.add(interval)
        }
        val requiredSupport = maxOf(2, (intervals.size * supportFraction).toInt())
        val supported = buckets.entries.filter { it.value.size >= requiredSupport }
        if (supported.isEmpty()) return null
        val best = supported.minByOrNull { it.key } ?: return null
        return best.value.sum() / best.value.size
    }

    companion object {
        const val MIN_INTERVAL_NS = 8_000_000L
        const val MAX_INTERVAL_NS = 110_000_000L
    }
}
