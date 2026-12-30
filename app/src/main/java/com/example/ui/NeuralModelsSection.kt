package com.example.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engine.neural.NeuralBackendManager
import com.example.engine.neural.NeuralModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** One installable neural model slot shown in Studio Lab. */
internal data class NeuralModelSlot(
    val fileName: String,
    val title: String,
    val contract: String,
    val tag: String
)

private val neuralModelSlots = listOf(
    NeuralModelSlot(
        fileName = NeuralModelStore.FLOW_MODEL_FILE,
        title = "Neural Optical Flow",
        contract = "FLOAT32 [1,H,W,2] luma pair in -> [1,gh,gw,2] flow out. Feeds the NEURAL_NNAPI compute backend.",
        tag = "neural_flow"
    ),
    NeuralModelSlot(
        fileName = NeuralModelStore.SR_MODEL_FILE,
        title = "Neural Super-Resolution (2x)",
        contract = "FLOAT32 [1,H,W,3] RGB in -> [1,2H,2W,3] RGB out. Feeds the Neural SR upscaler mode.",
        tag = "neural_sr"
    )
)

/**
 * Studio Lab card listing the neural model slots with import-from-device, download-by-URL and
 * delete actions. Installing/deleting refreshes [NeuralBackendManager] so the backends activate
 * without restarting the app.
 */
@Composable
fun NeuralModelsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableStateOf(0) }
    var busySlot by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var urlDialogSlot by remember { mutableStateOf<NeuralModelSlot?>(null) }
    var importTarget by remember { mutableStateOf<NeuralModelSlot?>(null) }
    var statusLine by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = importTarget ?: return@rememberLauncherForActivityResult
        importTarget = null
        uri ?: return@rememberLauncherForActivityResult
        busySlot = slot.tag
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = context.contentResolver
                    val length = runCatching {
                        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                    }.getOrNull()
                    val stream = resolver.openInputStream(uri)
                        ?: error("Could not open $uri")
                    stream.use {
                        NeuralModelStore.importFromStream(
                            modelsDir = NeuralModelStore.modelsDir(context),
                            targetName = slot.fileName,
                            sourceSize = length,
                            source = it
                        ).getOrThrow()
                    }
                }
            }
            busySlot = null
            result.onSuccess {
                NeuralBackendManager.refresh(context)
                statusLine = "${slot.title}: installed (${it.length() / 1024} KB)"
            }.onFailure {
                statusLine = "${slot.title}: import failed - ${it.message}"
            }
            refreshTick++
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("neural_models_section")
    ) {
        Text(
            text = "NEURAL MODELS",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                neuralModelSlots.forEachIndexed { index, slot ->
                    NeuralModelSlotRow(
                        slot = slot,
                        backendReady = if (slot.fileName == NeuralModelStore.FLOW_MODEL_FILE) {
                            NeuralBackendManager.isNeuralFlowReady
                        } else {
                            NeuralBackendManager.isNeuralSrReady
                        },
                        installed = remember(refreshTick) {
                            NeuralModelStore.isInstalled(context, slot.fileName)
                        },
                        busy = busySlot == slot.tag,
                        onImport = {
                            importTarget = slot
                            filePicker.launch(arrayOf("*/*"))
                        },
                        onDownloadUrl = { urlDialogSlot = slot },
                        onDelete = {
                            busySlot = slot.tag
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    NeuralModelStore.delete(context, slot.fileName)
                                }
                                busySlot = null
                                NeuralBackendManager.refresh(context)
                                statusLine = if (deleted) {
                                    "${slot.title}: removed"
                                } else {
                                    "${slot.title}: no file to remove"
                                }
                                refreshTick++
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("neural_slot_${slot.fileName}")
                    )
                    if (index < neuralModelSlots.lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }
            }
        }
        if (downloadProgress != null) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { downloadProgress ?: 0f },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("neural_download_progress")
            )
        }
        statusLine?.let { msg ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("neural_models_status")
            )
        }
        Text(
            text = "Models load on top of the GPU engine - no bundled model ships with the app, " +
                "so the proven block matcher keeps running until you add one. Import a .tflite " +
                "from your device or paste a direct model URL. Shape mismatch = model ignored.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
    }

    urlDialogSlot?.let { slot ->
        var url by remember(slot) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { urlDialogSlot = null },
            title = { Text("Download ${slot.title}") },
            text = {
                Column {
                    Text(
                        text = "Direct .tflite URL (https). The file is validated before activation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Model URL") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("neural_url_input")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = url.trim()
                        urlDialogSlot = null
                        if (!target.startsWith("https://")) {
                            statusLine = "Only https:// URLs are accepted"
                            return@TextButton
                        }
                        busySlot = slot.tag
                        downloadProgress = 0f
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { downloadModelFile(context, slot.fileName, target) { p -> downloadProgress = p } }
                            }
                            downloadProgress = null
                            busySlot = null
                            result.onSuccess {
                                NeuralBackendManager.refresh(context)
                                statusLine = "${slot.title}: downloaded (${it.length() / 1024} KB)"
                            }.onFailure {
                                statusLine = "${slot.title}: download failed - ${it.message}"
                            }
                            refreshTick++
                        }
                    },
                    modifier = Modifier.testTag("neural_url_confirm")
                ) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { urlDialogSlot = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun NeuralModelSlotRow(
    slot: NeuralModelSlot,
    backendReady: Boolean,
    installed: Boolean,
    busy: Boolean,
    onImport: () -> Unit,
    onDownloadUrl: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (chipLabel, chipColor) = when {
        backendReady -> "ACTIVE" to Color(0xFF34D399)
        installed -> "INSTALLED" to Color(0xFFFBBF24)
        else -> "ABSENT" to MaterialTheme.colorScheme.outline
    }
    Row(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = slot.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = slot.fileName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = slot.contract,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            AssistChip(
                onClick = {},
                label = { Text(chipLabel, style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(labelColor = chipColor),
                modifier = Modifier.testTag("neural_chip_${slot.fileName}")
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.End) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = onImport, modifier = Modifier.testTag("neural_import_${slot.fileName}")) {
                        Text("Import")
                    }
                    TextButton(onClick = onDownloadUrl, modifier = Modifier.testTag("neural_url_${slot.fileName}")) {
                        Text("URL")
                    }
                    if (installed) {
                        TextButton(onClick = onDelete, modifier = Modifier.testTag("neural_delete_${slot.fileName}")) {
                            Text("Delete")
                        }
                    }
                }
            }
        }
    }
}

/** Streams [url] to a temp file then imports it into the models dir; emits 0f..1f progress. */
private suspend fun downloadModelFile(
    context: android.content.Context,
    targetName: String,
    url: String,
    onProgress: (Float) -> Unit
): File = withContext(Dispatchers.IO) {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        instanceFollowRedirects = true
        setRequestProperty("Accept", "application/octet-stream")
    }
    try {
        connection.connect()
        val code = connection.responseCode
        if (code !in 200..299) error("HTTP $code")
        val total = connection.contentLengthLong.takeIf { it > 0 }
        val tmp = File.createTempFile("neural_dl_", ".tflite", context.cacheDir)
        try {
            tmp.outputStream().use { out ->
                connection.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total != null) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            NeuralModelStore.importFromStream(
                modelsDir = NeuralModelStore.modelsDir(context),
                targetName = targetName,
                sourceSize = tmp.length(),
                source = tmp.inputStream()
            ).also { tmp.delete() }.getOrThrow()
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    } finally {
        connection.disconnect()
    }
}