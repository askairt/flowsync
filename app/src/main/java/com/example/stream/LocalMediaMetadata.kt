package com.example.stream

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaMetadata
import android.net.Uri
import android.os.Build
import com.example.data.MediaChapter

/** Reads container chapter markers (MP4/MKV) from a local SAF/content URI. */
object LocalMediaMetadata {

    fun extractChapters(context: Context, uri: Uri): List<MediaChapter> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
        return runCatching {
            val extractor = MediaExtractor()
            try {
                if (uri.scheme == "content") {
                    extractor.setDataSource(context, uri, null)
                } else {
                    extractor.setDataSource(uri.path ?: uri.toString())
                }
                // MediaExtractor chapter getters are API 26+/28+; invoke reflectively so the app
                // compiles cleanly against every SDK level and simply falls back on older APIs.
                val cls = MediaExtractor::class.java
                val count = (cls.getMethod("getChapterCount").invoke(extractor) as? Int) ?: 0
                if (count <= 0) return@runCatching emptyList()
                val startMethod = cls.getMethod("getChapterStartTimeUs", Int::class.javaPrimitiveType)
                val endMethod = cls.getMethod("getChapterEndTimeUs", Int::class.javaPrimitiveType)
                val metaMethod = runCatching {
                    cls.getMethod("getChapterMetadata", Int::class.javaPrimitiveType)
                }.getOrNull()
                buildList {
                    for (index in 0 until count) {
                        val startUs = (startMethod.invoke(extractor, index) as? Long) ?: 0L
                        val endUs = (endMethod.invoke(extractor, index) as? Long) ?: startUs
                        val title = runCatching {
                            val meta = metaMethod?.invoke(extractor, index) as? MediaMetadata
                            meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Chapter ${index + 1}"
                        if (endUs > startUs) {
                            add(
                                MediaChapter(
                                    startMs = startUs / 1_000L,
                                    endMs = endUs / 1_000L,
                                    title = title
                                )
                            )
                        }
                    }
                }.sortedBy { it.startMs }
            } finally {
                runCatching { extractor.release() }
            }
        }.getOrDefault(emptyList())
    }
}
