package com.example.engine.neural

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.data.MotionVectorGrid
import com.example.engine.CpuMotionEstimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * TFLite optical-flow backend with the NNAPI delegate on Android 8.0+ (CPU execution otherwise).
 *
 * Runs the same luma pair the CPU path produces (128x72 in [com.example.engine.SvpGlRenderer]),
 * resamples it to the model's fixed input resolution, and encodes the net's UV flow field into
 * [CpuMotionEstimator.CpuFlowResult] so the renderer consumes it exactly like block-matcher output.
 * See [NeuralBackendPolicy] for the tensor contract; a model that does not match is rejected here
 * and [NeuralBackendManager.flowBackend] stays null (automatic CPU/GPU fallback).
 */
class TfliteFlowBackend private constructor(
    private val interpreter: Interpreter,
    private val modelWidth: Int,
    private val modelHeight: Int,
    private val modelGridW: Int,
    private val modelGridH: Int,
    override val usesNnApi: Boolean
) : NeuralFlowBackend {

    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(modelWidth * modelHeight * 2 * 4)
        .order(ByteOrder.nativeOrder())
    private val outputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(modelGridW * modelGridH * 2 * 4)
        .order(ByteOrder.nativeOrder())

    override suspend fun estimateFlow(
        prevLuma: ByteArray,
        currLuma: ByteArray,
        width: Int,
        height: Int,
        grid: MotionVectorGrid,
        sceneCutThreshold: Float
    ): CpuMotionEstimator.CpuFlowResult = withContext(Dispatchers.Default) {
        val startNs = System.nanoTime()
        val (cols, rows) = NeuralBackendPolicy.analysisGrid(width, height, grid)
        val totalBlocks = cols * rows

        // Same cheap global probe as the CPU estimator: hard cuts skip the net entirely.
        val meanDiff = NeuralFlowEncoder.meanLumaDiff(prevLuma, currLuma, width, height)
        if (meanDiff > sceneCutThreshold) {
            val zeroRgba = ByteArray(totalBlocks * 4)
            var idx = 0
            while (idx < zeroRgba.size) {
                zeroRgba[idx] = 128.toByte()
                zeroRgba[idx + 1] = 128.toByte()
                zeroRgba[idx + 2] = 0
                zeroRgba[idx + 3] = 255.toByte()
                idx += 4
            }
            return@withContext CpuMotionEstimator.CpuFlowResult(
                gridCols = cols,
                gridRows = rows,
                rgbaFlowBytes = zeroRgba,
                isSceneCut = true,
                avgMotionPx = 0f,
                computeTimeMs = (System.nanoTime() - startNs) / 1_000_000f,
                maxFlowUv = NeuralFlowEncoder.MAX_FLOW_UV
            )
        }

        val modelSize = modelWidth * modelHeight
        val modelPrev = ByteArray(modelSize)
        val modelCurr = ByteArray(modelSize)
        NeuralFlowEncoder.resampleLuma(prevLuma, width, height, modelWidth, modelHeight, modelPrev)
        NeuralFlowEncoder.resampleLuma(currLuma, width, height, modelWidth, modelHeight, modelCurr)

        inputBuffer.rewind()
        var p = 0
        while (p < modelPrev.size) {
            inputBuffer.putFloat((modelPrev[p].toInt() and 0xFF) / 255f)
            inputBuffer.putFloat((modelCurr[p].toInt() and 0xFF) / 255f)
            p++
        }
        inputBuffer.rewind()
        outputBuffer.rewind()
        interpreter.run(inputBuffer, outputBuffer)

        // Model grid -> analysis grid (bilinear, UV units preserved), then RGBA8 encode.
        val flowU = FloatArray(modelGridW * modelGridH)
        val flowV = FloatArray(modelGridW * modelGridH)
        outputBuffer.rewind()
        var i = 0
        while (i < flowU.size) {
            flowU[i] = outputBuffer.float
            flowV[i] = outputBuffer.float
            i++
        }
        val dstU = FloatArray(totalBlocks)
        val dstV = FloatArray(totalBlocks)
        NeuralFlowEncoder.resampleGrid(
            srcW = modelGridW,
            srcH = modelGridH,
            dstW = cols,
            dstH = rows,
            srcU = flowU,
            srcV = flowV,
            dstU = dstU,
            dstV = dstV
        )

        CpuMotionEstimator.CpuFlowResult(
            gridCols = cols,
            gridRows = rows,
            rgbaFlowBytes = NeuralFlowEncoder.encode(dstU, dstV, cols, rows),
            isSceneCut = false,
            avgMotionPx = NeuralFlowEncoder.avgMotionPx(dstU, dstV, cols, rows, width, height),
            computeTimeMs = (System.nanoTime() - startNs) / 1_000_000f,
            maxFlowUv = NeuralFlowEncoder.MAX_FLOW_UV
        )
    }

    override fun release() {
        runCatching { interpreter.close() }
    }

    companion object {
        private const val TAG = "TfliteFlowBackend"
        const val FLOW_MODEL_ASSET = "models/flow_net.tflite"

        /** Null when no model is present or it does not match the [1, H, W, 2] -> [1, gh, gw, 2] contract. */
        fun load(context: Context): TfliteFlowBackend? = runCatching {
            val buffer = loadMappedAsset(context, FLOW_MODEL_ASSET)
                ?: NeuralModelStore.fileFor(context, NeuralModelStore.FLOW_MODEL_FILE)?.let { loadMappedFile(it) }
                ?: return null
            var nnapi = false
            val options = Interpreter.Options()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    options.addDelegate(NnApiDelegate())
                    nnapi = true
                }.onFailure {
                    Log.i(TAG, "NNAPI delegate unavailable, running TFLite on CPU: ${it.message}")
                }
            }
            val interpreter = Interpreter(buffer, options)
            val inputShape = interpreter.getInputTensor(0).shape()
            val outputShape = interpreter.getOutputTensor(0).shape()
            require(inputShape.size == 4 && inputShape[0] == 1 && inputShape[3] == 2) {
                "flow model input must be [1, H, W, 2], got ${inputShape.joinToString("x")}"
            }
            require(outputShape.size == 4 && outputShape[0] == 1 && outputShape[3] == 2) {
                "flow model output must be [1, gh, gw, 2], got ${outputShape.joinToString("x")}"
            }
            TfliteFlowBackend(
                interpreter = interpreter,
                modelWidth = inputShape[2],
                modelHeight = inputShape[1],
                modelGridW = outputShape[2],
                modelGridH = outputShape[1],
                usesNnApi = nnapi
            )
        }.getOrElse {
            Log.w(TAG, "neural flow model unavailable: ${it.message}")
            null
        }
    }
}

/** Shared asset loader for the neural backends (mapped read-only file channel). */
internal fun loadMappedAsset(context: Context, assetPath: String): MappedByteBuffer? = runCatching {
    context.assets.open(assetPath).use { input ->
        val file = File(context.cacheDir, assetPath.replace('/', '_'))
        file.outputStream().use { output -> input.copyTo(output) }
        file.inputStream().channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
    }
}.getOrNull()

/** Maps a user-installed model file from filesDir for the neural backends. */
internal fun loadMappedFile(file: File): MappedByteBuffer? = runCatching {
    file.inputStream().channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
}.getOrNull()