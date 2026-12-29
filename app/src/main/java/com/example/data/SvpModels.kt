package com.example.data

enum class TargetFpsMode(val label: String, val shortLabel: String, val fixedFps: Float?, val multiplier: Float?) {
    MATCH_DISPLAY("Match Display", "Auto Hz", null, null),
    FPS_60("60 FPS", "60", 60f, null),
    FPS_90("90 FPS", "90", 90f, null),
    FPS_120("120 FPS", "120", 120f, null),
    FPS_144("144 FPS", "144", 144f, null),
    MULTIPLIER_2X("2× Source", "2×", null, 2f),
    MULTIPLIER_3X("3× Source", "3×", null, 3f),
    OFF("Off (Native)", "OFF", 0f, null);

    fun resolveTargetFps(sourceFps: Float, displayHz: Float): Float {
        val safeSource = sourceFps.coerceIn(12f, 120f)
        val safeDisplay = displayHz.coerceIn(60f, 165f)
        return when (this) {
            MATCH_DISPLAY -> safeDisplay
            OFF -> safeSource
            else -> fixedFps?.coerceAtMost(safeDisplay)
                ?: (safeSource * (multiplier ?: 2f)).coerceAtMost(safeDisplay)
        }
    }

    companion object {
        /**
         * Picks the optimal hardware display refresh rate mode for [desiredFps].
         * Prefers an exact refresh-rate match (within ±2.5 Hz) so selecting 60 FPS on a
         * 120 Hz screen actually drops the panel to 60 Hz instead of staying locked at 120 Hz.
         */
        fun selectBestDisplayHz(desiredFps: Float, supportedRates: List<Float>): Float {
            val sorted = supportedRates.filter { it >= 24f }.distinct().sorted()
            if (sorted.isEmpty()) return 60f
            val clamped = desiredFps.coerceAtLeast(24f)

            // 1. Exact hardware refresh rate match (e.g., 60 FPS -> 60 Hz, 90 FPS -> 90 Hz)
            val exact = sorted.minByOrNull { kotlin.math.abs(it - clamped) }
            if (exact != null && kotlin.math.abs(exact - clamped) <= 2.5f) {
                return exact
            }

            // 2. Smallest hardware rate >= desiredFps so frames aren't capped below target
            return sorted.firstOrNull { it >= clamped - 1f } ?: sorted.last()
        }
    }
}

enum class ComputeBackend(val label: String, val shortLabel: String, val description: String) {
    AUTO_HYBRID(
        "Auto (Hybrid)",
        "AUTO",
        "Profiles your GPU at startup. Uses GLES 3.0 optical flow on Adreno/Mali GPUs, or multi-core CPU block matching otherwise."
    ),
    GPU_GLES3_ADRENO(
        "GPU (Dense Block Matching)",
        "GPU",
        "Runs a 2-level coarse-to-fine dense diamond-search block matcher: an 80×45 wide search seeds a 160×90 local refinement (±16 px total, parabolic sub-pixel), each level with a 3×3 median/divergence pass plus a frame-level scene-cut probe, storing half-float flow."
    ),
    CPU_MULTICORE(
        "CPU (Multi-Core)",
        "CPU",
        "Runs parallel Diamond-Search block-matching motion estimation across Android CPU cores with GPU frame warping."
    ),
    NEURAL_NNAPI(
        "Neural (TFLite NNAPI)",
        "NEURAL",
        "Experimental: runs a TFLite optical-flow model (assets/models/flow_net.tflite) on the NNAPI delegate when available. Falls back to multi-core CPU block matching when no compatible model is installed."
    )
}

enum class SvpProfile(
    val label: String,
    val badge: String,
    val description: String,
    val defaultMasking: ArtifactMasking,
    val defaultGrid: MotionVectorGrid,
    val defaultSmoothness: Float,
    val defaultFilmShutterBlend: Boolean
) {
    CINEMA_FILM(
        label = "Cinema Film",
        badge = "FILM • 75% + SHUTTER",
        description = "Softens the Soap Opera Effect with 75% cadence smoothing and 180° directional film shutter blur for 24fps movies.",
        defaultMasking = ArtifactMasking.STRONG,
        defaultGrid = MotionVectorGrid.BALANCED_12PX,
        defaultSmoothness = 0.75f,
        defaultFilmShutterBlend = true
    ),
    SMOOTH_SPORTS(
        label = "Smooth Sports",
        badge = "SPORT • 100% CRISP",
        description = "Maximum 100% motion fluidity with crisp unblurred frames. Ideal for sports, fast pans, gaming, and live dance.",
        defaultMasking = ArtifactMasking.WEAK,
        defaultGrid = MotionVectorGrid.FINE_8PX,
        defaultSmoothness = 1.0f,
        defaultFilmShutterBlend = false
    ),
    ADAPTIVE_2M(
        label = "Adaptive (SVP 2m)",
        badge = "2m • 90% BALANCED",
        description = "Balances silky continuous motion with crisp fast-action recovery and bidirectional occlusion fill.",
        defaultMasking = ArtifactMasking.WEAK,
        defaultGrid = MotionVectorGrid.FINE_8PX,
        defaultSmoothness = 0.90f,
        defaultFilmShutterBlend = false
    ),
    ANIME(
        label = "Anime / Cel",
        badge = "ANIME • 85%",
        description = "Strong artifact masking with wider motion blocks to preserve crisp ink outlines in 12–24fps animation.",
        defaultMasking = ArtifactMasking.MEDIUM,
        defaultGrid = MotionVectorGrid.COARSE_16PX,
        defaultSmoothness = 0.85f,
        defaultFilmShutterBlend = false
    );

    companion object {
        fun fromPersistedName(name: String?): SvpProfile = when (name) {
            "CINEMA_FILM", "CINEMA_SMOOTH" -> CINEMA_FILM
            "SMOOTH_SPORTS", "UNIFORM_1M" -> SMOOTH_SPORTS
            "ANIME" -> ANIME
            "ADAPTIVE_2M" -> ADAPTIVE_2M
            else -> ADAPTIVE_2M
        }
    }
}

enum class MotionVectorGrid(val label: String, val blockSizePx: Int, val searchRadiusPx: Int) {
    FINE_8PX("Fine (8 px)", 8, 8),
    BALANCED_12PX("Balanced (12 px)", 12, 10),
    COARSE_16PX("Coarse (16 px)", 16, 12)
}

enum class ArtifactMasking(val label: String, val strength: Float) {
    OFF("Off", 0.0f),
    WEAK("Weak", 0.35f),
    MEDIUM("Medium", 0.65f),
    STRONG("Strong", 0.92f)
}

enum class VideoScaleMode(val label: String, val shortLabel: String) {
    FIT("Fit to Screen", "Fit"),
    CROP("Crop / Zoom", "Crop"),
    STRETCH("Stretch", "Stretch");

    fun next(): VideoScaleMode = when (this) {
        STRETCH -> FIT
        FIT -> CROP
        CROP -> STRETCH
    }
}

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark");

    fun isDark(systemInDarkTheme: Boolean): Boolean = when (this) {
        SYSTEM -> systemInDarkTheme
        LIGHT -> false
        DARK -> true
    }

    fun next(): AppThemeMode = when (this) {
        SYSTEM -> LIGHT
        LIGHT -> DARK
        DARK -> SYSTEM
    }
}

data class PictureTuningConfig(
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val warmth: Float = 0.0f,
    val sharpness: Float = 0.0f
) {
    val isNeutral: Boolean
        get() = kotlin.math.abs(contrast - 1.0f) < 0.01f &&
            kotlin.math.abs(saturation - 1.0f) < 0.01f &&
            kotlin.math.abs(warmth) < 0.01f &&
            sharpness < 0.01f
}

/** Spatial upscaler run inside the present shader (single fused pass, no extra FBO). */
enum class UpscalerMode(val label: String) {
    OFF("Off"),
    CAS_SHARP("CAS Sharp"),
    ANIME4K_LITE("Anime4K-lite"),
    /**
     * Experimental TFLite 2x super-resolution (assets/models/sr_x2.tflite) applied as a texture
     * pre-pass before the fused present shader. Without a compatible model it degrades to CAS
     * Sharp automatically (see NeuralBackendPolicy.resolveUpscaler).
     */
    NEURAL_SR("Neural SR (TFLite)")
}

/** Look-up-table-free grading looks evaluated per pixel in the present shader. */
enum class ColorLookPreset(val label: String) {
    NONE("Neutral"),
    OLED_PUNCH("OLED Punch"),
    ANIME_VIBRANT("Anime Vibrant"),
    WARM_35MM("Warm 35mm"),
    NIGHT_EYE_CARE("Night Eye-Care")
}

/** EOTF / transfer function of a video track. */
enum class VideoColorTransfer {
    SDR,
    PQ_HDR10,
    HLG
}

/** Primaries / matrix of a video track. */
enum class VideoColorSpace {
    BT709,
    BT601,
    BT2020
}

/** Luma/chroma quantization range of a video track. */
enum class VideoColorRange {
    LIMITED,
    FULL
}

/** How HDR sources are presented: tone-mapped to SDR (default) or passed through on capable panels. */
enum class HdrOutputMode(val label: String, val shortLabel: String) {
    AUTO_TONEMAP_SDR("Auto Tone-Map", "SDR"),
    HDR_PASSTHROUGH("HDR Passthrough", "HDR")
}

/**
 * Normalized colour/codec metadata for the active video track. Built from ExoPlayer's [Format]
 * via [fromCodecAndColor]; all detection is pure JVM so it can be unit-tested without a device.
 */
data class VideoColorMetadata(
    val codecMime: String = "",
    val codecs: String? = null,
    val is10Bit: Boolean = false,
    val isDolbyVision: Boolean = false,
    val colorTransfer: VideoColorTransfer = VideoColorTransfer.SDR,
    val colorSpace: VideoColorSpace = VideoColorSpace.BT709,
    val colorRange: VideoColorRange = VideoColorRange.LIMITED
) {
    /** True for PQ (HDR10), HLG, or any Dolby Vision stream. */
    val isHdr: Boolean
        get() = colorTransfer != VideoColorTransfer.SDR || isDolbyVision

    private val codecLabel: String
        get() {
            val mime = codecMime.lowercase()
            val tag = codecs?.lowercase().orEmpty()
            val joined = "$mime $tag"
            return when {
                isDolbyVision -> "Dolby Vision"
                joined.contains("hevc") || joined.contains("h265") ||
                    joined.contains("hev1") || joined.contains("hvc1") -> "HEVC"
                joined.contains("av01") || joined.contains("av1") -> "AV1"
                joined.contains("vp09") || joined.contains("vp9") -> "VP9"
                else -> "Video"
            }
        }

    private val transferLabel: String
        get() = when {
            isDolbyVision -> "Dolby Vision"
            colorTransfer == VideoColorTransfer.PQ_HDR10 -> "HDR10"
            colorTransfer == VideoColorTransfer.HLG -> "HLG"
            else -> "SDR"
        }

    /** Compact label for HUD/Studio badges; null for a plain 8-bit SDR source. */
    val badgeLabel: String?
        get() = when {
            !is10Bit && !isHdr -> null
            is10Bit && isHdr -> "$codecLabel 10-bit · $transferLabel"
            is10Bit -> "10-bit SDR"
            // 8-bit HDR is unusual but still worth surfacing the transfer.
            else -> "$codecLabel · $transferLabel"
        }

    companion object {
        /**
         * Detects the colour/codec profile from a MIME type and a codec string list.
         * Recognises HEVC Main10 (`hev1.2`/`hvc1.2`, `main 10`), VP9 Profile 2 (`vp09.02`),
         * AV1 10-bit (`av01.0.xM.10`), and Dolby Vision (`video/dolby-vision`, `dvhe`, `dvh1`).
         * Returns null when there is not even a video MIME/codec to describe.
         */
        fun fromCodecAndColor(
            codecMime: String?,
            codecs: String? = null,
            bitDepth: Int? = null,
            colorTransfer: VideoColorTransfer = VideoColorTransfer.SDR,
            colorSpace: VideoColorSpace = VideoColorSpace.BT709,
            colorRange: VideoColorRange = VideoColorRange.LIMITED
        ): VideoColorMetadata? {
            val mime = codecMime?.trim()?.lowercase().orEmpty()
            val codec = codecs?.trim()?.lowercase()
            if (mime.isEmpty() && codec.isNullOrEmpty()) return null
            val joined = "$mime ${codec.orEmpty()}"

            val isDolbyVision = joined.contains("dolby-vision") ||
                joined.contains("dvhe") || joined.contains("dvh1") ||
                joined.contains("dvav") || joined.contains("dva1")

            val isHevc = joined.contains("hevc") || joined.contains("h265") ||
                joined.contains("hev1") || joined.contains("hvc1")
            val isAv1 = joined.contains("av01") || joined.contains("av1")
            val isVp9 = joined.contains("vp09") || joined.contains("vp9")

            var tenBit = bitDepth != null && bitDepth >= 10
            if (!tenBit) {
                // Split the codec tag itself (not the MIME type): e.g. "video/x-vnd.on2.vp9"
                // contains dots that would otherwise shift token indices.
                val tokens = codec.orEmpty()
                    .split(',', ';', ' ')
                    .firstOrNull { it.isNotBlank() }
                    .orEmpty()
                    .split('.')
                if (isHevc) {
                    // hev1.2... / hvc1.2... (profile_idc 2 = Main 10)
                    tenBit = joined.contains("main 10") ||
                        (tokens.size >= 2 && tokens[1].toIntOrNull()?.let { it >= 2 } == true)
                } else if (isAv1) {
                    // av01.0.xxM.10 — last component is the bit depth.
                    tenBit = tokens.lastOrNull()?.toIntOrNull()?.let { it >= 10 } == true
                } else if (isVp9) {
                    // vp09.02... — second component is the profile (2 = 10-bit).
                    tenBit = joined.contains("profile 2") ||
                        (tokens.size >= 2 && tokens[1].toIntOrNull()?.let { it >= 2 } == true)
                } else if (isDolbyVision) {
                    // Dolby Vision profiles are 10-bit (or 12-bit) by definition.
                    tenBit = true
                }
            }

            return VideoColorMetadata(
                codecMime = mime,
                codecs = codecs,
                is10Bit = tenBit,
                isDolbyVision = isDolbyVision,
                colorTransfer = colorTransfer,
                colorSpace = colorSpace,
                colorRange = colorRange
            )
        }

        fun empty(): VideoColorMetadata = VideoColorMetadata()
    }
}

/**
 * Visual enhancement settings layered on top of the picture grade: upscaler, 8-bit debanding,
 * HDR tone-mapping, a cinema color look, and the ambient glow (Ambilight) backdrop.
 */
data class VideoEnhanceConfig(
    val upscalerMode: UpscalerMode = UpscalerMode.OFF,
    /** 0..1 strength shared by CAS Sharp / Anime4K-lite. */
    val upscalerStrength: Float = 0.55f,
    val debandEnabled: Boolean = false,
    val colorLook: ColorLookPreset = ColorLookPreset.NONE,
    /** Tone-map HDR10/HLG sources with ACES; the switch is the user's opt-in, activation is automatic. */
    val hdrToneMapEnabled: Boolean = true,
    val ambientGlowEnabled: Boolean = false,
    val ambientGlowIntensity: Float = 0.65f,
    /** Output policy for HDR sources: ACES tone-map to SDR, or passthrough on capable panels. */
    val hdrOutputMode: HdrOutputMode = HdrOutputMode.AUTO_TONEMAP_SDR
) {
    /** True when nothing beyond the default picture is being added. */
    val isNeutral: Boolean
        get() = upscalerMode == UpscalerMode.OFF &&
            !debandEnabled &&
            colorLook == ColorLookPreset.NONE &&
            !ambientGlowEnabled

    fun sanitized(): VideoEnhanceConfig = copy(
        upscalerStrength = upscalerStrength.coerceIn(0f, 1f),
        ambientGlowIntensity = ambientGlowIntensity.coerceIn(0f, 1f)
    )

    fun encode(): String = listOf(
        upscalerMode.name,
        upscalerStrength,
        if (debandEnabled) 1 else 0,
        colorLook.name,
        if (hdrToneMapEnabled) 1 else 0,
        if (ambientGlowEnabled) 1 else 0,
        ambientGlowIntensity,
        hdrOutputMode.name
    ).joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = "|"

        /** Null for blank/corrupt payloads so the caller keeps defaults. */
        fun decode(raw: String?): VideoEnhanceConfig? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(SEPARATOR)
            if (parts.size < 7) return null
            return runCatching {
                VideoEnhanceConfig(
                    upscalerMode = UpscalerMode.entries.find { it.name == parts[0].trim() } ?: UpscalerMode.OFF,
                    upscalerStrength = parts[1].trim().toFloat(),
                    debandEnabled = parts[2].trim() == "1",
                    colorLook = ColorLookPreset.entries.find { it.name == parts[3].trim() } ?: ColorLookPreset.NONE,
                    hdrToneMapEnabled = parts[4].trim() == "1",
                    ambientGlowEnabled = parts[5].trim() == "1",
                    ambientGlowIntensity = parts[6].trim().toFloat(),
                    // Older 7-field payloads have no output-mode field: default to SDR tone-map.
                    hdrOutputMode = parts.getOrNull(7)?.trim()?.let { name ->
                        HdrOutputMode.entries.find { it.name == name }
                    } ?: HdrOutputMode.AUTO_TONEMAP_SDR
                ).sanitized()
            }.getOrNull()
        }
    }
}

/**
 * Subtitle presentation. Rendered live by [com.example.ui.PlayerScreen]'s cue overlay and edited in
 * the Captions sheet / landscape sidebar.
 */
data class SubtitleStyleConfig(
    val delayMs: Long = 0L,
    val fontSizeSp: Float = 16f,
    /** ARGB colour of the glyphs (opaque white by default). */
    val textColorArgb: Long = 0xFFFFFFFFL,
    /** Backing plate opacity, 0 = no plate (outline only), 0.95 = near-opaque. */
    val backgroundAlpha: Float = 0.80f,
    /** Hard edge/displacement outline, used instead of a plate when the plate is transparent. */
    val edgeOutline: Boolean = false,
    /** Distance from the bottom of the video stage, in dp. */
    val bottomPaddingDp: Int = 24
) {
    /** Keeps every field inside the range the UI and renderer are written for. */
    fun clamped(): SubtitleStyleConfig = copy(
        delayMs = delayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS),
        fontSizeSp = fontSizeSp.coerceIn(MIN_FONT_SP, MAX_FONT_SP),
        textColorArgb = textColorArgb and 0xFFFFFFFFL,
        backgroundAlpha = backgroundAlpha.coerceIn(0f, 0.95f),
        bottomPaddingDp = bottomPaddingDp.coerceIn(MIN_BOTTOM_DP, MAX_BOTTOM_DP)
    )

    /** Single-string persistence form so the style survives as one DataStore value. */
    fun encode(): String = listOf(
        delayMs,
        fontSizeSp,
        textColorArgb,
        backgroundAlpha,
        if (edgeOutline) 1 else 0,
        bottomPaddingDp
    ).joinToString(FIELD_SEPARATOR)

    companion object {
        const val FIELD_SEPARATOR = "|"
        const val MIN_DELAY_MS = -5_000L
        const val MAX_DELAY_MS = 5_000L
        const val MIN_FONT_SP = 12f
        const val MAX_FONT_SP = 26f
        const val MIN_BOTTOM_DP = 8
        const val MAX_BOTTOM_DP = 120

        /** Returns null for blank/corrupt payloads so callers can fall back to legacy keys. */
        fun decode(raw: String?): SubtitleStyleConfig? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(FIELD_SEPARATOR)
            if (parts.size < 6) return null
            return runCatching {
                SubtitleStyleConfig(
                    delayMs = parts[0].trim().toLong(),
                    fontSizeSp = parts[1].trim().toFloat(),
                    textColorArgb = parts[2].trim().toLong(),
                    backgroundAlpha = parts[3].trim().toFloat(),
                    edgeOutline = parts[4].trim() == "1",
                    bottomPaddingDp = parts[5].trim().toInt()
                ).clamped()
            }.getOrNull()
        }
    }
}

/**
 * A folder the user granted FlowSync read access to via SAF's `OpenDocumentTree`.
 *
 * [treeUri] is the persisted `content://.../tree/...` URI; [displayName] is only for the chip label.
 */
data class LocalFolderBookmark(
    val treeUri: String,
    val displayName: String
) {
    /** One-line form, escaped so folder names may contain any character. */
    fun encode(): String = "${escape(displayName)}$FIELD_SEPARATOR${escape(treeUri)}"

    companion object {
        private const val FIELD_SEPARATOR = "\t"
        private const val LIST_SEPARATOR = "\n"

        fun encodeList(bookmarks: List<LocalFolderBookmark>): String =
            bookmarks.joinToString(LIST_SEPARATOR) { it.encode() }

        /** Unknown or malformed lines are dropped; duplicate tree URIs keep the first entry. */
        fun decodeList(raw: String?): List<LocalFolderBookmark> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(LIST_SEPARATOR)
                .mapNotNull { decode(it) }
                .distinctBy { it.treeUri }
        }

        fun decode(line: String?): LocalFolderBookmark? {
            if (line.isNullOrBlank()) return null
            val parts = line.split(FIELD_SEPARATOR)
            if (parts.size != 2) return null
            val name = unescape(parts[0])
            val uri = unescape(parts[1])
            if (uri.isBlank()) return null
            return LocalFolderBookmark(
                treeUri = uri,
                displayName = name.ifBlank { "Local Folder" }
            )
        }

        internal fun escape(value: String): String = buildString {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '\t' -> append("\\t")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    else -> append(ch)
                }
            }
        }

        internal fun unescape(value: String): String = buildString {
            var index = 0
            while (index < value.length) {
                val ch = value[index]
                if (ch == '\\' && index + 1 < value.length) {
                    index++
                    when (value[index]) {
                        't' -> append('\t')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        '\\' -> append('\\')
                        else -> { append('\\'); append(value[index]) }
                    }
                } else {
                    append(ch)
                }
                index++
            }
        }
    }
}

/** One video file found inside a bookmarked SAF folder. */
data class LocalMediaFile(
    val uri: String,
    val displayName: String,
    /** Clean `Movie (Year)` / `Series · SxxExx` label from [ExternalIntentParser.parseMediaTitle]. */
    val parsedTitle: String,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val mimeType: String = ""
)

/** A loaded page of discovery/search results plus the cursor for the page that follows it. */
data class DiscoveryPage(
    val videos: List<DiscoveryVideo> = emptyList(),
    val nextToken: String? = null
)

/** Page arithmetic for the discovery rail; pure so the pager behaviour is unit-testable. */
object DiscoveryPager {
    /** Upper bound on cached pages, so a long browsing session cannot grow without limit. */
    const val MAX_CACHED_PAGES = 12

    fun canGoPrevious(pageIndex: Int): Boolean = pageIndex > 0

    fun canGoNext(currentPage: DiscoveryPage?): Boolean = !currentPage?.nextToken.isNullOrBlank()

    fun pageLabel(pageIndex: Int): String = "Page ${pageIndex + 1}"

    /** Appends [page] and drops the oldest entries once the cache cap is exceeded. */
    fun append(pages: List<DiscoveryPage>, page: DiscoveryPage): List<DiscoveryPage> =
        (pages + page).takeLast(MAX_CACHED_PAGES)
}

/** YouTube discovery rails shown on Home; the query is what actually hits NewPipe. */
enum class DiscoveryCategory(val label: String, val query: String) {
    K_POP_MV("K-Pop MV", "K-pop music video 4k"),
    ANIME("Anime", "anime opening 4k"),
    ACTION_TRAILERS("Action / Trailers", "action movie trailer 4k"),
    GAMING("Gaming", "gaming highlights 4k"),
    NATURE("Nature", "nature 4k drone");

    companion object {
        val DEFAULT = K_POP_MV

        fun fromPersistedName(name: String?): DiscoveryCategory =
            entries.find { it.name == name } ?: DEFAULT
    }
}

/** One discoverable YouTube video (metadata only; resolved on play). */
data class DiscoveryVideo(
    val id: String,
    val title: String,
    val author: String = "",
    val url: String,
    val thumbnailUrl: String? = null,
    val durationText: String = ""
)

data class VideoProgressEntry(
    val url: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isResumable: Boolean
        get() = positionMs >= 3_000L && (durationMs <= 0L || (positionMs < durationMs - 8_000L && progressFraction < 0.95f))
}

data class QueueMediaItem(
    val id: String,
    val title: String,
    val url: String,
    val sourceType: StreamSourceType,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val isLocal: Boolean = false
)

data class BenchmarkGridResult(
    val grid: MotionVectorGrid,
    val avgFrameTimeMs: Float,
    val estimatedMaxFps: Float,
    val sustains60Fps: Boolean,
    val sustainsDisplayHz: Boolean
)

data class BenchmarkSummary(
    val backendUsed: ComputeBackend,
    val deviceLabel: String,
    val displayHz: Float,
    val gridResults: List<BenchmarkGridResult>,
    val recommendedGrid: MotionVectorGrid,
    val recommendedBackend: ComputeBackend,
    val recommendedTargetFps: TargetFpsMode,
    val verdictNote: String,
    val completedAtMs: Long = System.currentTimeMillis()
)

enum class LoopMode(val label: String, val shortLabel: String, val description: String) {
    OFF(
        label = "Loop Off",
        shortLabel = "OFF",
        description = "Plays the current video through once and then advances the Up Next queue."
    ),
    LOOP_ONE(
        label = "Repeat One",
        shortLabel = "1×",
        description = "Restarts this video seamlessly when it ends (ExoPlayer REPEAT_MODE_ONE)."
    ),
    AB_LOOP(
        label = "A–B Loop",
        shortLabel = "A–B",
        description = "Repeats only the section between point A and point B."
    );

    val isLooping: Boolean
        get() = this != OFF

    fun next(): LoopMode = when (this) {
        OFF -> LOOP_ONE
        LOOP_ONE -> AB_LOOP
        AB_LOOP -> OFF
    }

    companion object {
        fun fromPersistedName(name: String?): LoopMode =
            entries.find { it.name == name } ?: OFF
    }
}

/**
 * Immutable A–B loop region. Bounds are stored independently so the user can set A first and B
 * later; the region only becomes active once both points are valid and far enough apart.
 */
data class AbLoopBounds(
    val startMs: Long? = null,
    val endMs: Long? = null
) {
    val hasStart: Boolean
        get() = startMs != null

    val isComplete: Boolean
        get() {
            val a = startMs ?: return false
            val b = endMs ?: return false
            return b - a >= MIN_SPAN_MS
        }

    val spanMs: Long
        get() = if (isComplete) (endMs!! - startMs!!) else 0L

    /** Clamps both points into `0..durationMs` and drops B when it no longer forms a usable span. */
    fun sanitized(durationMs: Long): AbLoopBounds {
        val upper = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val a = startMs?.coerceIn(0L, upper)
        val b = endMs?.coerceIn(0L, upper)
        return when {
            a == null -> AbLoopBounds(null, null)
            b == null || b - a < MIN_SPAN_MS -> AbLoopBounds(a, null)
            else -> AbLoopBounds(a, b)
        }
    }

    /** Marks point A at [positionMs]; clears an existing B that would sit before the new A. */
    fun withStart(positionMs: Long, durationMs: Long): AbLoopBounds {
        val a = positionMs.coerceAtLeast(0L)
        val keepB = endMs?.takeIf { it - a >= MIN_SPAN_MS }
        return AbLoopBounds(a, keepB).sanitized(durationMs)
    }

    /** Marks point B at [positionMs]; keeps the existing A when it still forms a usable span. */
    fun withEnd(positionMs: Long, durationMs: Long): AbLoopBounds {
        val b = positionMs.coerceAtLeast(0L)
        val keepA = startMs?.takeIf { b - it >= MIN_SPAN_MS }
        return AbLoopBounds(keepA, b).sanitized(durationMs)
    }

    fun cleared(): AbLoopBounds = AbLoopBounds(null, null)

    fun shouldWrapBack(positionMs: Long): Boolean = isComplete && positionMs >= endMs!!

    fun wrapTargetMs(): Long? = if (isComplete) startMs else null

    companion object {
        const val MIN_SPAN_MS = 500L

        /**
         * Pure A–B loop trigger used by the playback position ticker (and unit tests):
         * returns the seek target when playback has reached/passed point B, otherwise null.
         */
        fun seekTarget(
            loopMode: LoopMode,
            startMs: Long?,
            endMs: Long?,
            positionMs: Long,
            durationMs: Long
        ): Long? {
            if (loopMode != LoopMode.AB_LOOP) return null
            val bounds = AbLoopBounds(startMs, endMs).sanitized(durationMs)
            return if (bounds.shouldWrapBack(positionMs)) bounds.wrapTargetMs() else null
        }
    }
}

enum class AudioPreset(
    val label: String,
    val bandLevelsMb: List<Int>,
    val bassBoostStrength: Int,
    val loudnessGainMb: Int
) {
    FLAT("Flat", listOf(0, 0, 0, 0, 0), 0, 0),
    CINEMA("Cinema", listOf(300, 180, 0, 160, 260), 320, 200),
    VOCAL_BOOST("Vocal", listOf(-150, 60, 420, 300, 90), 0, 160),
    VOICE_CLARITY("Voice Clarity", listOf(-400, -100, 300, 500, -100), 0, 350),
    BASS_BOOST("Bass", listOf(520, 380, 40, -80, -140), 700, 240),
    NIGHT_MODE("Night", listOf(-170, -60, 240, 200, -220), 120, 560),
    CUSTOM("Custom", listOf(0, 0, 0, 0, 0), 0, 0);

    companion object {
        fun fromPersistedName(name: String?): AudioPreset =
            entries.find { it.name == name } ?: FLAT
    }
}

/**
 * Equalizer / bass boost / loudness configuration applied to ExoPlayer's audio session.
 * All levels are in millibels (mB), matching `android.media.audiofx.Equalizer`.
 */
data class AudioEnhancementConfig(
    val enabled: Boolean = false,
    val preset: AudioPreset = AudioPreset.FLAT,
    val bandLevelsMb: List<Int> = AudioPreset.FLAT.bandLevelsMb,
    val bassBoostStrength: Int = AudioPreset.FLAT.bassBoostStrength,
    val loudnessGainMb: Int = AudioPreset.FLAT.loudnessGainMb,
    /** Audio sync delay in ms (-500..+500) to compensate Bluetooth earbud latency. */
    val audioDelayMs: Long = 0L
) {
    val isNeutral: Boolean
        get() = normalizedBandLevels().all { it == 0 } &&
            bassBoostStrength == 0 &&
            loudnessGainMb == 0 &&
            audioDelayMs == 0L

    /** Exactly [BAND_COUNT] entries clamped into the Equalizer mB range. */
    fun normalizedBandLevels(): List<Int> {
        val clamped = bandLevelsMb.map { it.coerceIn(MIN_BAND_MB, MAX_BAND_MB) }
        return when {
            clamped.size == BAND_COUNT -> clamped
            clamped.size > BAND_COUNT -> clamped.take(BAND_COUNT)
            else -> clamped + List(BAND_COUNT - clamped.size) { 0 }
        }
    }

    fun sanitized(): AudioEnhancementConfig = copy(
        bandLevelsMb = normalizedBandLevels(),
        bassBoostStrength = bassBoostStrength.coerceIn(0, MAX_BASS_STRENGTH),
        loudnessGainMb = loudnessGainMb.coerceIn(0, MAX_LOUDNESS_GAIN_MB),
        audioDelayMs = audioDelayMs.coerceIn(MIN_AUDIO_DELAY_MS, MAX_AUDIO_DELAY_MS)
    )

    /** Applies a preset's curve; [AudioPreset.CUSTOM] keeps the current user-drawn curve. */
    fun withPreset(next: AudioPreset, enable: Boolean = enabled): AudioEnhancementConfig {
        if (next == AudioPreset.CUSTOM) return copy(preset = next, enabled = enable)
        return copy(
            enabled = enable,
            preset = next,
            bandLevelsMb = next.bandLevelsMb,
            bassBoostStrength = next.bassBoostStrength,
            loudnessGainMb = next.loudnessGainMb
        ).sanitized()
    }

    /** Dragging one band implicitly switches the preset chip to CUSTOM. */
    fun withBandLevel(index: Int, levelMb: Int): AudioEnhancementConfig {
        if (index !in 0 until BAND_COUNT) return this
        val bands = normalizedBandLevels().toMutableList()
        bands[index] = levelMb.coerceIn(MIN_BAND_MB, MAX_BAND_MB)
        return copy(preset = AudioPreset.CUSTOM, bandLevelsMb = bands)
    }

    fun withBassBoost(strength: Int): AudioEnhancementConfig = copy(
        preset = AudioPreset.CUSTOM,
        bassBoostStrength = strength.coerceIn(0, MAX_BASS_STRENGTH)
    )

    fun withLoudnessGain(gainMb: Int): AudioEnhancementConfig = copy(
        preset = AudioPreset.CUSTOM,
        loudnessGainMb = gainMb.coerceIn(0, MAX_LOUDNESS_GAIN_MB)
    )

    /** Adjusts Bluetooth audio sync delay independently of the EQ curve/preset. */
    fun withAudioDelay(delayMs: Long): AudioEnhancementConfig = copy(
        audioDelayMs = delayMs.coerceIn(MIN_AUDIO_DELAY_MS, MAX_AUDIO_DELAY_MS)
    )

    /** Flat, disabled baseline. */
    fun reset(): AudioEnhancementConfig = AudioEnhancementConfig(enabled = enabled)

    /** Compact persistence form: `enabled|PRESET|b0,b1,b2,b3,b4|bass|gain|delayMs`. */
    fun encode(): String {
        val clean = sanitized()
        return listOf(
            if (clean.enabled) "1" else "0",
            clean.preset.name,
            clean.normalizedBandLevels().joinToString(","),
            clean.bassBoostStrength.toString(),
            clean.loudnessGainMb.toString(),
            clean.audioDelayMs.toString()
        ).joinToString("|")
    }

    companion object {
        const val BAND_COUNT = 5
        const val MIN_BAND_MB = -1500
        const val MAX_BAND_MB = 1500
        const val MAX_BASS_STRENGTH = 1000
        const val MAX_LOUDNESS_GAIN_MB = 1000
        const val MIN_AUDIO_DELAY_MS = -500L
        const val MAX_AUDIO_DELAY_MS = 500L
        const val AUDIO_DELAY_STEP_MS = 25L

        private val BAND_LABELS = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

        fun bandLabel(index: Int): String = BAND_LABELS.getOrElse(index) { "Band ${index + 1}" }

        fun fromPreset(preset: AudioPreset, enable: Boolean = true): AudioEnhancementConfig =
            AudioEnhancementConfig(enabled = enable).withPreset(preset, enable = enable)

        /** Parses [encode] output (both legacy 5-field and 6-field with delayMs); null on corrupt input. */
        fun decode(raw: String?): AudioEnhancementConfig? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split('|')
            if (parts.size != 5 && parts.size != 6) return null
            val bands = parts[2].split(',').mapNotNull { it.trim().toIntOrNull() }
            if (bands.size != BAND_COUNT) return null
            val bass = parts[3].trim().toIntOrNull() ?: return null
            val gain = parts[4].trim().toIntOrNull() ?: return null
            val delay = if (parts.size == 6) parts[5].trim().toLongOrNull() ?: 0L else 0L
            return AudioEnhancementConfig(
                enabled = parts[0].trim() == "1",
                preset = AudioPreset.fromPersistedName(parts[1].trim()),
                bandLevelsMb = bands,
                bassBoostStrength = bass,
                loudnessGainMb = gain,
                audioDelayMs = delay
            ).sanitized()
        }
    }
}

data class SvpConfig(
    val targetFpsMode: TargetFpsMode = TargetFpsMode.MATCH_DISPLAY,
    val computeBackend: ComputeBackend = ComputeBackend.AUTO_HYBRID,
    val svpProfile: SvpProfile = SvpProfile.ADAPTIVE_2M,
    val vectorGrid: MotionVectorGrid = MotionVectorGrid.BALANCED_12PX,
    val artifactMasking: ArtifactMasking = ArtifactMasking.WEAK,
    val motionSmoothness: Float = 0.90f,
    val filmShutterBlend: Boolean = false,
    val sceneChangeThreshold: Float = 0.28f,
    val fullscreenScaleMode: VideoScaleMode = VideoScaleMode.STRETCH,
    val splitScreenCompare: Boolean = false,
    val splitDividerRatio: Float = 0.5f,
    val showMotionVectors: Boolean = false,
    val showTelemetryHud: Boolean = true,
    val cpuThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8),
    val backgroundAudioEnabled: Boolean = true,
    val autoPlayQueue: Boolean = true,
    val pictureTuning: PictureTuningConfig = PictureTuningConfig(),
    val videoEnhance: VideoEnhanceConfig = VideoEnhanceConfig(),
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val audioEnhancement: AudioEnhancementConfig = AudioEnhancementConfig(),
    /** Quick-skip mark used when a video has no chapter markers (30/60/85/90 s). */
    val skipIntroFallbackSeconds: Int = 85,
    /** Detects duplicate consecutive frames (e.g. anime on twos/threes) for smoother cadence. */
    val smartAnimeCadenceEnabled: Boolean = false,
    /** User-defined OP window start in seconds; SkipHintEngine.UNSET_SECONDS (-1) disables it. */
    val customSkipStartSeconds: Int = -1,
    /** User-defined OP window end in seconds; must be greater than the start to offer a skip. */
    val customSkipEndSeconds: Int = -1
)

data class GpuCapabilities(
    val glVendor: String = "Detecting…",
    val glRenderer: String = "Initializing OpenGL ES…",
    val glVersion: String = "GLES 3.0",
    val isAdreno: Boolean = false,
    val adrenoModel: String? = null,
    val isMali: Boolean = false,
    val isSoftwareRenderer: Boolean = false,
    val supportsGles3: Boolean = true,
    val supportsFp16Flow: Boolean = false,
    val cpuCores: Int = Runtime.getRuntime().availableProcessors(),
    val maxDisplayHz: Float = 60f,
    val supportedRefreshRates: List<Float> = listOf(60f),
    val recommendedBackend: ComputeBackend = ComputeBackend.GPU_GLES3_ADRENO,
    val optimizationNote: String = "Profiling GPU shader throughput and CPU cores…"
)

data class InterpolationTelemetry(
    val sourceFps: Float = 24f,
    val outputFps: Float = 0f,
    val targetFps: Float = 60f,
    val frameTimeMs: Float = 0f,
    val flowComputeMs: Float = 0f,
    val activeBackendLabel: String = "GPU • GLES3",
    val isUsingGpuFlow: Boolean = true,
    val sceneCutActive: Boolean = false,
    val avgMotionPx: Float = 0f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val interpolatedFramesTotal: Long = 0L,
    val fpsHistory: List<Float> = emptyList()
)

enum class StreamSourceType(val badge: String) {
    YOUTUBE("YouTube"),
    HLS("HLS"),
    DASH("DASH"),
    RTSP("RTSP"),
    DIRECT_URL("Stream"),
    LOCAL_FILE("Local")
}

data class QualityOption(
    val label: String,
    val videoUrl: String,
    val audioUrl: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val mimeType: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val audioHeaders: Map<String, String> = emptyMap()
)

data class YouTubeAudioTrackOption(
    val id: String,
    val label: String,
    val language: String? = null,
    val detail: String? = null,
    val audioUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val isOriginal: Boolean = false
)

data class OnlineMediaMatch(
    val imdbId: String,
    val title: String,
    val year: String? = null,
    val type: String = "movie"
)

data class OnlineSubtitleResult(
    val id: String,
    val label: String,
    val language: String,
    val languageCode: String = "",
    val downloadUrl: String,
    val provider: String,
    val mimeType: String = "application/x-subrip",
    val headers: Map<String, String> = emptyMap()
)

data class ResolvedMedia(
    val title: String,
    val author: String,
    val videoUrl: String,
    val audioUrl: String? = null,
    val originalUrl: String,
    val sourceType: StreamSourceType,
    val thumbnailUrl: String? = null,
    val qualityLabel: String = "Auto",
    val availableQualities: List<QualityOption> = emptyList(),
    val availableAudioTracks: List<YouTubeAudioTrackOption> = emptyList(),
    val availableSubtitles: List<OnlineSubtitleResult> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val audioHeaders: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val reportedFps: Float = 24f,
    val chapters: List<MediaChapter> = emptyList(),
    val previewFrames: VideoPreviewFrameSet? = null
)

data class RecentStreamItem(
    val id: String,
    val title: String,
    val url: String,
    val sourceType: StreamSourceType,
    val thumbnailUrl: String? = null,
    val subtitle: String = "",
    val lastPlayedMs: Long = System.currentTimeMillis()
)

data class CuratedTestStream(
    val id: String,
    val title: String,
    val subtitle: String,
    val url: String,
    val sourceFpsBadge: String,
    val resolutionBadge: String,
    val sourceType: StreamSourceType,
    val thumbnailUrl: String? = null
)

data class MediaTrackOption(
    val id: String,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val label: String,
    val language: String? = null,
    val detail: String? = null,
    val isSelected: Boolean = false,
    val isOriginal: Boolean = false,
    val streamUrl: String? = null,
    val streamHeaders: Map<String, String> = emptyMap()
)

data class ExternalSubtitleConfig(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sourceUriString: String = uriString
)
