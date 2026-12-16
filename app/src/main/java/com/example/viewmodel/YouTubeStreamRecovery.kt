package com.example.viewmodel

import com.example.data.StreamSourceType

/**
 * Policy for recovering a YouTube playback whose stream URLs stopped working mid-play.
 *
 * googlevideo URLs are short-lived: the first-byte probe can pass at resolve time and the real
 * stream still starts returning HTTP 403 minutes later (token expiry, per-IP rate limiting, or a
 * throttled `n`-parameter variant). Re-resolving the watch URL yields fresh URLs, so FlowSync
 * retries once automatically before asking the viewer to sign in or refresh.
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
}
