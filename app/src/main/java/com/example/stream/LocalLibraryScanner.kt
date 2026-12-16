package com.example.stream

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.example.data.LocalMediaFile
import java.util.Locale

/**
 * Pure rules for deciding what a SAF folder listing contributes to the local library.
 *
 * Kept separate from the Android `DocumentsContract` plumbing so filtering and ordering can be
 * unit-tested on the JVM without a device.
 */
object LocalMediaRules {

    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "3gp", "m2ts")

    /** SAF directory MIME type; a folder named "Extras.mp4" is still a folder. */
    private const val MIME_DIRECTORY = "vnd.android.document/directory"

    /** Hidden files (".nomedia", macOS "._foo.mp4") never show up as playable items. */
    fun isHidden(displayName: String): Boolean =
        displayName.startsWith(".") || displayName.startsWith("._")

    /** True for supported containers, or any file whose provider MIME type starts with "video/". */
    fun isVideoFile(displayName: String, mimeType: String?): Boolean {
        if (isHidden(displayName)) return false
        val normalized = mimeType?.lowercase(Locale.US).orEmpty()
        if (normalized == MIME_DIRECTORY) return false
        if (normalized.startsWith("video/")) return true
        return extensionOf(displayName) in VIDEO_EXTENSIONS
    }

    fun extensionOf(displayName: String): String {
        val dot = displayName.lastIndexOf('.')
        if (dot <= 0 || dot == displayName.length - 1) return ""
        return displayName.substring(dot + 1).lowercase(Locale.US)
    }

    /** Builds the display record, softening the filename through the shared title parser. */
    fun toMediaFile(
        uri: String,
        displayName: String,
        sizeBytes: Long,
        lastModifiedMs: Long,
        mimeType: String
    ): LocalMediaFile {
        val parsed = ExternalIntentParser.parseMediaTitle(displayName)?.formatted
            ?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.').ifBlank { displayName }
        return LocalMediaFile(
            uri = uri,
            displayName = displayName,
            parsedTitle = parsed,
            sizeBytes = sizeBytes,
            lastModifiedMs = lastModifiedMs,
            mimeType = mimeType
        )
    }

    /**
     * Orders files the way a person expects: numeric runs compare by value ("Ep 2" before "Ep 10"),
     * case-insensitive, with the raw filename as a stable tiebreaker.
     */
    fun sortFiles(files: List<LocalMediaFile>): List<LocalMediaFile> =
        files.sortedWith { a, b ->
            val primary = naturalCompare(a.parsedTitle, b.parsedTitle)
            if (primary != 0) primary else naturalCompare(a.displayName, b.displayName)
        }

    /** Numeric-aware string comparison; runs of digits compare as integers, not characters. */
    fun naturalCompare(left: String, right: String): Int {
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val lc = left[i]
            val rc = right[j]
            if (lc.isDigit() && rc.isDigit()) {
                var li = i
                while (li < left.length && left[li].isDigit()) li++
                var rj = j
                while (rj < right.length && right[rj].isDigit()) rj++
                val lNum = left.substring(i, li).trimStart('0').ifEmpty { "0" }
                val rNum = right.substring(j, rj).trimStart('0').ifEmpty { "0" }
                val byLength = lNum.length.compareTo(rNum.length)
                if (byLength != 0) return byLength
                val byDigits = lNum.compareTo(rNum)
                if (byDigits != 0) return byDigits
                i = li
                j = rj
                continue
            }
            val byChar = lc.lowercaseChar().compareTo(rc.lowercaseChar())
            if (byChar != 0) return byChar
            i++
            j++
        }
        return (left.length - i).compareTo(right.length - j)
    }

    /** Human-readable size for the file rows. */
    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.0f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}

/**
 * Lists video files inside a SAF tree the user granted through `OpenDocumentTree`.
 *
 * Zero storage permissions: everything goes through the persisted `content://` tree URI and a
 * `DocumentsContract` child query. A revoked grant surfaces as a failed [Result] instead of a crash.
 */
class LocalLibraryScanner(private val context: Context) {

    fun scan(treeUri: String): Result<List<LocalMediaFile>> = runCatching {
        val tree = Uri.parse(treeUri)
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree)
        )
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val found = mutableListOf<LocalMediaFile>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                if (idCol < 0 || nameCol < 0) continue
                val docId = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: continue
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                // Subfolders are skipped; the library shows the folder's own files only.
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                if (!LocalMediaRules.isVideoFile(name, mime)) continue
                found += LocalMediaRules.toMediaFile(
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString(),
                    displayName = name,
                    sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L,
                    lastModifiedMs = if (modifiedCol >= 0) cursor.getLong(modifiedCol) else 0L,
                    mimeType = mime.ifBlank { "video/*" }
                )
            }
        } ?: error("Folder is no longer available")
        LocalMediaRules.sortFiles(found)
    }.recoverCatching { err ->
        if (err is SecurityException) {
            Log.w(TAG, "Folder permission revoked for $treeUri")
            throw IllegalStateException("Folder permission was revoked. Remove and re-add the folder.")
        }
        throw err
    }

    companion object {
        private const val TAG = "FlowSyncLocalLibrary"

        /** Persists read access so the folder survives a reboot and process death. */
        fun persistPermission(context: Context, treeUri: Uri): Boolean = runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        }.getOrElse { false }

        /** Best-effort chip label: the tree document's own display name. */
        fun displayNameFor(context: Context, treeUri: Uri): String = runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Local Folder"
    }
}
