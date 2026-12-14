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
        "GPU (Adreno / GLES 3.0 Pyramid)",
        "GPU",
        "Runs a 3-level coarse-to-fine bidirectional optical flow pyramid (80×45 → 320×180, RGBA16F FP16) with single-sided occlusion fill."
    ),
    CPU_MULTICORE(
        "CPU (Multi-Core)",
        "CPU",
        "Runs parallel Diamond-Search block-matching motion estimation across Android CPU cores with GPU frame warping."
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

data class SubtitleStyleConfig(
    val delayMs: Long = 0L,
    val fontSizeSp: Float = 16f,
    val bottomMarginDp: Int = 24,
    val backdropOpacity: Float = 0.80f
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
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig()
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
    val reportedFps: Float = 24f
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
