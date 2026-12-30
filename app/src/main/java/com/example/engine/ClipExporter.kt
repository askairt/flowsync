package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.data.SvpConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.max

data class ClipExportRequest(
    val sourceUri: String,
    val headers: Map<String, String> = emptyMap(),
    val audioUri: String? = null,
    val audioHeaders: Map<String, String> = emptyMap(),
    val startMs: Long,
    val endMs: Long,
    val sourceFps: Float = 24f,
    val outputFps: Int = 60,
    val videoWidth: Int = 1280,
    val videoHeight: Int = 720,
    val config: SvpConfig = SvpConfig(),
    val titleHint: String = ""
)

data class ClipExportProgress(
    val percent: Int,
    val renderedFrames: Int,
    val totalFrames: Int,
    val etaSeconds: Int,
    val currentMs: Long,
    val totalMs: Long
)

data class ClipExportResult(
    val uriString: String,
    val displayName: String,
    val mimeType: String = "video/mp4",
    val durationMs: Long,
    val outputFps: Int,
    val frameCount: Int,
    val width: Int,
    val height: Int,
    val savedToMediaStore: Boolean,
    val filePath: String?
)

/** Raised when the user cancels an export job. */
class ClipExportCancelledException : Exception("Export cancelled")

/**
 * Exports an A–B loop segment as a real 60/120 FPS MP4 rendered through FlowSync's optical flow
 * + present-shader pipeline (`OpticalFlowShaders` / `PresentShaderVariants`), hardware-encoded
 * with MediaCodec and muxed with zero-reencode audio passthrough.
 *
 * Zero storage permissions: output lands in `MediaStore.Video.Media` (`Movies/FlowSync`) on
 * Android 10+, or app-scoped external movies storage on API 24–28.
 */
class ClipExporter(private val context: Context) {

    companion object {
        private const val TAG = "FlowSyncClipExport"
        private const val BM_W = 160
        private const val BM_H = 90
        private const val BM_COARSE_W = 80
        private const val BM_COARSE_H = 45
        private const val BM_RADIUS = 16f
        private const val BM_COARSE_RADIUS = 8f
        private const val BM_FINE_REFINE_RADIUS = 3f
        private const val BM_STATIC_BIAS = 0.12f
        private const val MAX_FLOW_U = BM_RADIUS / BM_W
        private const val MAX_FLOW_V = BM_RADIUS / BM_H
        private const val CUT_THRESHOLD = 0.14f

        fun isManifestStream(uri: String): Boolean {
            val lower = uri.lowercase()
            return lower.contains(".m3u8") || lower.contains(".mpd")
        }
    }

    suspend fun export(
        request: ClipExportRequest,
        onProgress: (ClipExportProgress) -> Unit = {}
    ): Result<ClipExportResult> = withContext(Dispatchers.IO) {
        val validation = ClipExportMath.validateRange(request.startMs, request.endMs)
        if (!validation.valid) {
            return@withContext Result.failure(IllegalArgumentException(validation.message))
        }
        val startUs = validation.startMs * 1_000L
        val endUs = validation.endMs * 1_000L
        val durationMs = validation.durationMs
        val totalFrames = ClipExportMath.outputFrameCount(durationMs, request.outputFps)
        val outFps = ClipExportMath.clampOutputFps(request.outputFps)

        val exportDir = File(context.cacheDir, "clip_exports").apply { mkdirs() }
        val safeBase = (request.titleHint.ifBlank { "FlowSync" })
            .replace(Regex("""[^A-Za-z0-9_-]+"""), "_")
            .trim('_')
            .take(36)
            .ifBlank { "FlowSync" }
        val displayName = "${safeBase}_${request.startMs / 1000}s_${outFps}fps.mp4"
        val tempFile = File(exportDir, "tmp_${System.currentTimeMillis()}_$displayName")

        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null
        var encoderSurface: Surface? = null
        var pipeline: ClipGlPipeline? = null
        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglPbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
        var eglEncoderSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var muxerStarted = false

        try {
            coroutineContext.ensureActive()
            if (isManifestStream(request.sourceUri)) {
                return@withContext exportManifestWithExoPlayer(
                    request = request,
                    startUs = startUs,
                    endUs = endUs,
                    durationMs = durationMs,
                    outFps = outFps,
                    totalFrames = totalFrames,
                    displayName = displayName,
                    tempFile = tempFile,
                    onProgress = onProgress
                )
            }
            videoExtractor = createExtractor(request.sourceUri, request.headers)
            val videoTrack = findTrack(videoExtractor, "video/")
                ?: return@withContext Result.failure(IllegalStateException("No video track in source"))
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val decoderMime = videoFormat.getString(MediaFormat.KEY_MIME)
                ?: return@withContext Result.failure(IllegalStateException("Video track has no MIME type"))
            val rawW = videoFormat.getInteger(MediaFormat.KEY_WIDTH).coerceAtLeast(16)
            val rawH = videoFormat.getInteger(MediaFormat.KEY_HEIGHT).coerceAtLeast(16)
            val longEdge = max(rawW, rawH)
            val scale = if (longEdge > 1920) 1920f / longEdge else 1f
            val outW = ((rawW * scale).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt()
            val outH = ((rawH * scale).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt()

            // --- Encoder ---------------------------------------------------------------
            val preset = ClipExportMath.preset(outW, outH, outFps)
            val encFormat = MediaFormat.createVideoFormat(preset.mimeType, outW, outH).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, preset.videoBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, preset.outputFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoderMime = resolveEncoderMime(preset.mimeType, outW, outH)
            var configuredOutW = outW
            var configuredOutH = outH
            var configuredOutFps = outFps
            val candidates = listOf(
                Triple(outW, outH, outFps),
                Triple(((outW * 720f / max(outW, outH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    ((outH * 720f / max(outW, outH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    outFps),
                Triple(outW, outH, 60),
                Triple(((outW * 720f / max(outW, outH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    ((outH * 720f / max(outW, outH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    60),
                Triple(((outW * 720f / max(outW, outH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    ((outH * 720f / max(outW, outH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    30)
            ).distinct()
            var configuredEncoder: MediaCodec? = null
            var lastEncError: Throwable? = null
            for ((cw, ch, cfps) in candidates) {
                val candPreset = ClipExportMath.preset(cw, ch, cfps)
                val fmt = MediaFormat.createVideoFormat(encoderMime, cw, ch).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, candPreset.videoBitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, candPreset.outputFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                if (!encoderSupportsFormat(encoderMime, fmt)) {
                    lastEncError = IllegalStateException("Encoder lacks support for ${cw}x${ch}@${cfps}fps ($encoderMime)")
                    Log.w(TAG, "Skipping unsupported encoder candidate ${cw}x${ch}@${cfps}fps ($encoderMime)")
                    continue
                }
                val codec = runCatching { MediaCodec.createEncoderByType(encoderMime) }.getOrNull() ?: continue
                try {
                    codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    configuredEncoder = codec
                    configuredOutW = cw
                    configuredOutH = ch
                    configuredOutFps = cfps
                    break
                } catch (t: Throwable) {
                    lastEncError = t
                    runCatching { codec.release() }
                }
            }
            encoder = configuredEncoder
                ?: return@withContext Result.failure(
                    IllegalStateException("Hardware encoder rejected ${outW}×${outH}@${outFps}fps: ${lastEncError?.message}")
                )
            encoderSurface = encoder.createInputSurface()
            encoder.start()

            // --- Offscreen EGL context -------------------------------------------------
            val eglSetup = setupEgl(encoderSurface)
            eglDisplay = eglSetup.display
            eglContext = eglSetup.context
            eglPbuffer = eglSetup.pbuffer
            eglEncoderSurface = eglSetup.windowSurface
            if (!EGL14.eglMakeCurrent(eglDisplay, eglEncoderSurface, eglEncoderSurface, eglContext)) {
                return@withContext Result.failure(IllegalStateException("Could not make EGL encoder surface current"))
            }

            pipeline = ClipGlPipeline(configuredOutW, configuredOutH, request.config)

            val oesTex = pipeline.createOesInputSurfaceTexture()
            surfaceTexture = pipeline.surfaceTexture
            decoderSurface = Surface(surfaceTexture!!)
            surfaceTexture!!.setDefaultBufferSize(rawW, rawH)

            // --- Decoder ---------------------------------------------------------------
            decoder = MediaCodec.createDecoderByType(decoderMime)
            decoder.configure(videoFormat, decoderSurface, null, 0)
            videoExtractor.selectTrack(videoTrack)
            videoExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            decoder.start()
            surfaceTexture!!.setOnFrameAvailableListener({ frameCounter.incrementAndGet() }, android.os.Handler(android.os.Looper.getMainLooper()))

            // --- Audio passthrough samples gathered up-front ----------------------------
            val audioTracks: List<AudioSample> = extractAudioSamples(request, startUs, endUs)

            // --- Muxer -----------------------------------------------------------------
            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val audioSourceUri = request.audioUri?.takeIf { it.isNotBlank() } ?: request.sourceUri
            val audioSourceHeaders = if (!request.audioUri.isNullOrBlank()) request.audioHeaders else request.headers
            if (audioTracks.isNotEmpty()) {
                audioExtractor = createExtractor(audioSourceUri, audioSourceHeaders)
                val aTrack = findTrack(audioExtractor!!, "audio/")
                if (aTrack != null) {
                    // Track is added once the encoder emits its output format.
                }
            }

            val outputTimes = ClipExportMath.frameSchedule(durationMs, request.sourceFps, configuredOutFps)
            val audioFormat = audioExtractor?.let { ex ->
                val aTrack = findTrack(ex, "audio/")
                if (aTrack != null) ex.getTrackFormat(aTrack) else null
            }
            var audioTrackIndex = -1
            var videoTrackIndex = -1

            fun startMuxerIfReady(format: MediaFormat) {
                if (muxerStarted) return
                val m = muxer ?: return
                videoTrackIndex = m.addTrack(format)
                if (audioFormat != null && audioTrackIndex < 0) {
                    audioTrackIndex = runCatching { m.addTrack(audioFormat) }.getOrDefault(-1)
                }
                m.start()
                muxerStarted = true
                if (audioTrackIndex >= 0) {
                    for (sample in audioTracks) {
                        m.writeSampleData(audioTrackIndex, ByteBuffer.wrap(sample.data), sample.info)
                    }
                }
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var eosSignaled = false
            fun drainEncoder(waitForEos: Boolean) {
                val enc = encoder ?: return
                if (waitForEos && !eosSignaled) {
                    runCatching { enc.signalEndOfInputStream() }
                    eosSignaled = true
                }
                val deadline = System.currentTimeMillis() + if (waitForEos) 3_000L else 0L
                while (true) {
                    val outIdx = runCatching {
                        enc.dequeueOutputBuffer(bufferInfo, if (waitForEos) 10_000L else 0L)
                    }.getOrElse { err ->
                        Log.w(TAG, "Encoder dequeue failed (codec likely released after a fatal error): ${err.message}")
                        return
                    }
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!waitForEos || System.currentTimeMillis() >= deadline) return
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            startMuxerIfReady(enc.outputFormat)
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                        outIdx >= 0 -> {
                            val encoded = enc.getOutputBuffer(outIdx)
                            val isConfig = bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            if (encoded != null && bufferInfo.size > 0 && !isConfig && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                runCatching { muxer?.writeSampleData(videoTrackIndex, encoded, bufferInfo) }
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                            if (isEos) return
                        }
                        else -> return
                    }
                }
            }

            // --- Decode + synthesize loop ---------------------------------------------
            var inputDone = false
            var outputDone = false
            val timeoutUs = 10_000L
            var firstFramePtsUs = -1L
            var lastFramePtsUs = -1L
            var lastFrameBitmapReady = false
            val frameReadyCounter = frameCounter
            var renderedFrames = 0
            val exportStartWallMs = System.currentTimeMillis()
            var lastProgressAt = 0L

            fun reportProgress(renderedNow: Int) {
                val now = System.currentTimeMillis()
                if (now - lastProgressAt < 120L && renderedNow < totalFrames) return
                lastProgressAt = now
                val currentMs = ((renderedNow.toLong() * 1_000L) / outFps).coerceAtMost(durationMs)
                onProgress(
                    ClipExportProgress(
                        percent = ClipExportMath.progressPercent(currentMs, durationMs),
                        renderedFrames = renderedNow,
                        totalFrames = totalFrames,
                        etaSeconds = ClipExportMath.etaSeconds(
                            currentMs,
                            durationMs,
                            now - exportStartWallMs
                        ),
                        currentMs = currentMs,
                        totalMs = durationMs
                    )
                )
            }

            fun renderAt(timeUs: Long, alpha: Float, interpolateFlow: Boolean) {
                val p = pipeline ?: return
                val schedIndex = renderedFrames
                val presentationTsUs = outputTimes.getOrNull(schedIndex)?.presentationTimeUs
                    ?: timeUs
                p.renderToEncoder(presentationTsUs * 1_000L, alpha, interpolateFlow)
                renderedFrames++
                reportProgress(renderedFrames)
            }

            fun presentFramePair(prevPtsUs: Long, currPtsUs: Long, hasPair: Boolean) {
                val pairEnd = max(startUs, currPtsUs)
                // Render output frames whose time falls before this pair's end.
                while (renderedFrames < totalFrames) {
                    val tUs = startUs + (renderedFrames.toLong() * 1_000_000L / outFps)
                    if (tUs >= pairEnd) break
                    val alpha = if (!hasPair || currPtsUs <= prevPtsUs) {
                        1f
                    } else {
                        ((tUs - prevPtsUs).toFloat() / (currPtsUs - prevPtsUs).toFloat()).coerceIn(0f, 1f)
                    }
                    val interpolate = hasPair && alpha > 0.02f && alpha < 0.98f
                    renderAt(tUs, alpha, interpolate)
                    if (renderedFrames >= totalFrames) break
                }
            }

            // SurfaceTexture timestamp is tracked via codec output PTS; the OES texture copy runs
            // on the IO thread with the EGL context current.
            while (!outputDone) {
                coroutineContext.ensureActive()
                val inIdx = decoder.dequeueInputBuffer(timeoutUs)
                if (inIdx >= 0) {
                    val buf = decoder.getInputBuffer(inIdx)
                    val sampleSize = if (!inputDone && buf != null) {
                        videoExtractor.readSampleData(buf, 0)
                    } else -1
                    if (sampleSize < 0 || inputDone) {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val sampleTime = videoExtractor.sampleTime
                        decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
                        videoExtractor.advance()
                    }
                }

                val res = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                if (res >= 0) {
                    val ptsUs = bufferInfo.presentationTimeUs
                    val eos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (bufferInfo.size > 0) {
                        val before = frameReadyCounter.get()
                        decoder.releaseOutputBuffer(res, true)
                        var waited = 0
                        while (frameReadyCounter.get() == before && waited < 200) {
                            Thread.sleep(1)
                            waited++
                        }
                        pipeline?.updateDecodedFrame()
                        if (!lastFrameBitmapReady) {
                            // First decoded frame fills both frame textures.
                            pipeline?.uploadOesToFrame(0)
                            pipeline?.uploadOesToFrame(1)
                            firstFramePtsUs = ptsUs
                            lastFramePtsUs = ptsUs
                            lastFrameBitmapReady = true
                            // Frames before first decoded frame simply show it natively.
                            presentFramePair(ptsUs, ptsUs, hasPair = false)
                        } else {
                            // Rotate curr -> prev and copy new frame into curr.
                            pipeline?.rotateFramePair()
                            pipeline?.uploadOesToFrame(1)
                            if (ptsUs > lastFramePtsUs) {
                                if (ptsUs >= startUs) {
                                    pipeline?.computeFlowAndCut()
                                    presentFramePair(lastFramePtsUs, ptsUs, hasPair = true)
                                }
                                lastFramePtsUs = ptsUs
                            } else {
                                presentFramePair(lastFramePtsUs, ptsUs, hasPair = false)
                            }
                        }
                        drainEncoder(false)
                        if (ptsUs >= endUs) {
                            outputDone = true
                        }
                    } else {
                        decoder.releaseOutputBuffer(res, false)
                    }
                    if (eos) outputDone = true
                } else if (res == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val fmt = decoder.outputFormat
                    val w = fmt.getInteger(MediaFormat.KEY_WIDTH)
                    val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                    if (w > 0 && h > 0) {
                        pipeline?.updateFrameSize(outW, outH)
                    }
                }
                if (inputDone && renderedFrames >= totalFrames) {
                    outputDone = true
                }
            }

            // Flush any remaining output frames with the last real frame (alpha = 1).
            coroutineContext.ensureActive()
            pipeline?.uploadOesToFrame(1)
            while (renderedFrames < totalFrames) {
                val tUs = startUs + (renderedFrames.toLong() * 1_000_000L / outFps)
                renderAt(tUs, 1f, interpolateFlow = false)
            }

            drainEncoder(true)
            // Drain any final EOS buffers.
            val eosDeadline = System.currentTimeMillis() + 2_000L
            while (muxerStarted && System.currentTimeMillis() < eosDeadline && encoder != null) {
                val outIdx = runCatching { encoder.dequeueOutputBuffer(bufferInfo, 5_000L) }.getOrElse { err ->
                    Log.w(TAG, "Final encoder drain failed: ${err.message}")
                    break
                }
                if (outIdx >= 0) {
                    val encoded = encoder.getOutputBuffer(outIdx)
                    val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (encoded != null && bufferInfo.size > 0 && muxerStarted &&
                        bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        encoded.position(bufferInfo.offset)
                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                        runCatching { muxer?.writeSampleData(videoTrackIndex, encoded, bufferInfo) }
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if (isEos) break
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    startMuxerIfReady(encoder.outputFormat)
                } else {
                    break
                }
            }

            if (muxerStarted) {
                runCatching { muxer?.stop() }
                muxerStarted = false
            }
            if (renderedFrames <= 0) {
                return@withContext Result.failure(IllegalStateException("Decoder produced no exportable frames"))
            }

            // Release codecs/GL before copying the finished MP4 into MediaStore.
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            encoder = null
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            decoder = null
            runCatching { muxer?.release() }
            muxer = null
            pipeline?.release()
            pipeline = null
            runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
            runCatching { surfaceTexture?.release() }
            surfaceTexture = null
            runCatching { decoderSurface?.release() }
            decoderSurface = null
            releaseEgl(eglDisplay, eglContext, eglPbuffer, eglEncoderSurface)
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglPbuffer = EGL14.EGL_NO_SURFACE
            eglEncoderSurface = EGL14.EGL_NO_SURFACE
            runCatching { encoderSurface?.release() }
            encoderSurface = null
            runCatching { videoExtractor?.release() }
            videoExtractor = null
            runCatching { audioExtractor?.release() }
            audioExtractor = null

            onProgress(
                ClipExportProgress(
                    percent = 100,
                    renderedFrames = totalFrames,
                    totalFrames = totalFrames,
                    etaSeconds = 0,
                    currentMs = durationMs,
                    totalMs = durationMs
                )
            )

            val saved = saveToMediaStore(tempFile, displayName)
            runCatching { if (tempFile.exists()) tempFile.delete() }
            Result.success(
                ClipExportResult(
                    uriString = saved.first,
                    displayName = displayName,
                    durationMs = durationMs,
                    outputFps = outFps,
                    frameCount = totalFrames,
                    width = outW,
                    height = outH,
                    savedToMediaStore = saved.second,
                    filePath = if (!saved.second) saved.first else null
                )
            )
        } catch (cancel: ClipExportCancelledException) {
            runCatching { if (tempFile.exists()) tempFile.delete() }
            Result.failure(cancel)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                runCatching { if (tempFile.exists()) tempFile.delete() }
                throw t
            }
            Log.e(TAG, "Clip export failed: ${t.message}", t)
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { pipeline?.release() }
            runCatching { encoder?.release() }
            runCatching { decoder?.release() }
            runCatching { muxer?.release() }
            runCatching { surfaceTexture?.release() }
            runCatching { decoderSurface?.release() }
            runCatching { encoderSurface?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
            releaseEgl(eglDisplay, eglContext, eglPbuffer, eglEncoderSurface)
            runCatching { if (tempFile.exists()) tempFile.delete() }
            Result.failure(t)
        }
    }

    private class AudioSample(
        val data: ByteArray,
        val info: MediaCodec.BufferInfo
    )

    private data class EglSetup(
        val display: EGLDisplay,
        val context: EGLContext,
        val pbuffer: EGLSurface,
        val windowSurface: EGLSurface
    )

    private suspend fun exportManifestWithExoPlayer(
        request: ClipExportRequest,
        startUs: Long,
        endUs: Long,
        durationMs: Long,
        outFps: Int,
        totalFrames: Int,
        displayName: String,
        tempFile: File,
        onProgress: (ClipExportProgress) -> Unit
    ): Result<ClipExportResult> {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null
        var encoderSurface: Surface? = null
        var pipeline: ClipGlPipeline? = null
        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglPbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
        var eglEncoderSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var muxerStarted = false
        var headlessPlayer: ExoPlayer? = null

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val rawW = request.videoWidth.coerceAtLeast(240)
        val rawH = request.videoHeight.coerceAtLeast(240)
        val longEdge = max(rawW, rawH)
        val scale = if (longEdge > 1920) 1920f / longEdge else 1f
        val baseOutW = ((rawW * scale).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt()
        val baseOutH = ((rawH * scale).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt()

        try {
            val encoderMime = resolveEncoderMime(ClipExportMath.preset(baseOutW, baseOutH, outFps).mimeType, baseOutW, baseOutH)
            var outW = baseOutW
            var outH = baseOutH
            var configuredOutFps = outFps
            val candidates = listOf(
                Triple(baseOutW, baseOutH, outFps),
                Triple(
                    ((baseOutW * 720f / max(baseOutW, baseOutH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    ((baseOutH * 720f / max(baseOutW, baseOutH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    outFps
                ),
                Triple(baseOutW, baseOutH, 60),
                Triple(
                    ((baseOutW * 720f / max(baseOutW, baseOutH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    ((baseOutH * 720f / max(baseOutW, baseOutH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    60
                ),
                Triple(
                    ((baseOutW * 720f / max(baseOutW, baseOutH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    ((baseOutH * 720f / max(baseOutW, baseOutH)).toInt().coerceAtLeast(240)) and 0xFFFFFFFE.toInt(),
                    30
                )
            ).distinct()
            var configuredEncoder: MediaCodec? = null
            var lastEncError: Throwable? = null
            for ((cw, ch, cfps) in candidates) {
                val candPreset = ClipExportMath.preset(cw, ch, cfps)
                val fmt = MediaFormat.createVideoFormat(encoderMime, cw, ch).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, candPreset.videoBitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, candPreset.outputFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                if (!encoderSupportsFormat(encoderMime, fmt)) {
                    lastEncError = IllegalStateException("Encoder lacks support for ${cw}x${ch}@${cfps}fps ($encoderMime)")
                    Log.w(TAG, "Skipping unsupported encoder candidate ${cw}x${ch}@${cfps}fps ($encoderMime)")
                    continue
                }
                val codec = runCatching { MediaCodec.createEncoderByType(encoderMime) }.getOrNull() ?: continue
                try {
                    codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    configuredEncoder = codec
                    outW = cw
                    outH = ch
                    configuredOutFps = cfps
                    break
                } catch (t: Throwable) {
                    lastEncError = t
                    runCatching { codec.release() }
                }
            }
            encoder = configuredEncoder
                ?: return Result.failure(
                    IllegalStateException("Hardware encoder rejected ${baseOutW}x${baseOutH}@${outFps}fps: ${lastEncError?.message}")
                )
            encoderSurface = encoder.createInputSurface()
            encoder.start()

            val eglSetup = setupEgl(encoderSurface)
            eglDisplay = eglSetup.display
            eglContext = eglSetup.context
            eglPbuffer = eglSetup.pbuffer
            eglEncoderSurface = eglSetup.windowSurface
            if (!EGL14.eglMakeCurrent(eglDisplay, eglEncoderSurface, eglEncoderSurface, eglContext)) {
                return Result.failure(IllegalStateException("Could not make EGL encoder surface current"))
            }

            pipeline = ClipGlPipeline(outW, outH, request.config)
            pipeline.createOesInputSurfaceTexture()
            surfaceTexture = pipeline.surfaceTexture
            surfaceTexture!!.setDefaultBufferSize(rawW, rawH)
            decoderSurface = Surface(surfaceTexture)
            surfaceTexture.setOnFrameAvailableListener({ frameCounter.incrementAndGet() }, mainHandler)

            val playerEnded = java.util.concurrent.atomic.AtomicBoolean(false)
            val playerError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val playerPosMs = java.util.concurrent.atomic.AtomicLong(request.startMs)
            val readyLatch = java.util.concurrent.CountDownLatch(1)
            val detectedVideoSize = java.util.concurrent.atomic.AtomicReference<VideoSize?>(null)

            withContext(Dispatchers.Main) {
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(request.headers)
                val player = ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                    .build()
                headlessPlayer = player
                player.volume = 0f
                player.setVideoSurface(decoderSurface)
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) {
                            playerEnded.set(true)
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        playerError.set(error)
                        playerEnded.set(true)
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            detectedVideoSize.set(videoSize)
                        }
                    }
                })
                player.setMediaItem(MediaItem.fromUri(Uri.parse(request.sourceUri)))
                player.prepare()
                player.seekTo(request.startMs)
                player.playWhenReady = true
                readyLatch.countDown()
            }
            readyLatch.await()
            Log.d(TAG, "Manifest export headless player prepared, waiting for decoded frames")

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outputTimes = ClipExportMath.frameSchedule(durationMs, request.sourceFps, configuredOutFps)
            var videoTrackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()
            var eosSignaled = false

            fun drainEncoder(waitForEos: Boolean) {
                val enc = encoder ?: return
                if (waitForEos && !eosSignaled) {
                    runCatching { enc.signalEndOfInputStream() }
                    eosSignaled = true
                }
                val deadline = System.currentTimeMillis() + if (waitForEos) 3_000L else 0L
                while (true) {
                    val outIdx = runCatching {
                        enc.dequeueOutputBuffer(bufferInfo, if (waitForEos) 10_000L else 0L)
                    }.getOrElse { err ->
                        Log.w(TAG, "Encoder dequeue failed (codec likely released after a fatal error): ${err.message}")
                        return
                    }
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!waitForEos || System.currentTimeMillis() >= deadline) return
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                videoTrackIndex = muxer!!.addTrack(enc.outputFormat)
                                muxer!!.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val encoded = enc.getOutputBuffer(outIdx)
                            val isConfig = bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            if (encoded != null && bufferInfo.size > 0 && !isConfig && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                runCatching { muxer?.writeSampleData(videoTrackIndex, encoded, bufferInfo) }
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                            if (isEos) return
                        }
                        else -> return
                    }
                }
            }

            var renderedFrames = 0
            var hasFirst = false
            var lastPtsUs = startUs
            val exportStartWallMs = System.currentTimeMillis()
            var lastProgressAt = 0L
            var lastSeenCounter = frameCounter.get()

            fun reportProgress(renderedNow: Int) {
                val now = System.currentTimeMillis()
                if (now - lastProgressAt < 120L && renderedNow < totalFrames) return
                lastProgressAt = now
                val currentMs = ((renderedNow.toLong() * 1_000L) / configuredOutFps).coerceAtMost(durationMs)
                onProgress(
                    ClipExportProgress(
                        percent = ClipExportMath.progressPercent(currentMs, durationMs),
                        renderedFrames = renderedNow,
                        totalFrames = totalFrames,
                        etaSeconds = ClipExportMath.etaSeconds(currentMs, durationMs, now - exportStartWallMs),
                        currentMs = currentMs,
                        totalMs = durationMs
                    )
                )
            }

            val maxWaitMs = (durationMs * 2L).coerceIn(15_000L, 60_000L)
            // If the headless player stops delivering decoded frames (throttled/buffering
            // second connection), do not poll forever: finish with the hold/duplicate path.
            val stallGraceMs = 4_000L
            var lastFrameAtMs = System.currentTimeMillis()
            var loggedStall = false
            while (!playerEnded.get() && renderedFrames < totalFrames) {
                coroutineContext.ensureActive()
                if (System.currentTimeMillis() - exportStartWallMs > maxWaitMs) {
                    Log.w(TAG, "Manifest export watchdog fired after ${maxWaitMs}ms at $renderedFrames/$totalFrames frames")
                    break
                }

                withContext(Dispatchers.Main) {
                    headlessPlayer?.currentPosition?.let { playerPosMs.set(it) }
                }
                val currPtsUs = (playerPosMs.get() * 1_000L).coerceAtLeast(startUs)
                val nowCounter = frameCounter.get()
                if (nowCounter != lastSeenCounter) {
                    lastSeenCounter = nowCounter
                    lastFrameAtMs = System.currentTimeMillis()
                    detectedVideoSize.getAndSet(null)?.let { sz ->
                        surfaceTexture.setDefaultBufferSize(sz.width, sz.height)
                    }
                    pipeline.updateDecodedFrame()
                    if (!hasFirst) {
                        pipeline.uploadOesToFrame(0)
                        pipeline.uploadOesToFrame(1)
                        lastPtsUs = currPtsUs
                        hasFirst = true
                        Log.d(TAG, "Manifest export first decoded frame at pts=${currPtsUs}us")
                    } else if (currPtsUs > lastPtsUs) {
                        pipeline.rotateFramePair()
                        pipeline.uploadOesToFrame(1)
                        pipeline.computeFlowAndCut()
                        while (renderedFrames < totalFrames) {
                            val tUs = startUs + (renderedFrames.toLong() * 1_000_000L / configuredOutFps)
                            if (tUs >= currPtsUs) break
                            val alpha = ((tUs - lastPtsUs).toFloat() / (currPtsUs - lastPtsUs).toFloat()).coerceIn(0f, 1f)
                            val tsUs = outputTimes.getOrNull(renderedFrames)?.presentationTimeUs ?: tUs
                            pipeline.renderToEncoder(tsUs * 1_000L, alpha, alpha in 0.02f..0.98f)
                            renderedFrames++
                            reportProgress(renderedFrames)
                            drainEncoder(false)
                        }
                        lastPtsUs = currPtsUs
                    }
                } else {
                    Thread.sleep(5)
                    if (
                        renderedFrames > 0 &&
                        System.currentTimeMillis() - lastFrameAtMs > stallGraceMs &&
                        !playerEnded.get()
                    ) {
                        if (!loggedStall) {
                            loggedStall = true
                            Log.w(
                                TAG,
                                "Manifest export stalled: no decoded frames for ${stallGraceMs}ms at " +
                                    "$renderedFrames/$totalFrames; finishing with hold frames"
                            )
                        }
                        break
                    }
                }
                if (currPtsUs >= endUs + 250_000L) break
            }

            playerError.get()?.let { err ->
                if (renderedFrames == 0) {
                    return Result.failure(IllegalStateException("HLS/DASH export failed: ${err.localizedMessage ?: err.message}"))
                }
            }
            if (hasFirst) {
                Log.d(TAG, "Manifest export hold/burst start: $renderedFrames/$totalFrames rendered")
                while (renderedFrames < totalFrames) {
                    val tUs = startUs + (renderedFrames.toLong() * 1_000_000L / configuredOutFps)
                    val tsUs = outputTimes.getOrNull(renderedFrames)?.presentationTimeUs ?: tUs
                    pipeline.renderToEncoder(tsUs * 1_000L, 1f, false)
                    renderedFrames++
                    reportProgress(renderedFrames)
                    drainEncoder(false)
                }
            }
            drainEncoder(true)
            Log.d(TAG, "Manifest export encoded $renderedFrames/$totalFrames frames, muxerStarted=$muxerStarted")
            if (muxerStarted) {
                runCatching { muxer?.stop() }
                muxerStarted = false
            }
            if (renderedFrames <= 0) {
                return Result.failure(IllegalStateException("HLS/DASH decoder produced no exportable frames"))
            }

            val saved = saveToMediaStore(tempFile, displayName)
            runCatching { if (tempFile.exists()) tempFile.delete() }
            onProgress(
                ClipExportProgress(
                    percent = 100,
                    renderedFrames = totalFrames,
                    totalFrames = totalFrames,
                    etaSeconds = 0,
                    currentMs = durationMs,
                    totalMs = durationMs
                )
            )
            return Result.success(
                ClipExportResult(
                    uriString = saved.first,
                    displayName = displayName,
                    durationMs = durationMs,
                    outputFps = configuredOutFps,
                    frameCount = renderedFrames,
                    width = outW,
                    height = outH,
                    savedToMediaStore = saved.second,
                    filePath = if (!saved.second) saved.first else null
                )
            )
        } finally {
            headlessPlayer?.let { p ->
                val releaseLatch = java.util.concurrent.CountDownLatch(1)
                mainHandler.post {
                    runCatching { p.stop(); p.release() }
                    releaseLatch.countDown()
                }
                releaseLatch.await(2L, java.util.concurrent.TimeUnit.SECONDS)
            }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { pipeline?.release() }
            runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
            runCatching { surfaceTexture?.release() }
            runCatching { decoderSurface?.release() }
            releaseEgl(eglDisplay, eglContext, eglPbuffer, eglEncoderSurface)
            runCatching { encoderSurface?.release() }
        }
    }

    private fun createExtractor(uriString: String, headers: Map<String, String>): MediaExtractor {
        val extractor = MediaExtractor()
        val uri = Uri.parse(uriString)
        val scheme = uri.scheme?.lowercase()
        when {
            scheme == "content" || scheme == "file" || scheme == null -> {
                if (scheme == "content") {
                    extractor.setDataSource(context, uri, null)
                } else {
                    extractor.setDataSource(uri.path ?: uriString)
                }
            }
            else -> {
                // MediaExtractor supports http(s) with headers on API 23+.
                extractor.setDataSource(uriString, headers)
            }
        }
        return extractor
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }

    private fun extractAudioSamples(
        request: ClipExportRequest,
        startUs: Long,
        endUs: Long
    ): List<AudioSample> {
        return runCatching {
            val audioSourceUri = request.audioUri?.takeIf { it.isNotBlank() } ?: request.sourceUri
            val audioSourceHeaders = if (!request.audioUri.isNullOrBlank()) request.audioHeaders else request.headers
            val ex = createExtractor(audioSourceUri, audioSourceHeaders)
            try {
                val track = findTrack(ex, "audio/") ?: return@runCatching emptyList()
                val format = ex.getTrackFormat(track)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.contains("mpeg", ignoreCase = true) && mime.contains("audio/mpeg", ignoreCase = true)) {
                    // Raw MP3 passthrough is not supported by MediaMuxer; fall back to no audio.
                }
                ex.selectTrack(track)
                ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val samples = mutableListOf<AudioSample>()
                val buffer = ByteBuffer.allocate(512 * 1024)
                var count = 0
                while (count < 40_000) {
                    buffer.clear()
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    val pts = ex.sampleTime
                    if (pts > endUs + 200_000L) break
                    if (pts + size >= startUs) {
                        val bytes = ByteArray(size)
                        buffer.position(0)
                        buffer.get(bytes)
                        val info = MediaCodec.BufferInfo()
                        info.set(
                            0,
                            size,
                            (pts - startUs).coerceAtLeast(0L),
                            ex.sampleFlags
                        )
                        samples.add(AudioSample(bytes, info))
                    }
                    ex.advance()
                    count++
                }
                samples
            } finally {
                runCatching { ex.release() }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * True when some installed encoder advertises support for [fmt]. Some chipsets (e.g. older
     * Qualcomm venkman AVC encoders) accept configure() for 1080p120 but die at runtime with
     * CodecReportedError -14, so candidates must be capability-filtered before use. Falls back
     * to true (let configure() decide) when capability querying is unavailable.
     */
    private fun encoderSupportsFormat(mime: String, fmt: MediaFormat): Boolean {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val infos = list.codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
            infos.any { info ->
                runCatching { info.getCapabilitiesForType(mime).isFormatSupported(fmt) }.getOrDefault(false)
            }
        }.getOrDefault(true)
    }

    private fun resolveEncoderMime(preferred: String, width: Int, height: Int): String {
        val candidates = listOf(preferred, "video/avc", "video/hevc")
        for (candidate in candidates) {
            val fmt = MediaFormat.createVideoFormat(candidate, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 60)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val name = runCatching { list.findEncoderForFormat(fmt) }.getOrNull()
            if (!name.isNullOrBlank()) return candidate
        }
        return "video/avc"
    }

    private fun setupEgl(encoderSurface: Surface): EglSetup {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            error("eglInitialize failed")
        }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID (required for MediaCodec input surfaces)
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0
        ) {
            error("eglChooseConfig failed")
        }
        val config = configs[0]!!
        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        val context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            contextAttribs,
            0
        )
        if (context == EGL14.EGL_NO_CONTEXT) error("eglCreateContext failed")
        val pbuffer = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0
        )
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        val windowAttribs = intArrayOf(EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        var windowSurface = EGL14.eglCreateWindowSurface(display, config, encoderSurface, windowAttribs, 0)
        if (windowSurface == EGL14.EGL_NO_SURFACE) {
            windowSurface = EGL14.eglCreateWindowSurface(display, config, encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        }
        if (windowSurface == EGL14.EGL_NO_SURFACE) error("eglCreateWindowSurface failed")
        return EglSetup(display, context, pbuffer, windowSurface)
    }

    private fun releaseEgl(
        display: EGLDisplay,
        context: EGLContext,
        pbuffer: EGLSurface,
        windowSurface: EGLSurface
    ) {
        runCatching {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    display,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                if (windowSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, windowSurface)
                if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun saveToMediaStore(tempFile: File, displayName: String): Pair<String, Boolean> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/FlowSync")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out) }
                } ?: error("Could not open MediaStore output stream")
                val done = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
                return uri.toString() to true
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
                "FlowSync"
            ).apply { mkdirs() }
            val dest = File(dir, displayName)
            FileInputStream(tempFile).use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
            }.getOrNull()
            return (uri?.toString() ?: dest.absolutePath) to false
        }
    }

    private val frameCounter = AtomicInteger(0)

    /**
     * Offscreen GL pipeline reusing FlowSync's exact optical-flow and present shaders.
     */
    private inner class ClipGlPipeline(
        private val outW: Int,
        private val outH: Int,
        private val config: SvpConfig
    ) {
        var surfaceTexture: SurfaceTexture? = null
            private set
        private var oesTexId = 0
        private var texMatrix = FloatArray(16)
        private val frameTexs = IntArray(2)
        private val frameFbos = IntArray(2)
        private val quadBuffer: FloatBuffer = ByteBuffer
            .allocateDirect(16 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(
                    floatArrayOf(
                        -1f, -1f, 0f, 0f,
                        1f, -1f, 1f, 0f,
                        -1f, 1f, 0f, 1f,
                        1f, 1f, 1f, 1f
                    )
                )
                position(0)
            }

        private var progOesToRgba = 0
        private var progLumaPack = 0
        private var progBlockMatch = 0
        private var progRefine = 0
        private var progMedian = 0
        private var progCut = 0
        private var progPresent = 0

        private var lumaFineFbo = 0
        private var lumaFineTex = 0
        private var lumaCoarseFbo = 0
        private var lumaCoarseTex = 0
        private var coarseFlowFbo = 0
        private var coarseFlowTex = 0
        private var coarseMedianFbo = 0
        private var coarseMedianTex = 0
        private var flowFbo = 0
        private var flowTex = 0
        private var medianFbo = 0
        private var medianTex = 0
        private var cutFbo = 0
        private var cutTex = 0

        val frameWidth: Int get() = outW
        val frameHeight: Int get() = outH

        init {
            compile()
            createTargets()
        }

        private fun compile() {
            progOesToRgba = link(OpticalFlowShaders.EXTERNAL_OES_VS, OpticalFlowShaders.EXTERNAL_TO_RGBA_FS)
            progLumaPack = link(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.LUMA_PACK_FS)
            progBlockMatch = link(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.BLOCK_MATCH_FS)
            progRefine = link(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.BLOCK_MATCH_REFINE_FS)
            progMedian = link(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.FLOW_MEDIAN_FS)
            progCut = link(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.CUT_MEAN_FS)
            val key = com.example.engine.PresentShaderKey.forConfig(config.videoEnhance, false)
            progPresent = link(
                OpticalFlowShaders.PRESENT_ASPECT_VS,
                com.example.engine.PresentShaderSource.fragmentSource(key)
            )
        }

        private fun link(vs: String, fs: String): Int {
            val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
            val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, v)
            GLES20.glAttachShader(p, f)
            GLES20.glLinkProgram(p)
            GLES20.glDeleteShader(v)
            GLES20.glDeleteShader(f)
            return p
        }

        private fun compileShader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val status = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                Log.e(TAG, "Clip shader compile failed: ${GLES20.glGetShaderInfoLog(s)}")
            }
            return s
        }

        fun createOesInputSurfaceTexture(): Int {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            oesTexId = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            val st = SurfaceTexture(oesTexId)
            surfaceTexture = st
            return oesTexId
        }

        private fun createTargets() {
            val framePair0 = createFbo(outW, outH)
            frameFbos[0] = framePair0.first
            frameTexs[0] = framePair0.second
            val framePair1 = createFbo(outW, outH)
            frameFbos[1] = framePair1.first
            frameTexs[1] = framePair1.second
            val lf = createFbo(BM_W, BM_H); lumaFineFbo = lf.first; lumaFineTex = lf.second
            val lc = createFbo(BM_COARSE_W, BM_COARSE_H); lumaCoarseFbo = lc.first; lumaCoarseTex = lc.second
            val cf = createFbo(BM_COARSE_W, BM_COARSE_H); coarseFlowFbo = cf.first; coarseFlowTex = cf.second
            val cm = createFbo(BM_COARSE_W, BM_COARSE_H); coarseMedianFbo = cm.first; coarseMedianTex = cm.second
            val fl = createFbo(BM_W, BM_H); flowFbo = fl.first; flowTex = fl.second
            val md = createFbo(BM_W, BM_H); medianFbo = md.first; medianTex = md.second
            val ct = createFbo(1, 1); cutFbo = ct.first; cutTex = ct.second
        }

        private fun createFbo(w: Int, h: Int): Pair<Int, Int> {
            val tex = IntArray(1)
            val fbo = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                w,
                h,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                null
            )
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                tex[0],
                0
            )
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return fbo[0] to tex[0]
        }

        fun updateFrameSize(w: Int, h: Int) {
            // Source frame textures stay at the fixed encoder size; only pipeline input scaling matters.
        }

        fun updateDecodedFrame() {
            val st = surfaceTexture ?: return
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
        }

        fun uploadOesToFrame(slot: Int) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameFbos[slot])
            GLES20.glViewport(0, 0, outW, outH)
            GLES20.glUseProgram(progOesToRgba)
            bindQuad(progOesToRgba)
            GLES20.glUniformMatrix4fv(
                GLES20.glGetUniformLocation(progOesToRgba, "uTexMatrix"),
                1,
                false,
                texMatrix,
                0
            )
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progOesToRgba, "uExternalTex"), 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        fun rotateFramePair() {
            // Swap texture handles instead of copying pixels.
            val fbo0 = frameFbos[0]
            val tex0 = frameTexs[0]
            frameFbos[0] = frameFbos[1]
            frameTexs[0] = frameTexs[1]
            frameFbos[1] = fbo0
            frameTexs[1] = tex0
        }

        fun computeFlowAndCut() {
            // Pack luma at fine and coarse resolutions.
            drawLumaPack(frameTexs[0], frameTexs[1], lumaFineFbo, BM_W, BM_H)
            drawLumaPack(frameTexs[0], frameTexs[1], lumaCoarseFbo, BM_COARSE_W, BM_COARSE_H)

            // Coarse match -> coarse median.
            drawBlockMatch(
                program = progBlockMatch,
                lumaTex = lumaCoarseTex,
                gridW = BM_COARSE_W,
                gridH = BM_COARSE_H,
                radius = BM_COARSE_RADIUS,
                fbo = coarseFlowFbo,
                viewW = BM_COARSE_W,
                viewH = BM_COARSE_H
            )
            drawMedian(coarseFlowTex, BM_COARSE_W, BM_COARSE_H, coarseMedianFbo)

            // Fine refinement -> flow median.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, flowFbo)
            GLES20.glViewport(0, 0, BM_W, BM_H)
            GLES20.glUseProgram(progRefine)
            bindQuad(progRefine)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lumaFineTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progRefine, "uLuma"), 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coarseMedianTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progRefine, "uCoarseFlow"), 1)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progRefine, "uTexel"), 1f / BM_W, 1f / BM_H)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRefine, "uRadius"), BM_FINE_REFINE_RADIUS)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRefine, "uStaticBias"), BM_STATIC_BIAS)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progRefine, "uMaxFlowUv"), MAX_FLOW_U, MAX_FLOW_V)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRefine, "uFlowBias"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRefine, "uFlowScale"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRefine, "uCoarseBias"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRefine, "uCoarseScale"), 0.5f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

            drawMedian(flowTex, BM_W, BM_H, medianFbo)

            // 1x1 frame cut probe.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, cutFbo)
            GLES20.glViewport(0, 0, 1, 1)
            GLES20.glUseProgram(progCut)
            bindQuad(progCut)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lumaFineTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progCut, "uLuma"), 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        private fun drawLumaPack(prevTex: Int, currTex: Int, fbo: Int, w: Int, h: Int) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(progLumaPack)
            bindQuad(progLumaPack)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progLumaPack, "uPrevFrame"), 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progLumaPack, "uCurrFrame"), 1)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        private fun drawBlockMatch(
            program: Int,
            lumaTex: Int,
            gridW: Int,
            gridH: Int,
            radius: Float,
            fbo: Int,
            viewW: Int,
            viewH: Int
        ) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glViewport(0, 0, viewW, viewH)
            GLES20.glUseProgram(program)
            bindQuad(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lumaTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uLuma"), 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uTexel"), 1f / gridW, 1f / gridH)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uRadius"), radius)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uStaticBias"), BM_STATIC_BIAS)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uMaxFlowUv"), MAX_FLOW_U, MAX_FLOW_V)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFlowBias"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFlowScale"), 0.5f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        private fun drawMedian(srcTex: Int, w: Int, h: Int, fbo: Int) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(progMedian)
            bindQuad(progMedian)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progMedian, "uFlowTex"), 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progMedian, "uTexelSize"), 1f / w, 1f / h)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progMedian, "uFlowBias"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progMedian, "uFlowScale"), 0.5f)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progMedian, "uMaxFlowUv"), MAX_FLOW_U, MAX_FLOW_V)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        fun renderToEncoder(presentationTimeNs: Long, alpha: Float, interpolateFlow: Boolean) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, outW, outH)
            GLES20.glUseProgram(progPresent)
            bindQuad(progPresent)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPresent, "uAspectScale"), 1f, 1f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uManualZoom"), 1f)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPresent, "uPanOffset"), 0f, 0f)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexs[0])
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progPresent, "uPrevTex"), 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexs[1])
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progPresent, "uCurrTex"), 1)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, medianTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progPresent, "uFlowTex"), 2)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPresent, "uFlowTexSize"), BM_W.toFloat(), BM_H.toFloat())
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cutTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progPresent, "uCutTex"), 3)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uCutThreshold"), CUT_THRESHOLD)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uAlpha"), alpha.coerceIn(0f, 1f))
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPresent, "uMaxFlowUv"), MAX_FLOW_U, MAX_FLOW_V)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uFlowBias"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uFlowScale"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uIsBidirGpuFlow"), 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uArtifactMaskStrength"), config.artifactMasking.strength)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uBlendCurve"), config.motionSmoothness.coerceIn(0f, 1f))
            GLES20.glUniform1f(
                GLES20.glGetUniformLocation(progPresent, "uShutterBlur"),
                if (config.filmShutterBlend) 0.42f * config.motionSmoothness.coerceIn(0.35f, 1f) else 0f
            )
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uInterpolationEnabled"), if (interpolateFlow) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uSceneCut"), 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uSplitCompare"), 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uSplitPos"), 0.5f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uShowVectors"), 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uVectorGridCount"), 22f)
            val pt = config.pictureTuning
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uPictureContrast"), pt.contrast)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uPictureSaturation"), pt.saturation)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uPictureWarmth"), pt.warmth)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uPictureSharpness"), pt.sharpness)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPresent, "uVideoTexelSize"), 1f / outW, 1f / outH)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPresent, "uEnhanceStrength"), config.videoEnhance.upscalerStrength)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGLExt.eglPresentationTimeANDROID(EGL14.eglGetCurrentDisplay(), EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW), presentationTimeNs)
            EGL14.eglSwapBuffers(EGL14.eglGetCurrentDisplay(), EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW))
        }

        private fun bindQuad(program: Int) {
            if (program == 0) return
            val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
            val uvLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
            if (posLoc >= 0) {
                quadBuffer.position(0)
                GLES20.glEnableVertexAttribArray(posLoc)
                GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)
            }
            if (uvLoc >= 0) {
                quadBuffer.position(2)
                GLES20.glEnableVertexAttribArray(uvLoc)
                GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)
            }
        }

        fun release() {
            val textures = intArrayOf(
                frameTexs[0], frameTexs[1], lumaFineTex, lumaCoarseTex, coarseFlowTex,
                coarseMedianTex, flowTex, medianTex, cutTex, oesTexId
            )
            val fbos = intArrayOf(
                frameFbos[0], frameFbos[1], lumaFineFbo, lumaCoarseFbo, coarseFlowFbo,
                coarseMedianFbo, flowFbo, medianFbo, cutFbo
            )
            runCatching { GLES20.glDeleteTextures(textures.size, textures, 0) }
            runCatching { GLES20.glDeleteFramebuffers(fbos.size, fbos, 0) }
            val programs = intArrayOf(progOesToRgba, progLumaPack, progBlockMatch, progRefine, progMedian, progCut, progPresent)
            programs.forEach { runCatching { GLES20.glDeleteProgram(it) } }
        }
    }
}
