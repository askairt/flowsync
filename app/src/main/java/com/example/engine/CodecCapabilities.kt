package com.example.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import com.example.data.VideoColorSpace
import com.example.data.VideoColorTransfer
import kotlin.math.pow

/**
 * Snapshot of device hardware decoder and display panel support for 10-bit / HDR playback.
 * Pure data class so formatting and capability gates remain unit-testable on the JVM.
 */
data class CodecCapabilitySummary(
    val hevc10BitHardware: Boolean = false,
    val vp9Profile2Hardware: Boolean = false,
    val av110BitHardware: Boolean = false,
    val dolbyVisionHardware: Boolean = false,
    val panelHdr10: Boolean = false,
    val panelHlg: Boolean = false,
    val panelDolbyVision: Boolean = false
) {
    val panelSupportsHdr: Boolean
        get() = panelHdr10 || panelHlg || panelDolbyVision

    fun compactSummary(): String {
        val decoders = buildList {
            if (hevc10BitHardware) add("HEVC-10")
            if (vp9Profile2Hardware) add("VP9-P2")
            if (av110BitHardware) add("AV1-10")
            if (dolbyVisionHardware) add("DV")
        }.ifEmpty { listOf("8-bit only") }
        val panel = buildList {
            if (panelHdr10) add("HDR10")
            if (panelHlg) add("HLG")
            if (panelDolbyVision) add("DV")
        }.ifEmpty { listOf("SDR") }
        return "Decoders: ${decoders.joinToString(" · ")}  |  Panel: ${panel.joinToString(" · ")}"
    }

    companion object {
        val EMPTY = CodecCapabilitySummary()
    }
}

/**
 * Probes Android [MediaCodecList] and [Display.HdrCapabilities] for 10-bit / HDR support.
 * Never throws on emulators or stripped vendor ROMs.
 */
object CodecCapabilities {

    fun probe(context: Context): CodecCapabilitySummary = runCatching {
        var hevc10 = false
        var vp9P2 = false
        var av110 = false
        var dv = false

        val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
        for (info in codecList.codecInfos) {
            if (info.isEncoder) continue
            val isHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                val lower = info.name.lowercase()
                !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") && !lower.contains("sw")
            }
            if (!isHardware) continue

            for (mime in info.supportedTypes) {
                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                val profiles = caps.profileLevels ?: continue
                when (mime.lowercase()) {
                    "video/hevc" -> {
                        if (profiles.any {
                                it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                                    it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                        it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                            }
                        ) {
                            hevc10 = true
                        }
                    }
                    "video/x-vnd.on2.vp9" -> {
                        if (profiles.any {
                                it.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2 ||
                                    it.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR ||
                                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                        it.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus)
                            }
                        ) {
                            vp9P2 = true
                        }
                    }
                    "video/av01" -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && profiles.any {
                                it.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                                    it.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                                    it.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
                            }
                        ) {
                            av110 = true
                        }
                    }
                    "video/dolby-vision" -> {
                        if (profiles.isNotEmpty()) dv = true
                    }
                }
            }
        }

        var panelHdr10 = false
        var panelHlg = false
        var panelDv = false
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val hdrTypes = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities?.supportedHdrTypes
        if (hdrTypes != null) {
            for (t in hdrTypes) {
                when (t) {
                    Display.HdrCapabilities.HDR_TYPE_HDR10,
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> panelHdr10 = true
                    Display.HdrCapabilities.HDR_TYPE_HLG -> panelHlg = true
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> panelDv = true
                }
            }
        }

        CodecCapabilitySummary(
            hevc10BitHardware = hevc10,
            vp9Profile2Hardware = vp9P2,
            av110BitHardware = av110,
            dolbyVisionHardware = dv,
            panelHdr10 = panelHdr10,
            panelHlg = panelHlg,
            panelDolbyVision = panelDv
        )
    }.getOrDefault(CodecCapabilitySummary.EMPTY)

    /** True when the current API level, display panel, and source allow HDR passthrough. */
    fun canUseHdrPassthrough(
        sdkInt: Int,
        panelSupportsHdr: Boolean,
        sourceIsHdr: Boolean
    ): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && panelSupportsHdr && sourceIsHdr
}

/**
 * Pure-JVM reference implementation mirroring the GLSL EOTF, BT.2020 -> BT.709 gamut matrix,
 * Narkowicz ACES tone-map, and sRGB OETF in `OpticalFlowShaders.MCFI_WARP_PRESENT_FS`.
 */
object HdrColorMath {

    private const val PQ_M1 = 0.1593017578125f
    private const val PQ_M2 = 78.84375f
    private const val PQ_C1 = 0.8359375f
    private const val PQ_C2 = 18.8515625f
    private const val PQ_C3 = 18.6875f

    /** ST.2084 PQ inverse EOTF scaled to SDR reference white (203 nits -> ~1.0). */
    fun pqToLinearSdr(e: Float): Float {
        val v = e.coerceIn(0f, 1f)
        if (v == 0f) return 0f
        val vp = v.pow(1f / PQ_M2)
        val num = (vp - PQ_C1).coerceAtLeast(0f)
        val den = (PQ_C2 - PQ_C3 * vp).coerceAtLeast(1e-6f)
        val nits = 10000f * (num / den).pow(1f / PQ_M1)
        return (nits / 203f).coerceAtLeast(0f)
    }

    /** HLG inverse OETF scaled to linear light. */
    fun hlgToLinear(e: Float): Float {
        val v = e.coerceIn(0f, 1f)
        val a = 0.17883277f
        val b = 0.28466892f
        val c = 0.55991073f
        return if (v <= 0.5f) {
            (v * v) / 3f
        } else {
            (kotlin.math.exp(((v - c) / a).toDouble()).toFloat() + b) / 12f
        }
    }

    /** BT.2020 linear RGB -> BT.709 linear RGB matrix (row sums equal 1.0, preserves D65 white). */
    fun bt2020ToBt709(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val outR = (1.6605f * r - 0.5876f * g - 0.0728f * b).coerceAtLeast(0f)
        val outG = (-0.1246f * r + 1.1329f * g - 0.0083f * b).coerceAtLeast(0f)
        val outB = (-0.0182f * r - 0.1006f * g + 1.1187f * b).coerceAtLeast(0f)
        return Triple(outR, outG, outB)
    }

    /** Narkowicz ACES filmic shoulder curve. */
    fun acesToneMap(x: Float): Float {
        val v = x.coerceAtLeast(0f)
        return ((v * (2.51f * v + 0.03f)) / (v * (2.43f * v + 0.59f) + 0.14f)).coerceIn(0f, 1f)
    }

    /** Linear -> sRGB OETF. */
    fun linearToSrgb(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return if (v <= 0.0031308f) {
            v * 12.92f
        } else {
            1.055f * v.pow(1f / 2.4f) - 0.055f
        }
    }

    fun shaderTransferId(transfer: VideoColorTransfer): Int = when (transfer) {
        VideoColorTransfer.SDR -> 0
        VideoColorTransfer.PQ_HDR10 -> 1
        VideoColorTransfer.HLG -> 2
    }

    fun shaderColorSpaceId(space: VideoColorSpace): Int = when (space) {
        VideoColorSpace.BT709 -> 0
        VideoColorSpace.BT2020 -> 1
        VideoColorSpace.BT601 -> 2
    }
}
