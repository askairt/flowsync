package com.example.viewmodel

import com.example.data.StreamSourceType

/**
 * Policy for recovering a YouTube playback whose stream URLs stopped working mid-play.
 *
 * googlevideo URLs are short-lived: the first-byte probe can pass at resolve time and the real
 * stream still starts returning HTTP 403 minutes later (token expiry, per-IP rate limiting, or a
 * throttled `n`-parameter variant). Re-resolving the watch URL yields fresh URLs, so FlowSync
 * retries automatically before asking the viewer to sign in or refresh.
 *
 * Two guards keep that from looping forever:
 *  - [MAX_AUTO_RERESOLVES] caps fresh resolves per playback since the last rendered frame.
 *  - [isFailedSignature] refuses a URL signature that already failed inside this playback, so a
 *    resolver that hands back the same (stale) URLs cannot spin.
 */
object YouTubeStreamRecovery {

    /** One automatic fresh-URL resolve per failed playback; a READY state re-arms it. */
    const val MAX_AUTO_RERESOLVES = 1

    fun shouldReResolve(
        sourceType: StreamSourceType?,
        isHttpStatusError: Boolean,
        isIoUnspecifiedError: Boolean,
        attemptsSoFar: Int
    ): Boolean {
        if (sourceType != StreamSourceType.YOUTUBE) return false
        if (!isHttpStatusError && !isIoUnspecifiedError) return false
        return attemptsSoFar < MAX_AUTO_RERESOLVES
    }

    /**
     * True when this exact URL pair has already failed inside the current playback. Checked on
     * top of [shouldReResolve] so re-resolving into the same stale URLs bails out to the error
     * banner instead of looping through the resolver again and again.
     */
    fun isFailedSignature(
        url: String,
        audioUrl: String?,
        alreadyFailedSignatures: Set<String>
    ): Boolean = signatureOf(url, audioUrl) in alreadyFailedSignatures

    fun signatureOf(url: String, audioUrl: String?): String = "$url|${audioUrl.orEmpty()}"
}
