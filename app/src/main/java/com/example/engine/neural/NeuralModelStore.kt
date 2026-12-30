package com.example.engine.neural

import android.content.Context
import android.util.Log
import java.io.File
import java.io.InputStream

/**
 * User-managed neural model slots (filesDir/models) that back [NeuralBackendManager].
 *
 * Bundled APK assets remain the preferred source; these files are the runtime-addable
 * fallback so users can import or download a model without rebuilding the app. Allowed file
 * names are the exact contract names the TFLite backends look for:
 *  - [FLOW_MODEL_FILE]: optical flow, FLOAT32 [1, H, W, 2] -> [1, gh, gw, 2]
 *  - [SR_MODEL_FILE]:   super-resolution, FLOAT32 [1, H, W, 3] -> [1, 2H, 2W, 3]
 */
object NeuralModelStore {

    private const val TAG = "NeuralModelStore"
    const val FLOW_MODEL_FILE = "flow_net.tflite"
    const val SR_MODEL_FILE = "sr_x2.tflite"
    internal const val MAX_MODEL_BYTES = 200L * 1024L * 1024L
    internal const val MIN_MODEL_BYTES = 512L

    val allowedFiles: Set<String> = setOf(FLOW_MODEL_FILE, SR_MODEL_FILE)

    fun modelsDir(context: Context): File =
        File(context.applicationContext.filesDir, "models").apply { mkdirs() }

    /** Installed model files for the allowed slot names, sorted by name. */
    fun installed(context: Context): List<File> = modelsDir(context)
        .listFiles { f -> f.isFile && f.name in allowedFiles && f.length() >= MIN_MODEL_BYTES }
        ?.sortedBy { it.name }
        ?: emptyList()

    fun fileFor(context: Context, name: String): File? {
        val f = File(modelsDir(context), name)
        return if (f.isFile && f.length() >= MIN_MODEL_BYTES) f else null
    }

    fun isInstalled(context: Context, name: String): Boolean = fileFor(context, name) != null

    /** Copies [source] into the models dir under [targetName] (atomic tmp+rename). */
    fun importFromStream(
        modelsDir: File,
        targetName: String,
        sourceSize: Long?,
        source: InputStream
    ): Result<File> = runCatching {
        require(targetName in allowedFiles) { "Unknown model slot: $targetName" }
        if (sourceSize != null && sourceSize > MAX_MODEL_BYTES) {
            throw IllegalArgumentException("Model too large (${sourceSize / (1024 * 1024)} MB > ${MAX_MODEL_BYTES / (1024 * 1024)} MB)")
        }
        modelsDir.mkdirs()
        val tmp = File(modelsDir, "tmp_${System.currentTimeMillis()}_$targetName")
        var written = 0L
        tmp.outputStream().use { out ->
            source.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    written += n
                    if (written > MAX_MODEL_BYTES) {
                        throw IllegalArgumentException("Model too large (> ${MAX_MODEL_BYTES / (1024 * 1024)} MB)")
                    }
                    out.write(buf, 0, n)
                }
            }
        }
        if (written < MIN_MODEL_BYTES) {
            tmp.delete()
            throw IllegalArgumentException("File too small to be a TFLite model (${written} B)")
        }
        val target = File(modelsDir, targetName)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            // Cross-device rename fallback.
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        Log.i(TAG, "imported $targetName (${written} B)")
        target
    }

    fun delete(context: Context, name: String): Boolean {
        require(name in allowedFiles) { "Unknown model slot: $name" }
        val deleted = File(modelsDir(context), name).delete()
        if (deleted) Log.i(TAG, "deleted $name")
        return deleted
    }
}