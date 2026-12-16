package com.example.data

import java.util.Locale

/** One chapter / stream segment (YouTube chapters or MP4/MKV container chapters). */
data class MediaChapter(
    val startMs: Long,
    val endMs: Long,
    val title: String
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

    fun contains(positionMs: Long): Boolean = positionMs >= startMs && positionMs < endMs
}

enum class SkipSegmentKind {
    INTRO,
    RECAP,
    OUTRO,
    CREDITS
}

data class SkipIntroSuggestion(
    val label: String,
    val targetMs: Long,
    val chapterTitle: String,
    val kind: SkipSegmentKind
)

/**
 * Pure chapter + Skip Intro heuristics shared by the ViewModel and unit tests.
 *
 * Priority implemented by the caller:
 *  1. exact chapter match from [detectChapterSkip],
 *  2. optional community timestamps (AniSkip / IntroDB),
 *  3. configurable fallback (+85s by default) via [fallbackTargetMs].
 */
object ChapterSkip {
    private val TOKEN_SPLIT = Regex("""[^a-z0-9]+""")
    private val INTRO_TOKENS = setOf("intro", "opening", "op", "op1", "op2", "open")
    private val RECAP_TOKENS = setOf("recap", "previously", "summary", "catchup")
    private val OUTRO_TOKENS = setOf("ending", "outro", "ed", "ed1", "ed2", "end")
    private val CREDITS_TOKENS = setOf("credits", "credit")
    private val PHRASES = listOf(
        "opening" to SkipSegmentKind.INTRO,
        "intro" to SkipSegmentKind.INTRO,
        "recap" to SkipSegmentKind.RECAP,
        "previously on" to SkipSegmentKind.RECAP,
        "ending" to SkipSegmentKind.OUTRO,
        "credits" to SkipSegmentKind.CREDITS,
        "outro" to SkipSegmentKind.OUTRO
    )

    /** Classifies a chapter title as an intro/recap/outro/credits marker, or null. */
    fun classifyTitle(title: String): SkipSegmentKind? {
        val lower = title.trim().lowercase(Locale.US)
        if (lower.isBlank()) return null
        val tokens = lower.split(TOKEN_SPLIT).filter { it.isNotBlank() }
        if (tokens.any { it in INTRO_TOKENS }) return SkipSegmentKind.INTRO
        if (tokens.any { it in RECAP_TOKENS }) return SkipSegmentKind.RECAP
        if (tokens.any { it in CREDITS_TOKENS }) return SkipSegmentKind.CREDITS
        if (tokens.any { it in OUTRO_TOKENS }) return SkipSegmentKind.OUTRO
        for ((phrase, kind) in PHRASES) {
            if (lower == phrase || lower.startsWith("$phrase ") || lower.startsWith("$phrase:") || lower.startsWith("$phrase -")) {
                return kind
            }
        }
        return null
    }

    fun currentChapter(chapters: List<MediaChapter>, positionMs: Long): MediaChapter? {
        if (chapters.isEmpty()) return null
        return chapters.firstOrNull { it.contains(positionMs) }
            ?: chapters.lastOrNull { positionMs >= it.endMs }
            ?: chapters.firstOrNull()
    }

    /**
     * Returns the exact-chapter Skip Intro / Skip Recap / Skip Credits suggestion when playback is
     * inside a matching chapter and jumping to its end still moves forward.
     */
    fun detectChapterSkip(
        chapters: List<MediaChapter>,
        positionMs: Long,
        leadInMs: Long = 1_500L,
        minRemainingMs: Long = 1_000L
    ): SkipIntroSuggestion? {
        if (chapters.isEmpty()) return null
        for (chapter in chapters) {
            val within = positionMs >= chapter.startMs - leadInMs && positionMs < chapter.endMs
            if (!within) continue
            val kind = classifyTitle(chapter.title) ?: continue
            val target = chapter.endMs
            if (target - positionMs < minRemainingMs) continue
            val label = when (kind) {
                SkipSegmentKind.INTRO -> "Skip Intro"
                SkipSegmentKind.RECAP -> "Skip Recap"
                SkipSegmentKind.OUTRO -> "Skip Outro"
                SkipSegmentKind.CREDITS -> "Skip Credits"
            }
            return SkipIntroSuggestion(
                label = label,
                targetMs = target,
                chapterTitle = chapter.title,
                kind = kind
            )
        }
        return null
    }

    /** True when no chapter markers exist, so the configurable fallback may be offered. */
    fun shouldOfferFallback(chapters: List<MediaChapter>, durationMs: Long): Boolean =
        chapters.isEmpty() && durationMs > 12_000L

    /**
     * Target for the configurable quick-skip button (30/60/85/90 s). Offered only near the start
     * of an un-chaptered video; returns null once playback is already past the configured mark.
     */
    fun fallbackTargetMs(
        fallbackSeconds: Int,
        positionMs: Long,
        durationMs: Long,
        chapters: List<MediaChapter> = emptyList()
    ): Long? {
        val seconds = fallbackSeconds.coerceIn(15, 180)
        if (durationMs <= 12_000L) return null
        if (!shouldOfferFallback(chapters, durationMs)) return null
        val target = (seconds * 1_000L).coerceAtMost(durationMs - 1_000L)
        if (positionMs < 1_000L || positionMs >= target) return null
        if (positionMs > durationMs / 3L) return null
        return target
    }

    fun normalizeMatches(tokens: List<String>): List<MediaChapter> =
        tokens.filter { it.isNotBlank() }.mapIndexed { index, token ->
            MediaChapter(index * 1_000L, (index + 1) * 1_000L, token)
        }
}

/** YouTube playlist URL helpers (pure so unit tests can cover every share shape). */
object YouTubePlaylistUrls {
    private val LIST_PARAM = Regex("""[?&]list=([A-Za-z0-9_-]{2,})""")
    private val YOUTUBE_HOST = Regex("""(?:youtube\.com|youtu\.be)""", RegexOption.IGNORE_CASE)

    fun extractPlaylistId(input: String): String? {
        val url = YouTubeStreamResolverBridge.extractUrl(input)
        if (!YOUTUBE_HOST.containsMatchIn(url)) return null
        val id = LIST_PARAM.find(url)?.groupValues?.getOrNull(1) ?: return null
        if (id.equals("WL", ignoreCase = true)) return null
        return id
    }

    fun isPlaylistOnlyUrl(input: String): Boolean {
        val url = YouTubeStreamResolverBridge.extractUrl(input)
        val hasList = extractPlaylistId(url) != null
        if (!hasList) return false
        return YouTubeStreamResolverBridge.videoId(url) == null
    }

    fun canonicalPlaylistUrl(id: String): String = "https://www.youtube.com/playlist?list=$id"
}

/** Tiny indirection avoids a data -> stream package cycle in pure unit tests. */
private object YouTubeStreamResolverBridge {
    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""")
    private val VIDEO_PATTERNS = listOf(
        Regex("""(?:youtu\.be/)([a-zA-Z0-9_-]{11})"""),
        Regex("""(?:youtube\.com/watch\?.*?[&?]v=|youtube\.com/watch\?v=)([a-zA-Z0-9_-]{11})"""),
        Regex("""(?:youtube\.com/(?:shorts|embed|live|v)/)([a-zA-Z0-9_-]{11})""")
    )

    fun extractUrl(input: String): String {
        val trimmed = input.trim()
        return URL_REGEX.find(trimmed)?.value?.trimEnd('.', ',', ')', ']') ?: trimmed
    }

    fun videoId(url: String): String? {
        for (pattern in VIDEO_PATTERNS) {
            val match = pattern.find(url) ?: continue
            return match.groupValues[1]
        }
        return null
    }
}

/** One YouTube storyboard sheet (previewFrames from NewPipeExtractor). */
data class VideoPreviewFrameSet(
    val urls: List<String>,
    val totalCount: Int,
    val framesPerPageX: Int,
    val framesPerPageY: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val durationPerFrameMs: Int
)

data class PreviewFrameTile(
    val url: String,
    val tileIndex: Int,
    val columns: Int,
    val rows: Int,
    val frameWidth: Int,
    val frameHeight: Int
)

object StoryboardMath {
    fun frameIndexAt(frameSet: VideoPreviewFrameSet, positionMs: Long): Int {
        val per = frameSet.durationPerFrameMs.coerceAtLeast(1)
        val raw = (positionMs.coerceAtLeast(0L) / per).toInt()
        return raw.coerceIn(0, frameSet.totalCount.coerceAtLeast(1) - 1)
    }

    fun tileForPosition(frameSet: VideoPreviewFrameSet, positionMs: Long): PreviewFrameTile? {
        if (frameSet.urls.isEmpty()) return null
        val perPage = (frameSet.framesPerPageX * frameSet.framesPerPageY).coerceAtLeast(1)
        val frameIndex = frameIndexAt(frameSet, positionMs)
        val sheetIndex = frameIndex / perPage
        val tileIndex = frameIndex % perPage
        val url = frameSet.urls.getOrNull(sheetIndex)
            ?: frameSet.urls.getOrNull(frameSet.urls.lastIndex)
            ?: return null
        return PreviewFrameTile(
            url = url,
            tileIndex = tileIndex,
            columns = frameSet.framesPerPageX.coerceAtLeast(1),
            rows = frameSet.framesPerPageY.coerceAtLeast(1),
            frameWidth = frameSet.frameWidth.coerceAtLeast(1),
            frameHeight = frameSet.frameHeight.coerceAtLeast(1)
        )
    }
}
