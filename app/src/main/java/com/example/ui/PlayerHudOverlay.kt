package com.example.ui

import android.content.res.Configuration
import android.provider.Settings
import android.view.Surface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ChapterSkip
import com.example.data.InterpolationTelemetry
import com.example.data.LoopMode
import com.example.data.MediaTrackOption
import com.example.data.OnlineSubtitleResult
import com.example.data.QualityOption
import com.example.data.SvpConfig
import com.example.data.TargetFpsMode
import com.example.data.VideoScaleMode
import com.example.ui.theme.CarbonInk
import com.example.ui.theme.CinemaOverlayGlass
import com.example.ui.theme.CinemaOverlayInk
import com.example.ui.theme.CinemaOverlayMuted
import com.example.ui.theme.CinemaOverlayPill
import com.example.ui.theme.CinemaAmberAccent
import com.example.ui.theme.CinemaCyanAccent
import com.example.ui.theme.CinemaSignalAccent
import com.example.ui.theme.CinemaStageBlack
import com.example.viewmodel.FlowSyncUiState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun LiveTelemetryBadge(
    telemetry: InterpolationTelemetry,
    config: SvpConfig,
    modifier: Modifier = Modifier
) {
    val isOff = config.targetFpsMode == TargetFpsMode.OFF

    val fpsText = if (isOff) {
        "NATIVE ${String.format(Locale.US, "%.0f", telemetry.sourceFps)} FPS"
    } else {
        "${String.format(Locale.US, "%.0f", telemetry.sourceFps)}→${String.format(Locale.US, "%.0f", telemetry.outputFps)} FPS"
    }

    // One calm line: engine · cadence · cost. A single Text keeps the pill narrow enough to sit in
    // the corner without competing with the picture.
    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = modifier.testTag("live_telemetry_hud")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            telemetry.sceneCutActive -> CinemaAmberAccent
                            isOff -> CinemaOverlayMuted
                            else -> CinemaCyanAccent
                        }
                    )
            )
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = CinemaOverlayMuted)) {
                        append(telemetry.activeBackendLabel)
                    }
                    append("  ")
                    withStyle(SpanStyle(color = CinemaOverlayInk)) { append(fpsText) }
                    append("  ")
                    withStyle(SpanStyle(color = CinemaOverlayMuted)) {
                        append(String.format(Locale.US, "%.1fms", telemetry.flowComputeMs))
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// Internal (not private) so FlowSyncUiSmokeTest can drive the HUD in isolation: the overlay owns no
// player state beyond uiState, so it composes fine without ExoPlayer or a GLSurfaceView.
@Composable
internal fun PlayerControlsOverlay(
    uiState: FlowSyncUiState,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onEnterPip: () -> Unit,
    onSelectQuality: (QualityOption) -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onSetFullscreenScaleMode: (VideoScaleMode) -> Unit,
    onSelectAudioTrack: (MediaTrackOption) -> Unit,
    onSelectSubtitleTrack: (MediaTrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onPickSubtitleFile: () -> Unit,
    onOpenOnlineSubtitles: () -> Unit,
    onOpenSubtitleSyncStyle: () -> Unit,
    onLoadOnlineSubtitle: (OnlineSubtitleResult) -> Unit,
    onOpenSvpSheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleControlsLock: () -> Unit,
    onSetLoopMode: (LoopMode) -> Unit,
    onMarkAbLoopStart: () -> Unit,
    onMarkAbLoopEnd: () -> Unit,
    onClearAbLoop: () -> Unit,
    onExportAbClip: (Int) -> Unit = {}
) {
    val media = uiState.currentMedia ?: return
    var showQualityMenu by remember { mutableStateOf(false) }
    var showAudioMenu by remember { mutableStateOf(false) }
    var showSubtitleMenu by remember { mutableStateOf(false) }
    var showScaleMenu by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showLoopMenu by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableFloatStateOf(0f) }
    // Secondary transport actions stay folded away so the HUD reads as back · title · picture.
    var showActionStrip by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val wideLayout = LocalConfiguration.current.screenWidthDp >= 600

    val durationMs = uiState.durationMs.coerceAtLeast(1L)
    val displayPosMs = if (isScrubbing) scrubPositionMs.toLong() else uiState.positionMs
    val subtitlesActive = !uiState.areSubtitlesDisabled && uiState.subtitleTracks.any { it.isSelected }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.62f),
                        Color.Black.copy(alpha = 0.10f),
                        Color.Black.copy(alpha = 0.10f),
                        Color.Black.copy(alpha = 0.78f)
                    )
                )
            )
            .then(if (uiState.isFullscreen) Modifier.displayCutoutPadding() else Modifier)
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("player_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = CinemaOverlayInk
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = CinemaOverlayInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        // "HLS · HLS" reads like a bug; only add the badge when it says something new.
                        if (media.author.isNotBlank() &&
                            !media.author.equals(media.sourceType.badge, ignoreCase = true)
                        ) {
                            append(media.author)
                            append(" · ")
                        }
                        append(media.sourceType.badge)
                        uiState.videoColorMetadata.badgeLabel?.let { badge ->
                            append(" · ")
                            append(badge)
                        }
                        if (uiState.isVerticalVideo) {
                            append(" · Vertical")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = CinemaOverlayMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Up-Next Queue button (when a queue is active)
            if (uiState.upNextQueue.isNotEmpty()) {
                IconButton(
                    onClick = onOpenQueue,
                    modifier = Modifier.size(38.dp).testTag("player_queue_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = stringResource(R.string.cd_open_queue),
                        tint = CinemaCyanAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Picture-in-Picture / Miniplayer button (direct access in top-right)
            IconButton(
                onClick = onEnterPip,
                modifier = Modifier.size(38.dp).testTag("player_pip_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.PictureInPictureAlt,
                    contentDescription = stringResource(R.string.cd_enter_pip),
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Center Transport Controls
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(if (uiState.upNextQueue.size > 1) 14.dp else 26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (uiState.upNextQueue.size > 1) {
                IconButton(
                    onClick = onPlayPrevious,
                    enabled = uiState.hasPreviousInQueue,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CinemaOverlayGlass)
                        .testTag("queue_previous_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = stringResource(R.string.queue_previous),
                        tint = if (uiState.hasPreviousInQueue) CinemaOverlayInk else CinemaOverlayMuted.copy(alpha = 0.45f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            IconButton(
                onClick = { onSeekBy(-10_000L) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CinemaOverlayGlass)
                    .testTag("seek_back_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Replay10,
                    contentDescription = stringResource(R.string.cd_seek_back),
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(26.dp)
                )
            }

            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(CinemaOverlayInk)
                    .testTag("play_pause_button")
            ) {
                Icon(
                    imageVector = if (uiState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.cd_play_pause),
                    tint = CarbonInk,
                    modifier = Modifier.size(32.dp)
                )
            }

            IconButton(
                onClick = { onSeekBy(10_000L) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CinemaOverlayGlass)
                    .testTag("seek_forward_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Forward10,
                    contentDescription = stringResource(R.string.cd_seek_forward),
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(26.dp)
                )
            }

            if (uiState.upNextQueue.size > 1) {
                IconButton(
                    onClick = onPlayNext,
                    enabled = uiState.hasNextInQueue,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CinemaOverlayGlass)
                        .testTag("queue_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.queue_next),
                        tint = if (uiState.hasNextInQueue) CinemaOverlayInk else CinemaOverlayMuted.copy(alpha = 0.45f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // Bottom Timeline Scrub Bar + Aspect Scale + Speed + Fullscreen
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            if (isScrubbing) {
                val scrubChapter = ChapterSkip.currentChapter(uiState.chapters, scrubPositionMs.toLong())
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SeekPreviewPopup(media = media, positionMs = scrubPositionMs.toLong())
                    if (!scrubChapter?.title.isNullOrBlank()) {
                        Surface(
                            color = CinemaOverlayGlass,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("scrub_chapter_title")
                        ) {
                            Text(
                                text = scrubChapter!!.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
            ) {
                Slider(
                    value = displayPosMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                    onValueChange = {
                        isScrubbing = true
                        scrubPositionMs = it
                    },
                    onValueChangeFinished = {
                        onSeekTo(scrubPositionMs.toLong())
                        isScrubbing = false
                    },
                    valueRange = 0f..durationMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = CinemaOverlayInk,
                        activeTrackColor = CinemaCyanAccent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("playback_seek_slider")
                )
                if (uiState.chapters.isNotEmpty()) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val trackY = size.height - 3.dp.toPx()
                        uiState.chapters.forEach { chapter ->
                            val frac = (chapter.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            val x = frac * size.width
                            drawLine(
                                color = CinemaCyanAccent.copy(alpha = 0.85f),
                                start = Offset(x, trackY - 4.dp.toPx()),
                                end = Offset(x, trackY),
                                strokeWidth = 1.8.dp.toPx()
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatTimestamp(displayPosMs)} / ${formatTimestamp(uiState.durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaOverlayInk,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Direct Subtitles button
                    Box {
                        IconButton(
                            onClick = { showSubtitleMenu = true },
                            modifier = Modifier.size(36.dp).testTag("subtitles_button")
                        ) {
                            Icon(
                                imageVector = if (subtitlesActive) Icons.Filled.Subtitles else Icons.Outlined.Subtitles,
                                contentDescription = stringResource(R.string.cd_subtitles),
                                tint = if (subtitlesActive) CinemaCyanAccent else CinemaOverlayInk,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showSubtitleMenu,
                            onDismissRequest = { showSubtitleMenu = false }
                        ) {
                            val isOff = uiState.areSubtitlesDisabled || uiState.subtitleTracks.none { it.isSelected }
                            DropdownMenuItem(
                                text = { Text("Subtitles Off") },
                                trailingIcon = if (isOff) {
                                    {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                } else null,
                                onClick = {
                                    showSubtitleMenu = false
                                    onDisableSubtitles()
                                }
                            )
                            uiState.subtitleTracks.forEach { track ->
                                val selected = !uiState.areSubtitlesDisabled && track.isSelected
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = track.label,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                            if (!track.detail.isNullOrBlank()) {
                                                Text(
                                                    text = track.detail,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showSubtitleMenu = false
                                        onSelectSubtitleTrack(track)
                                    }
                                )
                            }
                            if (media.availableSubtitles.isNotEmpty()) {
                                HorizontalDivider()
                                media.availableSubtitles.take(8).forEach { ytSub ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(text = ytSub.label)
                                                Text(
                                                    text = ytSub.provider,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.tertiary
                                                )
                                            }
                                        },
                                        onClick = {
                                            showSubtitleMenu = false
                                            onLoadOnlineSubtitle(ytSub)
                                        }
                                    )
                                }
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.btn_search_online_subtitles)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.CloudDownload,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = {
                                    showSubtitleMenu = false
                                    onOpenOnlineSubtitles()
                                },
                                modifier = Modifier.testTag("menu_search_online_subtitles")
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.btn_load_subtitle_file)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.FolderOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = {
                                    showSubtitleMenu = false
                                    onPickSubtitleFile()
                                },
                                modifier = Modifier.testTag("menu_load_subtitle_file")
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    val d = uiState.svpConfig.subtitleStyle.delayMs
                                    val suffix = if (d != 0L) " (${if (d > 0) "+" else ""}${d}ms)" else ""
                                    Text("${stringResource(R.string.menu_subtitle_sync_style)}$suffix")
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Timer,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = {
                                    showSubtitleMenu = false
                                    onOpenSubtitleSyncStyle()
                                },
                                modifier = Modifier.testTag("menu_subtitle_sync_style")
                            )
                        }
                    }

                    // Direct Audio Track button
                    Box {
                        val hasMultiAudio = uiState.audioTracks.size > 1
                        IconButton(
                            onClick = { showAudioMenu = true },
                            modifier = Modifier.size(36.dp).testTag("audio_track_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Audiotrack,
                                contentDescription = stringResource(R.string.cd_audio_tracks),
                                tint = if (hasMultiAudio) CinemaCyanAccent else CinemaOverlayInk,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showAudioMenu,
                            onDismissRequest = { showAudioMenu = false }
                        ) {
                            if (uiState.audioTracks.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Default Audio (Original)",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    enabled = false,
                                    onClick = {}
                                )
                            } else {
                                uiState.audioTracks.forEach { track ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = track.label,
                                                        fontWeight = if (track.isSelected) FontWeight.Bold else FontWeight.Normal
                                                    )
                                                    if (track.isOriginal) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.primaryContainer,
                                                            shape = RoundedCornerShape(4.dp)
                                                        ) {
                                                            Text(
                                                                text = "ORIGINAL",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                if (!track.detail.isNullOrBlank()) {
                                                    Text(
                                                        text = track.detail,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        },
                                        trailingIcon = if (track.isSelected) {
                                            {
                                                Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        } else null,
                                        onClick = {
                                            showAudioMenu = false
                                            onSelectAudioTrack(track)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Direct Quality Picker (when multiple qualities exist)
                    if (media.availableQualities.size > 1) {
                        Box {
                            Surface(
                                onClick = { showQualityMenu = true },
                                color = CinemaOverlayPill,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                modifier = Modifier.testTag("quality_selector_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.HighQuality,
                                        contentDescription = null,
                                        tint = CinemaOverlayInk,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = media.qualityLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CinemaOverlayInk
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showQualityMenu,
                                onDismissRequest = { showQualityMenu = false }
                            ) {
                                media.availableQualities.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text("${option.label}${if (option.fps > 0) " (${option.fps}fps)" else ""}")
                                        },
                                        onClick = {
                                            showQualityMenu = false
                                            onSelectQuality(option)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Loop mode: shown directly when bar has room (landscape / wide)
                    if (wideLayout) {
                    Box {
                        val loopActive = uiState.loopMode != LoopMode.OFF
                        Surface(
                            onClick = { showLoopMenu = true },
                            color = CinemaOverlayPill,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(
                                1.dp,
                                if (loopActive) {
                                    CinemaCyanAccent.copy(alpha = 0.7f)
                                } else {
                                    Color.White.copy(alpha = 0.10f)
                                }
                            ),
                            modifier = Modifier.testTag("toggle_loop_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (uiState.loopMode == LoopMode.LOOP_ONE) {
                                        Icons.Filled.RepeatOne
                                    } else {
                                        Icons.Filled.Repeat
                                    },
                                    contentDescription = stringResource(R.string.cd_toggle_loop_mode),
                                    tint = if (loopActive) CinemaCyanAccent else CinemaOverlayInk,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = uiState.loopMode.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaOverlayInk
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showLoopMenu,
                            onDismissRequest = { showLoopMenu = false }
                        ) {
                            LoopMode.entries.forEach { mode ->
                                val selected = uiState.loopMode == mode
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = mode.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showLoopMenu = false
                                        onSetLoopMode(mode)
                                    },
                                    modifier = Modifier.testTag("loop_menu_${mode.name.lowercase()}")
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(
                                            R.string.menu_loop_set_a,
                                            formatTimestamp(uiState.positionMs)
                                        )
                                    )
                                },
                                onClick = {
                                    showLoopMenu = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMarkAbLoopStart()
                                },
                                modifier = Modifier.testTag("loop_set_a_button")
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(
                                            R.string.menu_loop_set_b,
                                            formatTimestamp(uiState.positionMs)
                                        )
                                    )
                                },
                                onClick = {
                                    showLoopMenu = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMarkAbLoopEnd()
                                },
                                modifier = Modifier.testTag("loop_set_b_button")
                            )
                            if (uiState.abLoopStartMs != null && uiState.abLoopEndMs != null &&
                                uiState.abLoopEndMs > uiState.abLoopStartMs
                            ) {
                                val spanMs = (uiState.abLoopEndMs - uiState.abLoopStartMs).coerceAtLeast(0L)
                                val cappedMs = spanMs.coerceAtMost(30_000L)
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(stringResource(R.string.menu_loop_export_clip_60))
                                            Text(
                                                text = "${cappedMs / 1000f}s${if (spanMs > 30_000L) " · capped at 30s" else ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        showLoopMenu = false
                                        onExportAbClip(60)
                                    },
                                    modifier = Modifier.testTag("loop_export_clip_60")
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_loop_export_clip_120)) },
                                    onClick = {
                                        showLoopMenu = false
                                        onExportAbClip(120)
                                    },
                                    modifier = Modifier.testTag("loop_export_clip_120")
                                )
                            }
                            if (uiState.abLoopStartMs != null || uiState.abLoopEndMs != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_loop_clear_ab)) },
                                    onClick = {
                                        showLoopMenu = false
                                        onClearAbLoop()
                                    },
                                    modifier = Modifier.testTag("loop_clear_ab_button")
                                )
                            }
                        }
                    }
                    }

                    // Aspect + speed are secondary readouts: only shown when the bar has room.
                    if (wideLayout) {
                    // Fullscreen Display Aspect Mode
                    Box {
                        Surface(
                            onClick = { showScaleMenu = true },
                            color = CinemaOverlayPill,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.testTag("scale_mode_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AspectRatio,
                                    contentDescription = stringResource(R.string.cd_scale_mode),
                                    tint = CinemaOverlayInk,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = uiState.svpConfig.fullscreenScaleMode.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaOverlayInk
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showScaleMenu,
                            onDismissRequest = { showScaleMenu = false }
                        ) {
                            VideoScaleMode.entries.forEach { mode ->
                                val selected = uiState.svpConfig.fullscreenScaleMode == mode
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (mode == VideoScaleMode.STRETCH) "${mode.label} (Default)" else mode.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showScaleMenu = false
                                        onSetFullscreenScaleMode(mode)
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        Surface(
                            onClick = { showSpeedMenu = true },
                            color = CinemaOverlayPill,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.testTag("playback_speed_button")
                        ) {
                            Text(
                                text = "${uiState.playbackSpeed}×",
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showSpeedMenu,
                            onDismissRequest = { showSpeedMenu = false }
                        ) {
                            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                DropdownMenuItem(
                                    text = { Text("${spd}×") },
                                    onClick = {
                                        showSpeedMenu = false
                                        onSetPlaybackSpeed(spd)
                                    }
                                )
                            }
                        }
                    }

                    }

                    if (uiState.isFullscreen) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onToggleControlsLock()
                            },
                            modifier = Modifier.testTag("toggle_lock_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.cd_lock_controls),
                                tint = if (uiState.isControlsLocked) CinemaAmberAccent else CinemaOverlayInk
                            )
                        }
                    }

                    // Settings / sidebar entry point (same panel the top bar used to duplicate)
                    IconButton(
                        onClick = onOpenSvpSheet,
                        modifier = Modifier.testTag("player_svp_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = stringResource(R.string.cd_open_svp_settings),
                            tint = if (!uiState.svpConfig.pictureTuning.isNeutral) CinemaCyanAccent else CinemaOverlayInk
                        )
                    }

                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier.testTag("toggle_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                            contentDescription = stringResource(R.string.cd_toggle_fullscreen),
                            tint = CinemaOverlayInk
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AbLoopBadge(
    startMs: Long?,
    endMs: Long?,
    modifier: Modifier = Modifier
) {
    val pending = startMs == null || endMs == null
    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, CinemaCyanAccent.copy(alpha = 0.55f)),
        modifier = modifier.testTag("ab_loop_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Repeat,
                contentDescription = null,
                tint = CinemaCyanAccent,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = buildString {
                    append("A ")
                    append(startMs?.let { formatTimestamp(it) } ?: "--:--")
                    append("  ")
                    append("B ")
                    append(endMs?.let { formatTimestamp(it) } ?: "--:--")
                    if (pending) append(" · pick both")
                },
                style = MaterialTheme.typography.labelSmall,
                color = CinemaOverlayInk,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
internal fun DoubleTapSeekPill(
    deltaMs: Long,
    modifier: Modifier = Modifier
) {
    val isForward = deltaMs >= 0L
    val absSeconds = (abs(deltaMs) / 1000L).coerceAtLeast(5L)
    val label = if (isForward) "+${absSeconds}s" else "-${absSeconds}s"

    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = modifier.testTag("double_tap_seek_feedback")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isForward) {
                Icon(
                    imageVector = Icons.Filled.FastRewind,
                    contentDescription = null,
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = CinemaOverlayInk
            )
            if (isForward) {
                Icon(
                    imageVector = Icons.Filled.FastForward,
                    contentDescription = null,
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun GestureLevelHud(
    type: GestureHudType,
    progress: Float,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    val percent = (clamped * 100f).roundToInt().coerceIn(0, 100)
    val icon = when (type) {
        GestureHudType.VOLUME -> if (percent == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp
        GestureHudType.BRIGHTNESS -> if (percent < 35) Icons.Filled.BrightnessLow else Icons.Filled.BrightnessHigh
    }
    val labelRes = when (type) {
        GestureHudType.VOLUME -> R.string.label_gesture_volume
        GestureHudType.BRIGHTNESS -> R.string.label_gesture_brightness
    }

    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = modifier.testTag("gesture_volume_brightness_hud")
    ) {
        Column(
            modifier = Modifier
                .width(172.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "${stringResource(labelRes)} $percent%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaOverlayInk
                )
            }
            LinearProgressIndicator(
                progress = { clamped },
                color = CinemaCyanAccent,
                trackColor = Color.White.copy(alpha = 0.22f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
internal fun EmptyVideoStageOverlay(
    errorMessage: String?,
    isYouTubeError: Boolean,
    onGoHome: () -> Unit,
    onOpenYouTubeVerify: () -> Unit,
    onRefreshStream: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaStageBlack),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (!errorMessage.isNullOrBlank()) "Playback Interrupted" else "No Active Video",
                style = MaterialTheme.typography.titleMedium,
                color = if (!errorMessage.isNullOrBlank()) CinemaSignalAccent else CinemaOverlayInk
            )
            Text(
                text = errorMessage ?: "Pick a showcase film, paste a URL, or open a local video file to begin.",
                style = MaterialTheme.typography.bodySmall,
                color = CinemaOverlayMuted,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isYouTubeError) {
                    Button(
                        onClick = onOpenYouTubeVerify,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CinemaOverlayInk,
                            contentColor = CarbonInk
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("empty_stage_verify_youtube_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_verify_youtube), fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onGoHome,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CinemaOverlayInk,
                            contentColor = CarbonInk
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("empty_stage_home_button")
                    ) {
                        Text("Browse Streams", fontWeight = FontWeight.SemiBold)
                    }
                }
                // One-tap retry for a failed resolve: YouTube's bot-check / 403 is often transient
                // (fresh visitor data or a different InnerTube client succeeds on the next try).
                if (!errorMessage.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRefreshStream,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CinemaOverlayInk),
                        modifier = Modifier.testTag("empty_stage_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_refresh_stream), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

internal fun formatTimestamp(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
