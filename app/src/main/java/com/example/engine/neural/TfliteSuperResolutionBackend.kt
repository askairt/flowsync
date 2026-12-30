package com.example.engine.neural

import android.content.Context
import android.os.Build
import android.util.Log
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * TFLite super-resolution backend for the Engine Lab "Neural SR" upscaler mode.
 *
 * The renderer blits the current frame into [inputWidth]x[inputHeight] RGBA8, this backend runs
 * the model (NNAPI delegate on Android 8.0+, CPU otherwise) and returns a 2x RGBA8 frame that the
 * present pass samples in place of the decoder texture. When no compatible `sr_x2.tflite` asset is
 * present, [NeuralBackendManager.superResolutionBackend] stays null and the upscaler selection
 * falls back to the CAS shader path (see [NeuralBackendPolicy.resolveUpscaler]).
 */
class TfliteSuperResolutionBackend private constructor(
    private val interpreter: Interpreter,
    val inputWidth: Int,
    val inputHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val usesNnApi: Boolean
) {

    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(inputWidth * inputHeight * 3 * 4)
        .order(ByteOrder.nativeOrder())
    private val outputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(outputWidth * outputHeight * 3 * 4)
        .order(ByteOrder.nativeOrder())

    /**
     * Runs one frame. [inputRgba] is `inputWidth * inputHeight * 4` bytes (glReadPixels layout).
     * Returns `outputWidth * outputHeight * 4` RGBA8 bytes, or null when inference fails so the
     * caller can fall back to the unsuper-resolved frame for this tick.
     */
    fun superResolve(inputRgba: ByteArray): ByteArray? = runCatching {
        require(inputRgba.size == inputWidth * inputHeight * 4) {
            "expected ${inputWidth * inputHeight * 4} RGBA bytes, got ${inputRgba.size}"
        }
        inputBuffer.rewind()
        var i = 0
        while (i < inputWidth * inputHeight) {
            val o = i * 4
            inputBuffer.putFloat((inputRgba[o].toInt() and 0xFF) / 255f)
            inputBuffer.putFloat((inputRgba[o + 1].toInt() and 0xFF) / 255f)
            inputBuffer.putFloat((inputRgba[o + 2].toInt() and 0xFF) / 255f)
            i++
        }
        inputBuffer.rewind()
        outputBuffer.rewind()
        interpreter.run(inputBuffer, outputBuffer)

        val pixels = outputWidth * outputHeight
        val out = ByteArray(pixels * 4)
        var w = 0
        while (w < pixels) {
            val r = (outputBuffer.float.coerceIn(0f, 1f) * 255f).toInt()
            val g = (outputBuffer.float.coerceIn(0f, 1f) * 255f).toInt()
            val b = (outputBuffer.float.coerceIn(0f, 1f) * 255f).toInt()
            val o = w * 4
            out[o] = r.toByte()
            out[o + 1] = g.toByte()
            out[o + 2] = b.toByte()
            out[o + 3] = 255.toByte()
            w++
        }
        out
    }.getOrElse {
        Log.w(TAG, "neural SR frame failed: ${it.message}")
        null
    }

    fun release() {
        runCatching { interpreter.close() }
    }

    companion object {
        private const val TAG = "TfliteSuperResolution"
        const val SR_MODEL_ASSET = "models/sr_x2.tflite"

        /** Null when no model is present or it is not a 2x RGB->RGB model matching the contract. */
        fun load(context: Context): TfliteSuperResolutionBackend? = runCatching {
            val buffer = loadMappedAsset(context, SR_MODEL_ASSET)
                ?: NeuralModelStore.fileFor(context, NeuralModelStore.SR_MODEL_FILE)?.let { loadMappedFile(it) }
                ?: return null
            var nnapi = false
            val options = Interpreter.Options()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    options.addDelegate(NnApiDelegate())
                    nnapi = true
                }.onFailure {
                    Log.i(TAG, "NNAPI delegate unavailable, running SR on CPU: ${it.message}")
                }
            }
            val interpreter = Interpreter(buffer, options)
            val inputShape = interpreter.getInputTensor(0).shape()
            val outputShape = interpreter.getOutputTensor(0).shape()
            require(inputShape.size == 4 && inputShape[0] == 1 && inputShape[3] == 3) {
                "SR model input must be [1, H, W, 3], got ${inputShape.joinToString("x")}"
            }
            require(outputShape.size == 4 && outputShape[0] == 1 && outputShape[3] == 3) {
                "SR model output must be [1, 2H, 2W, 3], got ${outputShape.joinToString("x")}"
            }
            require(outputShape[1] == inputShape[1] * 2 && outputShape[2] == inputShape[2] * 2) {
                "SR model must upscale exactly 2x, got ${outputShape[1]}x${outputShape[2]} from " +
                    "${inputShape[1]}x${inputShape[2]}"
            }
            TfliteSuperResolutionBackend(
                interpreter = interpreter,
                inputWidth = inputShape[2],
                inputHeight = inputShape[1],
                outputWidth = outputShape[2],
                outputHeight = outputShape[1],
                usesNnApi = nnapi
            )
        }.getOrElse {
            Log.w(TAG, "neural SR model unavailable: ${it.message}")
            null
        }
    }
}