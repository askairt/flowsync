package com.example.viewmodel

import com.example.data.ChapterSkip
import com.example.data.MediaChapter
import com.example.data.SkipIntroSuggestion
import com.example.data.SkipSegmentKind

/**
 * Pure Skip Intro / skip-hint decision extracted from [FlowSyncViewModel] so the priority chain
 * is unit-testable without a ViewModel, player or network:
 *
 *  1. exact chapter match (YouTube chapters / MP4-MKV container chapters),
 *  2. community OP window (AniSkip / Jikan lookup, TTL-cached by CommunitySkipService),
 *  3. user-defined custom OP window (Engine Lab "Custom skip window", seconds),
 *
 * each offered only while playback is inside the window with enough remaining time to be useful.
 */
object SkipHintEngine {

    data class Hint(
        val chapterTitle: String?,
        val suggestion: SkipIntroSuggestion?
    )

    const val UNSET_SECONDS = -1

    fun evaluate(
        chapters: List<MediaChapter>,
        positionMs: Long,
        communityStartMs: Long? = null,
        communityEndMs: Long? = null,
        customSkipStartSec: Int = UNSET_SECONDS,
        customSkipEndSec: Int = UNSET_SECONDS,
        leadInMs: Long = 1_500L,
        minRemainingMs: Long = 1_000L
    ): Hint {
        val chapterTitle = ChapterSkip.currentChapter(chapters, positionMs)?.title
        val chapterSkip = ChapterSkip.detectChapterSkip(chapters, positionMs)
        if (chapterSkip != null) {
            return Hint(chapterTitle = chapterTitle, suggestion = chapterSkip)
        }

        if (communityStartMs != null && communityEndMs != null) {
            val community = communitySuggestion(
                communityStartMs,
                communityEndMs,
                positionMs,
                leadInMs,
                minRemainingMs
            )
            if (community != null) return Hint(chapterTitle, community)
        }

        if (customSkipStartSec != UNSET_SECONDS && customSkipEndSec != UNSET_SECONDS) {
            val custom = customWindowSuggestion(
                customSkipStartSec,
                customSkipEndSec,
                positionMs,
                leadInMs,
                minRemainingMs
            )
            if (custom != null) return Hint(chapterTitle, custom)
        }

        return Hint(chapterTitle = chapterTitle, suggestion = null)
    }

    private fun communitySuggestion(
        startMs: Long,
        endMs: Long,
        positionMs: Long,
        leadInMs: Long,
        minRemainingMs: Long
    ): SkipIntroSuggestion? {
        if (endMs <= startMs) return null
        if (positionMs < startMs - leadInMs || positionMs >= endMs) return null
        if (endMs - positionMs < minRemainingMs) return null
        return SkipIntroSuggestion(
            label = "Skip Intro",
            targetMs = endMs,
            chapterTitle = "Community OP",
            kind = SkipSegmentKind.INTRO
        )
    }

    private fun customWindowSuggestion(
        startSec: Int,
        endSec: Int,
        positionMs: Long,
        leadInMs: Long,
        minRemainingMs: Long
    ): SkipIntroSuggestion? {
        if (startSec < 0 || endSec <= startSec) return null
        val startMs = startSec * 1_000L
        val endMs = endSec * 1_000L
        if (positionMs < startMs - leadInMs || positionMs >= endMs) return null
        if (endMs - positionMs < minRemainingMs) return null
        return SkipIntroSuggestion(
            label = "Skip Intro",
            targetMs = endMs,
            chapterTitle = "Custom OP window",
            kind = SkipSegmentKind.INTRO
        )
    }
}