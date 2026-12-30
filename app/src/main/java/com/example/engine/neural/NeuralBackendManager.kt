package com.example.engine.neural

import android.content.Context
import android.util.Log
import com.example.data.MotionVectorGrid
import com.example.engine.CpuMotionEstimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A loadable neural optical-flow engine producing the same results as the CPU block matcher. */
interface NeuralFlowBackend {
    /** True when the NNAPI delegate is active (vs. plain CPU execution of the TFLite model). */
    val usesNnApi: Boolean

    suspend fun estimateFlow(
        prevLuma: ByteArray,
        currLuma: ByteArray,
        width: Int,
        height: Int,
        grid: MotionVectorGrid,
        sceneCutThreshold: Float
    ): CpuMotionEstimator.CpuFlowResult

    fun release()
}

/**
 * Process-wide holder for the optional TFLite neural backends.
 *
 * No model is bundled: [warmUp] looks for `assets/models/flow_net.tflite` and
 * `assets/models/sr_x2.tflite`, falling back to user-installed files in `filesDir/models`
 * (Studio Lab import/download), and stays silent (null backends) when both are absent, so the
 * engine keeps running the proven GPU/CPU block matcher and CAS shader path. See
 * [NeuralFlowPolicy] for the exact tensor contract.
 */
object NeuralBackendManager {

    private const val TAG = "NeuralBackendManager"

    @Volatile
    var flowBackend: NeuralFlowBackend? = null
        private set

    @Volatile
    var superResolutionBackend: TfliteSuperResolutionBackend? = null
        private set

    @Volatile
    private var warmUpStarted = false

    val isNeuralFlowReady: Boolean get() = flowBackend != null
    val isNeuralSrReady: Boolean get() = superResolutionBackend != null

    /** Idempotent; loads whichever models are present on a background thread. */
    fun warmUp(context: Context) {
        if (warmUpStarted) return
        warmUpStarted = true
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            flowBackend = TfliteFlowBackend.load(appContext)
            superResolutionBackend = TfliteSuperResolutionBackend.load(appContext)
            Log.i(
                TAG,
                "neural backends: flow=${if (flowBackend != null) "ready" else "absent"} " +
                    "sr=${if (superResolutionBackend != null) "ready" else "absent"}"
            )
        }
    }

    /** Releases and reloads both backends; call after a model is imported or deleted. */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        releaseAll()
        warmUp(appContext)
    }

    /** Test/teardown hook: releases both backends and re-arms [warmUp]. */
    fun releaseAll() {
        runCatching { flowBackend?.release() }
        runCatching { superResolutionBackend?.release() }
        flowBackend = null
        superResolutionBackend = null
        warmUpStarted = false
    }
}