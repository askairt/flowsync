package com.example.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.ClipExportMath
import com.example.engine.ClipExportRangeMode
import com.example.data.ResolvedMedia
import com.example.data.StoryboardMath
import com.example.data.StreamSourceType
import com.example.ui.theme.CinemaAmberAccent
import com.example.ui.theme.CinemaCyanAccent
import com.example.ui.theme.CinemaOverlayGlass
import com.example.ui.theme.CinemaOverlayInk
import com.example.ui.theme.CinemaOverlayMuted
import com.example.ui.theme.CinemaSignalAccent
import com.example.viewmodel.ClipExportUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

@Composable
internal fun SpeedBoostPill(modifier: Modifier = Modifier) {
    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, CinemaAmberAccent.copy(alpha = 0.65f)),
        modifier = modifier.testTag("speed_boost_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.FastForward,
                contentDescription = null,
                tint = CinemaAmberAccent,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = stringResource(R.string.label_speed_boost_pill),
                style = MaterialTheme.typography.labelMedium,
                color = CinemaOverlayInk,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
internal fun SkipIntroPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, CinemaCyanAccent.copy(alpha = 0.65f)),
        modifier = modifier.testTag("skip_intro_button")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = null,
                tint = CinemaCyanAccent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = CinemaOverlayInk,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
internal fun UpNextCountdownCard(
    title: String,
    seconds: Int,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, CinemaCyanAccent.copy(alpha = 0.45f)),
        modifier = modifier.testTag("up_next_countdown_card")
    ) {
        Column(
            modifier = Modifier
                .width(280.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = CinemaCyanAccent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Up Next in ${seconds}s",
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaCyanAccent,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = CinemaOverlayInk,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onPlayNow,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CinemaOverlayInk,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("up_next_play_now_button")
                ) {
                    Text("Play Now", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("up_next_cancel_button")
                ) {
                    Text("Cancel", color = CinemaOverlayInk)
                }
            }
        }
    }
}

private object PreviewBitmapCache {
    private val map = ConcurrentHashMap<String, Bitmap>()
    fun getOrLoad(url: String): Bitmap? {
        map[url]?.let { return it }
        val loaded = runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", "FlowSync/1.8 (Android)")
            }
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (loaded != null) {
            if (map.size > 24) map.clear()
            map[url] = loaded
        }
        return loaded
    }
}

@Composable
internal fun SeekPreviewPopup(
    media: ResolvedMedia,
    positionMs: Long,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val frameSet = media.previewFrames
    val storyboardTile = remember(frameSet, positionMs) {
        frameSet?.let { StoryboardMath.tileForPosition(it, positionMs) }
    }
    var localBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var storyboardBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(storyboardTile?.url, storyboardTile?.tileIndex) {
        val tile = storyboardTile
        if (tile == null) {
            storyboardBitmap = null
            return@LaunchedEffect
        }
        val bmp = withContext(Dispatchers.IO) { PreviewBitmapCache.getOrLoad(tile.url) }
        storyboardBitmap = bmp?.asImageBitmap()
    }

    LaunchedEffect(media.videoUrl, positionMs) {
        if (media.sourceType != StreamSourceType.LOCAL_FILE) {
            localBitmap = null
            return@LaunchedEffect
        }
        val bmp = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                val uri = Uri.parse(media.videoUrl)
                if (uri.scheme == "content") {
                    retriever.setDataSource(context, uri)
                } else {
                    retriever.setDataSource(uri.path ?: media.videoUrl)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        positionMs * 1_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        320,
                        180
                    )
                } else {
                    retriever.getFrameAtTime(positionMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        localBitmap = bmp?.asImageBitmap()
    }

    Surface(
        color = Color.Black.copy(alpha = 0.86f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        modifier = modifier.testTag("seek_preview_popup")
    ) {
        Box(
            modifier = Modifier
                .width(160.dp)
                .height(90.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                storyboardTile != null && storyboardBitmap != null -> {
                    val image = storyboardBitmap!!
                    val tile = storyboardTile
                    Canvas(modifier = Modifier.size(160.dp, 90.dp)) {
                        val srcX = (tile.tileIndex % tile.columns) * tile.frameWidth
                        val srcY = (tile.tileIndex / tile.columns) * tile.frameHeight
                        drawCroppedBitmap(
                            image = image,
                            srcX = srcX,
                            srcY = srcY,
                            srcW = tile.frameWidth,
                            srcH = tile.frameHeight,
                            dstW = size.width,
                            dstH = size.height
                        )
                    }
                }
                localBitmap != null -> {
                    Image(
                        bitmap = localBitmap!!,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(160.dp, 90.dp)
                    )
                }
                else -> {
                    Text(
                        text = formatTimestamp(positionMs),
                        style = MaterialTheme.typography.labelLarge,
                        color = CinemaOverlayMuted
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawCroppedBitmap(
    image: ImageBitmap,
    srcX: Int,
    srcY: Int,
    srcW: Int,
    srcH: Int,
    dstW: Float,
    dstH: Float
) {
    val safeW = srcW.coerceAtLeast(1).coerceAtMost(image.width - srcX.coerceIn(0, image.width - 1))
    val safeH = srcH.coerceAtLeast(1).coerceAtMost(image.height - srcY.coerceIn(0, image.height - 1))
    val scale = maxOf(dstW / safeW, dstH / safeH)
    val drawW = image.width * scale
    val drawH = image.height * scale
    val offsetX = -(srcX * scale) - (safeW * scale - dstW) / 2f
    val offsetY = -(srcY * scale) - (safeH * scale - dstH) / 2f
    translate(offsetX, offsetY) {
        drawImage(
            image = image,
            dstSize = IntSize(drawW.roundToInt(), drawH.roundToInt()),
            dstOffset = IntOffset.Zero
        )
    }
}

// ---------------------------------------------------------------------------
// Dedicated export sheet: pick a range (A–B, whole video, or a typed custom
// start + duration) and an output cadence, then hand the choice to the
// ViewModel. Engine Lab mode pre-fills the sheet from the player's timeline.
data class ClipExportChoice(
    val mode: ClipExportRangeMode,
    val outputFps: Int,
    val customStartMs: Long = 0L,
    val customDurationMs: Long = 0L
)

/**
 * Setup form shown before an export starts: pick a range (A–B, whole video,
 * or a typed custom start + duration), pick 60/120 FPS, and confirm. The sheet
 * previews the resolved span through [ClipExportMath] so the duration is
 * visible before the render starts. A–B defaults to checked when both points
 * are set; otherwise the sheet opens on Whole video.
 */
@Composable
internal fun ClipExportSetupContent(
    durationMs: Long,
    positionMs: Long,
    abStartMs: Long?,
    abEndMs: Long?,
    onConfirm: (ClipExportChoice) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasAb = abStartMs != null && abEndMs != null && abEndMs > abStartMs
    var mode by remember {
        mutableStateOf(if (hasAb) ClipExportRangeMode.A_B else ClipExportRangeMode.WHOLE_VIDEO)
    }
    var outputFps by remember { mutableIntStateOf(60) }
    var startText by remember(abStartMs) { mutableStateOf(formatTimestamp(abStartMs ?: positionMs.coerceAtLeast(0L))) }
    var durationText by remember { mutableStateOf("10") }

    val customStartMs = remember(startText) { parseExportTimeMs(startText) ?: 0L }
    val customDurationMs = remember(durationText) {
        (durationText.trim().toDoubleOrNull() ?: 0.0).let { (it * 1000).toLong() }
    }
    val preview = remember(mode, durationMs, abStartMs, abEndMs, customStartMs, customDurationMs) {
        ClipExportMath.resolveRange(mode, durationMs, abStartMs, abEndMs, customStartMs, customDurationMs)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.title_export_setup),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.label_export_setup_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Range radio list
        ClipExportRangeOption(
            selected = mode == ClipExportRangeMode.A_B,
            title = stringResource(R.string.label_export_range_ab),
            subtitle = if (hasAb) {
                "${formatTimestamp(abStartMs!!)} → ${formatTimestamp(abEndMs!!)}"
            } else {
                stringResource(R.string.label_export_range_ab_missing)
            },
            tag = "export_range_ab",
            onSelect = { mode = ClipExportRangeMode.A_B }
        )
        ClipExportRangeOption(
            selected = mode == ClipExportRangeMode.WHOLE_VIDEO,
            title = stringResource(R.string.label_export_range_whole),
            subtitle = "${stringResource(R.string.label_export_range_whole_hint)} ${formatTimestamp(durationMs)}",
            tag = "export_range_whole",
            onSelect = { mode = ClipExportRangeMode.WHOLE_VIDEO }
        )
        ClipExportRangeOption(
            selected = mode == ClipExportRangeMode.CUSTOM,
            title = stringResource(R.string.label_export_range_custom),
            subtitle = stringResource(R.string.label_export_range_custom_hint),
            tag = "export_range_custom",
            onSelect = { mode = ClipExportRangeMode.CUSTOM }
        )
        if (mode == ClipExportRangeMode.CUSTOM) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = startText,
                    onValueChange = { startText = it },
                    label = { Text(stringResource(R.string.label_export_custom_start)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.weight(1f).testTag("export_custom_start_input")
                )
                OutlinedTextField(
                    value = durationText,
                    onValueChange = { durationText = it },
                    label = { Text(stringResource(R.string.label_export_custom_duration)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("export_custom_duration_input")
                )
            }
        }
        // Output cadence
        Text(
            text = stringResource(R.string.label_export_output_fps),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(60, 120).forEach { fps ->
                val selected = outputFps == fps
                Surface(
                    onClick = { outputFps = fps },
                    color = if (selected) CinemaCyanAccent else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (selected) CinemaCyanAccent else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.testTag("export_fps_$fps")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.label_export_fps, fps),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
        // Resolved preview (mirrors the ViewModel validation)
        Text(
            text = if (preview.valid) preview.message else preview.message,
            style = MaterialTheme.typography.bodySmall,
            color = if (preview.valid) MaterialTheme.colorScheme.onSurfaceVariant else CinemaSignalAccent,
            modifier = Modifier.testTag("export_setup_preview")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    onConfirm(
                        ClipExportChoice(
                            mode = mode,
                            outputFps = outputFps,
                            customStartMs = customStartMs,
                            customDurationMs = customDurationMs
                        )
                    )
                },
                enabled = preview.valid,
                modifier = Modifier.testTag("export_confirm_button")
            ) {
                Text(stringResource(R.string.action_export_start))
            }
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("export_setup_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}

@Composable
private fun ClipExportRangeOption(
    selected: Boolean,
    title: String,
    subtitle: String,
    tag: String,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 4.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Parses a typed export start: bare seconds (`90`), `mm:ss`, or `hh:mm:ss`.
 * Returns null for text that is not a time at all, so the preview can show the
 * validation error instead of silently exporting from 0.
 */
internal fun parseExportTimeMs(text: String): Long? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(':')
    if (parts.size > 3) return null
    var totalSeconds = 0L
    for ((index, part) in parts.withIndex()) {
        val value = part.trim().toLongOrNull() ?: return null
        if (value < 0L) return null
        // Minutes/seconds fields are two-digit in `h:mm:ss`; a larger value in a
        // non-leading position is still a time, just an unusual one — accept it.
        totalSeconds = totalSeconds * 60L + value
        if (index == 0 && parts.size == 1) {
            // Bare seconds: totalSeconds already holds the value.
        }
    }
    return totalSeconds * 1000L
}

@Composable
internal fun ClipExportSheetContent(
    state: ClipExportUiState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    durationMs: Long = 0L,
    positionMs: Long = 0L,
    abStartMs: Long? = null,
    abEndMs: Long? = null,
    onConfirm: (ClipExportChoice) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (state) {
            ClipExportUiState.Idle -> Unit
            ClipExportUiState.Setup -> ClipExportSetupContent(
                durationMs = durationMs,
                positionMs = positionMs,
                abStartMs = abStartMs,
                abEndMs = abEndMs,
                onConfirm = onConfirm,
                onDismiss = onDismiss
            )
            is ClipExportUiState.Running -> {
                Text(
                    text = stringResource(R.string.title_export_clip),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${state.title} · ${state.outputFps} FPS",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { state.progress.percent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${state.progress.percent}% · ${state.progress.renderedFrames}/${state.progress.totalFrames} frames",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = if (state.progress.etaSeconds > 0) {
                            "~${state.progress.etaSeconds}s left"
                        } else {
                            "Rendering…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("export_clip_cancel_button")
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
            is ClipExportUiState.Success -> {
                val result = state.result
                Text(
                    text = "Export complete",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${result.displayName} · ${result.durationMs / 1000L}s · ${result.outputFps} FPS",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val uri = Uri.parse(result.uriString)
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, result.mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(intent) }
                                .onFailure {
                                    Toast.makeText(context, "No video player found", Toast.LENGTH_SHORT).show()
                                }
                        },
                        modifier = Modifier.testTag("export_clip_open_button")
                    ) {
                        Text(stringResource(R.string.action_open))
                    }
                    OutlinedButton(
                        onClick = {
                            val uri = Uri.parse(result.uriString)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = result.mimeType
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share clip"))
                            }
                        },
                        modifier = Modifier.testTag("export_clip_share_button")
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_share))
                    }
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("export_clip_done_button")
                ) {
                    Text(stringResource(R.string.action_done))
                }
            }
            is ClipExportUiState.Error -> {
                Text(
                    text = "Export failed",
                    style = MaterialTheme.typography.titleMedium,
                    color = CinemaSignalAccent,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("export_clip_error_done_button")
                ) {
                    Text(stringResource(R.string.action_done))
                }
            }
        }
    }
}
