package com.example.engine

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import com.example.data.AudioEnhancementConfig
import kotlin.math.roundToInt

/**
 * Thin, fail-soft wrapper around the platform audio effects (Equalizer / BassBoost /
 * LoudnessEnhancer) attached to ExoPlayer's audio session.
 *
 * Emulators, some USB/TV outputs and a handful of OEM HALs reject one or more of these
 * effects (IllegalArgumentException / UnsupportedOperationException / RuntimeException).
 * Every call is therefore guarded and a missing effect is simply skipped, so playback is
 * never interrupted by a failed EQ.
 */
class AudioEnhancementController {

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var attachedSessionId: Int = SESSION_UNSET

    /** Which effects actually opened on this device/session, for the UI footnote. */
    var supportsEqualizer: Boolean = false
        private set
    var supportsBassBoost: Boolean = false
        private set
    var supportsLoudness: Boolean = false
        private set

    val isSupported: Boolean
        get() = supportsEqualizer || supportsBassBoost || supportsLoudness

    /** Hardware band count reported by the equalizer (0 when unavailable). */
    val deviceBandCount: Int
        get() = runCatching { equalizer?.numberOfBands?.toInt() ?: 0 }.getOrDefault(0)

    fun attach(sessionId: Int, config: AudioEnhancementConfig) {
        if (sessionId <= SESSION_UNSET) {
            release()
            return
        }
        if (sessionId == attachedSessionId && isSupported) {
            applyConfig(config)
            return
        }
        release()
        attachedSessionId = sessionId

        runCatching { Equalizer(0, sessionId) }
            .onSuccess { equalizer = it; supportsEqualizer = true }
            .onFailure { equalizer = null; supportsEqualizer = false }

        runCatching { BassBoost(0, sessionId) }
            .onSuccess { bassBoost = it; supportsBassBoost = true }
            .onFailure { bassBoost = null; supportsBassBoost = false }

        runCatching { LoudnessEnhancer(sessionId) }
            .onSuccess { loudnessEnhancer = it; supportsLoudness = true }
            .onFailure { loudnessEnhancer = null; supportsLoudness = false }

        applyConfig(config)
    }

    fun applyConfig(config: AudioEnhancementConfig) {
        val clean = config.sanitized()
        applyEqualizer(clean)
        applyBassBoost(clean)
        applyLoudness(clean)
    }

    private fun applyEqualizer(config: AudioEnhancementConfig) {
        val eq = equalizer ?: return
        runCatching { eq.enabled = config.enabled }
        if (!config.enabled) return

        val deviceBands = runCatching { eq.numberOfBands.toInt() }.getOrDefault(0)
        if (deviceBands <= 0) return
        val range = runCatching { eq.bandLevelRange }.getOrNull()
        val minMb = range?.getOrNull(0)?.toInt() ?: AudioEnhancementConfig.MIN_BAND_MB
        val maxMb = range?.getOrNull(1)?.toInt() ?: AudioEnhancementConfig.MAX_BAND_MB
        val levels = config.normalizedBandLevels()

        levels.forEachIndexed { uiIndex, levelMb ->
            val deviceBand = if (deviceBands == levels.size) {
                uiIndex
            } else {
                (uiIndex.toFloat() / (levels.size - 1).toFloat() * (deviceBands - 1)).roundToInt()
            }
            val clamped = levelMb.coerceIn(minMb, maxMb).toShort()
            runCatching { eq.setBandLevel(deviceBand.toShort(), clamped) }
        }
    }

    private fun applyBassBoost(config: AudioEnhancementConfig) {
        val boost = bassBoost ?: return
        val active = config.enabled && config.bassBoostStrength > 0
        runCatching { boost.setStrength(config.bassBoostStrength.coerceIn(0, 1000).toShort()) }
        runCatching { boost.enabled = active }
    }

    private fun applyLoudness(config: AudioEnhancementConfig) {
        val enhancer = loudnessEnhancer ?: return
        val gain = if (config.enabled) config.loudnessGainMb else 0
        runCatching { enhancer.setTargetGain(gain.coerceIn(0, AudioEnhancementConfig.MAX_LOUDNESS_GAIN_MB)) }
        runCatching { enhancer.enabled = config.enabled && gain > 0 }
    }

    fun release() {
        runCatching { equalizer?.enabled = false }
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.enabled = false }
        runCatching { bassBoost?.release() }
        runCatching { loudnessEnhancer?.enabled = false }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
        supportsEqualizer = false
        supportsBassBoost = false
        supportsLoudness = false
        attachedSessionId = SESSION_UNSET
    }

    private companion object {
        const val SESSION_UNSET = 0
    }
}
