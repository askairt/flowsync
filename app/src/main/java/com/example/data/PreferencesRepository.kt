package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.stream.YouTubeStreamResolver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.flowSyncDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "flowsync_svp_prefs"
)

/** Discovery rail state that is not part of the SVP tuning config. */
data class DiscoveryPreferences(
    val category: DiscoveryCategory = DiscoveryCategory.DEFAULT,
    val collapsed: Boolean = false
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val TARGET_FPS = stringPreferencesKey("svp_target_fps")
        val COMPUTE_BACKEND = stringPreferencesKey("svp_compute_backend")
        val SVP_PROFILE = stringPreferencesKey("svp_profile")
        val VECTOR_GRID = stringPreferencesKey("svp_vector_grid")
        val ARTIFACT_MASKING = stringPreferencesKey("svp_artifact_masking")
        val MOTION_SMOOTHNESS = floatPreferencesKey("svp_motion_smoothness")
        val FILM_SHUTTER_BLEND = booleanPreferencesKey("svp_film_shutter_blend")
        val SCENE_THRESHOLD = floatPreferencesKey("svp_scene_threshold")
        val SPLIT_COMPARE = booleanPreferencesKey("svp_split_compare")
        val SHOW_VECTORS = booleanPreferencesKey("svp_show_vectors")
        val SHOW_HUD = booleanPreferencesKey("svp_show_hud")
        val CPU_THREADS = intPreferencesKey("svp_cpu_threads")
        val FULLSCREEN_SCALE_MODE = stringPreferencesKey("svp_fullscreen_scale_mode")
        val BACKGROUND_AUDIO = booleanPreferencesKey("playback_background_audio")
        val AUTO_PLAY_QUEUE = booleanPreferencesKey("playback_auto_play_queue")
        val PIC_CONTRAST = floatPreferencesKey("pic_contrast")
        val PIC_SATURATION = floatPreferencesKey("pic_saturation")
        val PIC_WARMTH = floatPreferencesKey("pic_warmth")
        val PIC_SHARPNESS = floatPreferencesKey("pic_sharpness")
        val SUB_DELAY_MS = longPreferencesKey("sub_delay_ms")
        val SUB_FONT_SP = floatPreferencesKey("sub_font_sp")
        val SUB_BOTTOM_DP = intPreferencesKey("sub_bottom_dp")
        val SUB_BACKDROP_OPACITY = floatPreferencesKey("sub_backdrop_opacity")
        val SUBTITLE_STYLE = stringPreferencesKey("subtitle_style_config")
        val DISCOVERY_CATEGORY = stringPreferencesKey("discovery_category")
        val DISCOVERY_COLLAPSED = booleanPreferencesKey("discovery_collapsed")
        val AUDIO_ENHANCEMENT = stringPreferencesKey("audio_enhancement_config")
        val THEME_MODE = stringPreferencesKey("app_theme_mode")
        val RECENT_STREAMS = stringPreferencesKey("recent_streams_json")
        val LOCAL_FOLDER_BOOKMARKS = stringPreferencesKey("local_folder_bookmarks")
        val VIDEO_ENHANCE = stringPreferencesKey("video_enhance_config")
        val WATCH_PROGRESS = stringPreferencesKey("watch_progress_json")
        val SKIP_INTRO_FALLBACK_SECONDS = intPreferencesKey("skip_intro_fallback_seconds")
        val CUSTOM_SKIP_START_SECONDS = intPreferencesKey("custom_skip_start_seconds")
        val CUSTOM_SKIP_END_SECONDS = intPreferencesKey("custom_skip_end_seconds")
        val SMART_ANIME_CADENCE = booleanPreferencesKey("smart_anime_cadence_enabled")
    }

    val svpConfigFlow: Flow<SvpConfig> = context.flowSyncDataStore.data.map { prefs ->
        val profile = SvpProfile.fromPersistedName(prefs[Keys.SVP_PROFILE])
        SvpConfig(
            targetFpsMode = prefs[Keys.TARGET_FPS]?.let { name ->
                TargetFpsMode.entries.find { it.name == name }
            } ?: TargetFpsMode.MATCH_DISPLAY,
            computeBackend = prefs[Keys.COMPUTE_BACKEND]?.let { name ->
                ComputeBackend.entries.find { it.name == name }
            } ?: ComputeBackend.AUTO_HYBRID,
            svpProfile = profile,
            vectorGrid = prefs[Keys.VECTOR_GRID]?.let { name ->
                MotionVectorGrid.entries.find { it.name == name }
            } ?: profile.defaultGrid,
            artifactMasking = prefs[Keys.ARTIFACT_MASKING]?.let { name ->
                ArtifactMasking.entries.find { it.name == name }
            } ?: profile.defaultMasking,
            motionSmoothness = (prefs[Keys.MOTION_SMOOTHNESS] ?: profile.defaultSmoothness).coerceIn(0f, 1f),
            filmShutterBlend = prefs[Keys.FILM_SHUTTER_BLEND] ?: profile.defaultFilmShutterBlend,
            sceneChangeThreshold = prefs[Keys.SCENE_THRESHOLD] ?: 0.28f,
            fullscreenScaleMode = prefs[Keys.FULLSCREEN_SCALE_MODE]?.let { name ->
                VideoScaleMode.entries.find { it.name == name }
            } ?: VideoScaleMode.STRETCH,
            splitScreenCompare = prefs[Keys.SPLIT_COMPARE] ?: false,
            showMotionVectors = prefs[Keys.SHOW_VECTORS] ?: false,
            showTelemetryHud = prefs[Keys.SHOW_HUD] ?: true,
            cpuThreads = (prefs[Keys.CPU_THREADS]
                ?: Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
                .coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)),
            backgroundAudioEnabled = prefs[Keys.BACKGROUND_AUDIO] ?: true,
            autoPlayQueue = prefs[Keys.AUTO_PLAY_QUEUE] ?: true,
            pictureTuning = PictureTuningConfig(
                contrast = (prefs[Keys.PIC_CONTRAST] ?: 1.0f).coerceIn(0.70f, 1.40f),
                saturation = (prefs[Keys.PIC_SATURATION] ?: 1.0f).coerceIn(0.0f, 1.60f),
                warmth = (prefs[Keys.PIC_WARMTH] ?: 0.0f).coerceIn(-1.0f, 1.0f),
                sharpness = (prefs[Keys.PIC_SHARPNESS] ?: 0.0f).coerceIn(0.0f, 1.0f)
            ),
            // The encoded value wins; the individual legacy keys stay readable so installs that
            // predate the combined record keep their tuned subtitles.
            subtitleStyle = SubtitleStyleConfig.decode(prefs[Keys.SUBTITLE_STYLE])
                ?: SubtitleStyleConfig(
                    delayMs = (prefs[Keys.SUB_DELAY_MS] ?: 0L),
                    fontSizeSp = (prefs[Keys.SUB_FONT_SP] ?: 16f),
                    bottomPaddingDp = (prefs[Keys.SUB_BOTTOM_DP] ?: 24),
                    backgroundAlpha = (prefs[Keys.SUB_BACKDROP_OPACITY] ?: 0.80f)
                ).clamped(),
            audioEnhancement = AudioEnhancementConfig.decode(prefs[Keys.AUDIO_ENHANCEMENT])
                ?: AudioEnhancementConfig(),
            videoEnhance = VideoEnhanceConfig.decode(prefs[Keys.VIDEO_ENHANCE])
                ?: VideoEnhanceConfig(),
            skipIntroFallbackSeconds = listOf(30, 60, 85, 90).let { allowed ->
                val saved = prefs[Keys.SKIP_INTRO_FALLBACK_SECONDS] ?: 85
                if (saved in allowed) saved else 85
            },
            smartAnimeCadenceEnabled = prefs[Keys.SMART_ANIME_CADENCE]
                ?: (profile == SvpProfile.ANIME),
            customSkipStartSeconds = prefs[Keys.CUSTOM_SKIP_START_SECONDS] ?: -1,
            customSkipEndSeconds = prefs[Keys.CUSTOM_SKIP_END_SECONDS] ?: -1
        )
    }

    val recentStreamsFlow: Flow<List<RecentStreamItem>> = context.flowSyncDataStore.data.map { prefs ->
        parseRecentStreams(prefs[Keys.RECENT_STREAMS].orEmpty())
    }

    val watchProgressFlow: Flow<Map<String, VideoProgressEntry>> = context.flowSyncDataStore.data.map { prefs ->
        parseWatchProgress(prefs[Keys.WATCH_PROGRESS].orEmpty())
    }

    /** SAF folders the user bookmarked for the local library. */
    val localFolderBookmarksFlow: Flow<List<LocalFolderBookmark>> = context.flowSyncDataStore.data.map { prefs ->
        LocalFolderBookmark.decodeList(prefs[Keys.LOCAL_FOLDER_BOOKMARKS])
    }

    suspend fun saveLocalFolderBookmarks(bookmarks: List<LocalFolderBookmark>) {
        context.flowSyncDataStore.edit { prefs ->
            prefs[Keys.LOCAL_FOLDER_BOOKMARKS] = LocalFolderBookmark.encodeList(bookmarks)
        }
    }

    /** Persisted YouTube-discovery rail choice and collapsed state. */
    val discoveryPreferencesFlow: Flow<DiscoveryPreferences> = context.flowSyncDataStore.data.map { prefs ->
        DiscoveryPreferences(
            category = DiscoveryCategory.fromPersistedName(prefs[Keys.DISCOVERY_CATEGORY]),
            collapsed = prefs[Keys.DISCOVERY_COLLAPSED] ?: false
        )
    }

    suspend fun saveDiscoveryCategory(category: DiscoveryCategory) {
        context.flowSyncDataStore.edit { prefs ->
            prefs[Keys.DISCOVERY_CATEGORY] = category.name
        }
    }

    suspend fun saveDiscoveryCollapsed(collapsed: Boolean) {
        context.flowSyncDataStore.edit { prefs ->
            prefs[Keys.DISCOVERY_COLLAPSED] = collapsed
        }
    }

    val themeModeFlow: Flow<AppThemeMode> = context.flowSyncDataStore.data.map { prefs ->
        prefs[Keys.THEME_MODE]?.let { name ->
            AppThemeMode.entries.find { it.name == name }
        } ?: AppThemeMode.SYSTEM
    }

    suspend fun saveThemeMode(mode: AppThemeMode) {
        context.flowSyncDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun saveSvpConfig(config: SvpConfig) {
        context.flowSyncDataStore.edit { prefs ->
            prefs[Keys.TARGET_FPS] = config.targetFpsMode.name
            prefs[Keys.COMPUTE_BACKEND] = config.computeBackend.name
            prefs[Keys.SVP_PROFILE] = config.svpProfile.name
            prefs[Keys.VECTOR_GRID] = config.vectorGrid.name
            prefs[Keys.ARTIFACT_MASKING] = config.artifactMasking.name
            prefs[Keys.MOTION_SMOOTHNESS] = config.motionSmoothness.coerceIn(0f, 1f)
            prefs[Keys.FILM_SHUTTER_BLEND] = config.filmShutterBlend
            prefs[Keys.SCENE_THRESHOLD] = config.sceneChangeThreshold
            prefs[Keys.FULLSCREEN_SCALE_MODE] = config.fullscreenScaleMode.name
            prefs[Keys.SPLIT_COMPARE] = config.splitScreenCompare
            prefs[Keys.SHOW_VECTORS] = config.showMotionVectors
            prefs[Keys.SHOW_HUD] = config.showTelemetryHud
            prefs[Keys.CPU_THREADS] = config.cpuThreads
            prefs[Keys.BACKGROUND_AUDIO] = config.backgroundAudioEnabled
            prefs[Keys.AUTO_PLAY_QUEUE] = config.autoPlayQueue
            prefs[Keys.PIC_CONTRAST] = config.pictureTuning.contrast.coerceIn(0.70f, 1.40f)
            prefs[Keys.PIC_SATURATION] = config.pictureTuning.saturation.coerceIn(0.0f, 1.60f)
            prefs[Keys.PIC_WARMTH] = config.pictureTuning.warmth.coerceIn(-1.0f, 1.0f)
            prefs[Keys.PIC_SHARPNESS] = config.pictureTuning.sharpness.coerceIn(0.0f, 1.0f)
            val subtitleStyle = config.subtitleStyle.clamped()
            prefs[Keys.SUBTITLE_STYLE] = subtitleStyle.encode()
            prefs[Keys.SUB_DELAY_MS] = subtitleStyle.delayMs
            prefs[Keys.SUB_FONT_SP] = subtitleStyle.fontSizeSp
            prefs[Keys.SUB_BOTTOM_DP] = subtitleStyle.bottomPaddingDp
            prefs[Keys.SUB_BACKDROP_OPACITY] = subtitleStyle.backgroundAlpha
            prefs[Keys.AUDIO_ENHANCEMENT] = config.audioEnhancement.sanitized().encode()
            prefs[Keys.VIDEO_ENHANCE] = config.videoEnhance.sanitized().encode()
            prefs[Keys.SKIP_INTRO_FALLBACK_SECONDS] = listOf(30, 60, 85, 90).let { allowed ->
                config.skipIntroFallbackSeconds.takeIf { it in allowed } ?: 85
            }
            prefs[Keys.SMART_ANIME_CADENCE] = config.smartAnimeCadenceEnabled
            // Custom OP window: -1 means "unset"; keep only sane 0..3600 s values.
            prefs[Keys.CUSTOM_SKIP_START_SECONDS] =
                config.customSkipStartSeconds.takeIf { it in 0..3600 } ?: -1
            prefs[Keys.CUSTOM_SKIP_END_SECONDS] =
                config.customSkipEndSeconds.takeIf { it in 0..3600 } ?: -1
        }
    }

    suspend fun addRecentStream(item: RecentStreamItem) {
        context.flowSyncDataStore.edit { prefs ->
            val current = parseRecentStreams(prefs[Keys.RECENT_STREAMS].orEmpty())
                .filterNot { it.url == item.url }
            val updated = (listOf(item) + current).take(20)
            prefs[Keys.RECENT_STREAMS] = serializeRecentStreams(updated)
        }
    }

    suspend fun removeRecentStream(id: String) {
        context.flowSyncDataStore.edit { prefs ->
            val current = parseRecentStreams(prefs[Keys.RECENT_STREAMS].orEmpty())
            val removedUrl = current.firstOrNull { it.id == id }?.url
            val updated = current.filterNot { it.id == id }
            prefs[Keys.RECENT_STREAMS] = serializeRecentStreams(updated)
            if (removedUrl != null) {
                val progress = parseWatchProgress(prefs[Keys.WATCH_PROGRESS].orEmpty()).toMutableMap()
                progress.remove(removedUrl)
                prefs[Keys.WATCH_PROGRESS] = serializeWatchProgress(progress)
            }
        }
    }

    suspend fun saveWatchProgress(entry: VideoProgressEntry) {
        val normalizedUrl = YouTubeStreamResolver.migrateLegacySampleUrl(entry.url.trim())
        if (normalizedUrl.isBlank()) return
        context.flowSyncDataStore.edit { prefs ->
            val map = parseWatchProgress(prefs[Keys.WATCH_PROGRESS].orEmpty()).toMutableMap()
            map[normalizedUrl] = entry.copy(url = normalizedUrl)
            val trimmed = map.values
                .sortedByDescending { it.updatedAtMs }
                .take(80)
                .associateBy { it.url }
            prefs[Keys.WATCH_PROGRESS] = serializeWatchProgress(trimmed)
        }
    }

    suspend fun clearWatchProgress(url: String) {
        val normalizedUrl = YouTubeStreamResolver.migrateLegacySampleUrl(url.trim())
        if (normalizedUrl.isBlank()) return
        context.flowSyncDataStore.edit { prefs ->
            val map = parseWatchProgress(prefs[Keys.WATCH_PROGRESS].orEmpty()).toMutableMap()
            if (map.remove(normalizedUrl) != null) {
                prefs[Keys.WATCH_PROGRESS] = serializeWatchProgress(map)
            }
        }
    }

    private fun parseRecentStreams(raw: String): List<RecentStreamItem> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val rawUrl = obj.optString("url")
                    val migratedUrl = YouTubeStreamResolver.migrateLegacySampleUrl(rawUrl)
                    val typeName = obj.optString("sourceType", StreamSourceType.DIRECT_URL.name)
                    val type = if (migratedUrl != rawUrl) {
                        YouTubeStreamResolver.detectStreamType(migratedUrl)
                    } else {
                        StreamSourceType.entries.find { it.name == typeName } ?: StreamSourceType.DIRECT_URL
                    }
                    add(
                        RecentStreamItem(
                            id = obj.optString("id", migratedUrl),
                            title = obj.optString("title", "Untitled Stream"),
                            url = migratedUrl,
                            sourceType = type,
                            thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                            subtitle = obj.optString("subtitle", ""),
                            lastPlayedMs = obj.optLong("lastPlayedMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeRecentStreams(items: List<RecentStreamItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            val obj = JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("url", item.url)
                put("sourceType", item.sourceType.name)
                put("thumbnailUrl", item.thumbnailUrl.orEmpty())
                put("subtitle", item.subtitle)
                put("lastPlayedMs", item.lastPlayedMs)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun parseWatchProgress(raw: String): Map<String, VideoProgressEntry> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val array = JSONArray(raw)
            buildMap {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val migratedUrl = YouTubeStreamResolver.migrateLegacySampleUrl(obj.optString("url"))
                    if (migratedUrl.isBlank()) continue
                    val pos = obj.optLong("positionMs", 0L).coerceAtLeast(0L)
                    val dur = obj.optLong("durationMs", 0L).coerceAtLeast(0L)
                    val updated = obj.optLong("updatedAtMs", 0L)
                    put(
                        migratedUrl,
                        VideoProgressEntry(
                            url = migratedUrl,
                            positionMs = pos,
                            durationMs = dur,
                            updatedAtMs = updated
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun serializeWatchProgress(map: Map<String, VideoProgressEntry>): String {
        val array = JSONArray()
        map.values.forEach { entry ->
            val obj = JSONObject().apply {
                put("url", entry.url)
                put("positionMs", entry.positionMs)
                put("durationMs", entry.durationMs)
                put("updatedAtMs", entry.updatedAtMs)
            }
            array.put(obj)
        }
        return array.toString()
    }
}
