package com.example.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure-JVM sample/byte conversion math for [AudioDelayProcessor].
 */
object AudioDelayMath {
    const val MIN_DELAY_MS = -500L
    const val MAX_DELAY_MS = 500L

    fun clampDelayMs(delayMs: Long): Long = delayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)

    /** Number of audio frames corresponding to [delayMs] at [sampleRateHz] (signed). */
    fun delayFrames(delayMs: Long, sampleRateHz: Int): Long {
        if (sampleRateHz <= 0) return 0L
        val clamped = clampDelayMs(delayMs)
        return (clamped * sampleRateHz.toLong() / 1000.0).roundToLong()
    }

    /** Byte count corresponding to [delayMs] aligned to whole PCM frames (signed). */
    fun delayBytes(delayMs: Long, sampleRateHz: Int, bytesPerFrame: Int): Int {
        if (sampleRateHz <= 0 || bytesPerFrame <= 0) return 0
        val frames = delayFrames(delayMs, sampleRateHz)
        return (frames * bytesPerFrame.toLong()).toInt()
    }
}

/**
 * Lightweight Media3 [BaseAudioProcessor] that shifts audio timing by ±500 ms (useful for
 * compensating Bluetooth earbud latency) without re-preparing ExoPlayer.
 *
 * - Positive delay inserts silence frames to hold audio back.
 * - Negative delay drops leading samples to pull audio forward.
 */
@UnstableApi
class AudioDelayProcessor : BaseAudioProcessor() {

    @Volatile
    private var targetDelayMs: Long = 0L

    private var appliedDelayMs: Long = 0L
    private var pendingSilenceBytes: Int = 0
    private var pendingDropBytes: Int = 0

    fun setDelayMs(delayMs: Long) {
        val clamped = AudioDelayMath.clampDelayMs(delayMs)
        targetDelayMs = clamped
    }

    fun getDelayMs(): Long = targetDelayMs

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        // Support any linear PCM format; leave exotic encodings untouched.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        appliedDelayMs = targetDelayMs
        pendingSilenceBytes = 0
        pendingDropBytes = 0
        val positive = AudioDelayMath.delayBytes(
            delayMs = appliedDelayMs,
            sampleRateHz = inputAudioFormat.sampleRate,
            bytesPerFrame = inputAudioFormat.bytesPerFrame
        )
        if (positive > 0) {
            pendingSilenceBytes = positive
        } else if (positive < 0) {
            pendingDropBytes = abs(positive)
        }
    }

    override fun onReset() {
        appliedDelayMs = 0L
        pendingSilenceBytes = 0
        pendingDropBytes = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        if (bytesPerFrame <= 0) return

        // React smoothly to live slider drags without requiring a flush/re-prepare.
        val desired = targetDelayMs
        if (desired != appliedDelayMs) {
            val deltaMs = desired - appliedDelayMs
            val deltaBytes = AudioDelayMath.delayBytes(
                delayMs = deltaMs,
                sampleRateHz = inputAudioFormat.sampleRate,
                bytesPerFrame = bytesPerFrame
            )
            if (deltaBytes > 0) {
                pendingSilenceBytes += deltaBytes
            } else if (deltaBytes < 0) {
                pendingDropBytes += abs(deltaBytes)
            }
            appliedDelayMs = desired
        }

        // 1. Absorb pending silence/drop cancellation if slider moved back quickly.
        if (pendingSilenceBytes > 0 && pendingDropBytes > 0) {
            val cancel = minOf(pendingSilenceBytes, pendingDropBytes)
            pendingSilenceBytes -= cancel
            pendingDropBytes -= cancel
        }

        val inputSize = inputBuffer.remaining()
        if (inputSize == 0 && pendingSilenceBytes == 0) return

        // 2. Drop leading frames for negative delay adjustments.
        var toSkip = 0
        if (pendingDropBytes > 0 && inputSize > 0) {
            val frameAlignedInput = (inputSize / bytesPerFrame) * bytesPerFrame
            toSkip = minOf(pendingDropBytes, frameAlignedInput)
            inputBuffer.position(inputBuffer.position() + toSkip)
            pendingDropBytes -= toSkip
        }

        val remainingInput = inputBuffer.remaining()
        val silenceToEmit = pendingSilenceBytes.coerceAtMost(MAX_SILENCE_CHUNK_BYTES)
        val totalOut = silenceToEmit + remainingInput
        if (totalOut == 0) return

        val out = replaceOutputBuffer(totalOut)
        if (silenceToEmit > 0) {
            out.put(ByteArray(silenceToEmit))
            pendingSilenceBytes -= silenceToEmit
        }
        if (remainingInput > 0) {
            out.put(inputBuffer)
        }
        out.flip()
    }

    companion object {
        private const val MAX_SILENCE_CHUNK_BYTES = 64 * 1024
    }
}
