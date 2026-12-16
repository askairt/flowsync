package com.example.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.DiscoveryCategory
import com.example.data.DiscoveryPage
import com.example.data.DiscoveryPager
import com.example.data.DiscoveryVideo
import com.example.data.LocalFolderBookmark
import com.example.data.LocalMediaFile
import com.example.data.RecentStreamItem
import com.example.data.StreamSourceType
import com.example.data.VideoProgressEntry
import com.example.stream.LocalMediaRules
import com.example.ui.theme.LocalFlowSyncDarkTheme
import com.example.viewmodel.FlowSyncUiState
import java.util.Locale

/** Matches the stream shapes the in-app resolver actually plays. */
private val PlayableUrlRegex = Regex(
    """(?i)^(https?://)?(www\.)?(youtube\.com|youtu\.be|m\.youtube\.com|[\w.-]+\.(m3u8|mpd|mp4|mkv|webm))""",
)

private val PlayableUrlFullRegex = Regex(
    """(?i)https?://\S+""",
)

/**
 * Home is intentionally action-first: launch something in one tap, resume what you watched, then
 * browse. All interactive controls keep their historical `testTag`s for the UI smoke tests.
 */
@Composable
fun HomeScreen(
    uiState: FlowSyncUiState,
    onUrlChange: (String) -> Unit,
    onPlayUrl: (String, String?) -> Unit,
    onPickLocalVideo: () -> Unit,
    onPickLocalPlaylist: () -> Unit,
    onDeleteRecent: (String) -> Unit,
    onOpenEngineLab: () -> Unit,
    onCycleThemeMode: () -> Unit,
    onSetDiscoveryCategory: (DiscoveryCategory) -> Unit = {},
    onToggleDiscovery: () -> Unit = {},
    onRefreshDiscovery: () -> Unit = {},
    onOpenDiscoverySearch: () -> Unit = {},
    onCloseDiscoverySearch: () -> Unit = {},
    onDiscoveryQueryChange: (String) -> Unit = {},
    onRunDiscoverySearch: () -> Unit = {},
    onNextDiscoveryPage: () -> Unit = {},
    onPreviousDiscoveryPage: () -> Unit = {},
    onAddLocalFolder: () -> Unit = {},
    onRemoveLocalFolder: (String) -> Unit = {},
    onSelectLocalFolder: (String) -> Unit = {},
    onPlayLocalFile: (LocalMediaFile) -> Unit = {},
    onPlayLocalFolder: (List<LocalMediaFile>) -> Unit = {},
    onOpenUpdate: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val copiedUrl = rememberClipboardStreamUrl(context)
    val isDark = LocalFlowSyncDarkTheme.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 840.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item { HomeHeaderBar(uiState, isDark, onCycleThemeMode, onOpenUpdate) }

        item {
            QuickLauncherBar(
                urlInput = uiState.urlInput,
                onUrlChange = onUrlChange,
                onPlay = { onPlayUrl(uiState.urlInput.trim(), null) },
                onPickLocalVideo = onPickLocalVideo,
                onPickLocalPlaylist = onPickLocalPlaylist
            )
        }

        if (copiedUrl != null && copiedUrl != uiState.urlInput.trim()) {
            item {
                ClipboardPlayPill(text = copiedUrl) {
                    onUrlChange(copiedUrl)
                    onPlayUrl(copiedUrl, null)
                }
            }
        }

        item {
            RecentPlaybackSection(
                recents = uiState.recentStreams,
                progress = uiState.watchProgress,
                onPlay = { item -> onPlayUrl(item.url, item.url) },
                onRemove = { item -> onDeleteRecent(item.id) }
            )
        }

        item {
            LocalFoldersSection(
                bookmarks = uiState.localFolderBookmarks,
                selectedUri = uiState.selectedLocalFolderUri,
                files = uiState.localFolderFiles,
                isScanning = uiState.isScanningLocalFolder,
                error = uiState.localFolderError,
                onAddFolder = onAddLocalFolder,
                onRemoveFolder = onRemoveLocalFolder,
                onSelectFolder = onSelectLocalFolder,
                onPlayFile = onPlayLocalFile,
                onPlayFolder = onPlayLocalFolder
            )
        }

        item {
            DiscoverySection(
                category = uiState.discoveryCategory,
                videos = uiState.discoveryVideos,
                isLoading = uiState.isDiscoveryLoading,
                error = uiState.discoveryError,
                collapsed = uiState.isDiscoveryCollapsed,
                pageIndex = uiState.discoveryPageIndex,
                currentPage = uiState.discoveryPages.getOrNull(uiState.discoveryPageIndex),
                query = uiState.discoveryQuery,
                activeQuery = uiState.discoveryActiveQuery,
                isSearchOpen = uiState.isDiscoverySearchOpen,
                onSelectCategory = onSetDiscoveryCategory,
                onToggleCollapsed = onToggleDiscovery,
                onRefresh = onRefreshDiscovery,
                onOpenSearch = onOpenDiscoverySearch,
                onCloseSearch = onCloseDiscoverySearch,
                onQueryChange = onDiscoveryQueryChange,
                onSearch = onRunDiscoverySearch,
                onNextPage = onNextDiscoveryPage,
                onPreviousPage = onPreviousDiscoveryPage,
                onPlay = { video -> onPlayUrl(video.url, video.url) }
            )
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

/** Reads a playable link from the clipboard and refreshes when the app regains focus. */
@Composable
private fun rememberClipboardStreamUrl(context: Context): String? {
    var copied by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = manager?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.trim()
            ?: return
        val match = PlayableUrlFullRegex.find(raw)?.value?.trimEnd('.', ',', ')', '"')
        copied = match?.takeIf { PlayableUrlRegex.containsMatchIn(it) }
    }

    LaunchedEffect(Unit) { refresh() }
    DisposableEffect(context) {
        val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val listener = ClipboardManager.OnPrimaryClipChangedListener { refresh() }
        clip?.addPrimaryClipChangedListener(listener)
        onDispose { clip?.removePrimaryClipChangedListener(listener) }
    }
    return copied
}

// ---------------------------------------------------------------------------------------------
// 1. Slim header
// ---------------------------------------------------------------------------------------------

@Composable
private fun HomeHeaderBar(
    uiState: FlowSyncUiState,
    isDark: Boolean,
    onCycleThemeMode: () -> Unit,
    onOpenUpdate: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.5.sp,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.width(10.dp))
        HardwarePill()
        Spacer(Modifier.weight(1f))

        uiState.availableUpdate?.let { update ->
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .clickable(onClick = onOpenUpdate)
                    .testTag("home_update_badge")
            ) {
                // heightIn keeps the pill tall enough for the glyphs, so a version such as
                // "1.5.0-rc1" is never clipped by the rounded outline.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 26.dp)
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = update.latestVersion,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        IconButton(
            onClick = onCycleThemeMode,
            modifier = Modifier.testTag("home_theme_toggle")
        ) {
            Icon(
                imageVector = if (isDark) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                contentDescription = stringResource(R.string.cd_theme_toggle),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HardwarePill() {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Text(
            text = stringResource(R.string.label_hardware_pill),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 2. Quick launcher
// ---------------------------------------------------------------------------------------------

@Composable
private fun QuickLauncherBar(
    urlInput: String,
    onUrlChange: (String) -> Unit,
    onPlay: () -> Unit,
    onPickLocalVideo: () -> Unit,
    onPickLocalPlaylist: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = urlInput,
                onValueChange = onUrlChange,
                modifier = Modifier
                    .weight(1f)
                    .testTag("stream_url_input"),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text(
                        text = stringResource(R.string.placeholder_stream_url),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (urlInput.isNotEmpty()) {
                            IconButton(
                                onClick = { onUrlChange("") },
                                modifier = Modifier.testTag("clear_url_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_clear_url),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                val pasted = clipboardPlayableUrl(context)
                                if (!pasted.isNullOrBlank()) onUrlChange(pasted)
                            },
                            modifier = Modifier.testTag("paste_url_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentPaste,
                                contentDescription = stringResource(R.string.cd_paste_url),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (urlInput.isNotBlank()) onPlay() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                )
            )
            Spacer(Modifier.width(10.dp))
            val canPlay = urlInput.isNotBlank()
            Surface(
                shape = CircleShape,
                color = if (canPlay) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier
                    .size(50.dp)
                    .clickable(enabled = canPlay, onClick = onPlay)
                    .testTag("play_stream_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.cd_play),
                        tint = if (canPlay) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LauncherChip(
                icon = Icons.Filled.VideoFile,
                label = stringResource(R.string.btn_local_short),
                tag = "pick_local_video_button",
                onClick = onPickLocalVideo
            )
            LauncherChip(
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                label = stringResource(R.string.action_queue_files),
                tag = "pick_local_playlist_button",
                onClick = onPickLocalPlaylist
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.launcher_format_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
            )
        }
    }
}

@Composable
private fun LauncherChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 3. Smart clipboard pill
// ---------------------------------------------------------------------------------------------

@Composable
private fun ClipboardPlayPill(text: String, onPlay: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .testTag("clipboard_play_pill")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.ContentPaste,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.banner_clipboard_play),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                )
            }
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 4. Recent playback (compact vertical list)
// ---------------------------------------------------------------------------------------------

@Composable
private fun RecentPlaybackSection(
    recents: List<RecentStreamItem>,
    progress: Map<String, VideoProgressEntry>,
    onPlay: (RecentStreamItem) -> Unit,
    onRemove: (RecentStreamItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(stringResource(R.string.section_recent_streams))
        if (recents.isEmpty()) {
            EmptyRecentState()
        } else {
            recents.take(6).forEach { item ->
                RecentRow(
                    item = item,
                    entry = progress[item.url],
                    onPlay = { onPlay(item) },
                    onRemove = { onRemove(item) }
                )
            }
        }
    }
}

@Composable
private fun EmptyRecentState() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("empty_recent_streams")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 22.dp, horizontal = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.empty_recent_streams),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.empty_recent_streams_hint),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecentRow(
    item: RecentStreamItem,
    entry: VideoProgressEntry?,
    onPlay: () -> Unit,
    onRemove: () -> Unit
) {
    val fraction = entry?.progressFraction ?: 0f
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .padding(8.dp)
                    .width(112.dp)
                    .height(63.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (!item.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (fraction > 0f) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.Transparent,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(3.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SourceBadge(item.sourceType)
                    entry?.takeIf { it.durationMs > 0L }?.let { progress ->
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${formatClock(progress.positionMs)} / ${formatClock(progress.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("recent_remove_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_remove_recent),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun SourceBadge(sourceType: StreamSourceType) {
    val label = when (sourceType) {
        StreamSourceType.YOUTUBE -> "YT"
        StreamSourceType.HLS -> "HLS"
        StreamSourceType.DASH -> "DASH"
        StreamSourceType.LOCAL_FILE -> "LOCAL"
        StreamSourceType.RTSP -> "RTSP"
        else -> "MP4"
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 4b. Local folders (SAF OpenDocumentTree bookmarks)
// ---------------------------------------------------------------------------------------------

@Composable
private fun LocalFoldersSection(
    bookmarks: List<LocalFolderBookmark>,
    selectedUri: String?,
    files: List<LocalMediaFile>,
    isScanning: Boolean,
    error: String?,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onSelectFolder: (String) -> Unit,
    onPlayFile: (LocalMediaFile) -> Unit,
    onPlayFolder: (List<LocalMediaFile>) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.testTag("local_folders_section")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.label_local_folders).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onAddFolder,
                modifier = Modifier.testTag("add_local_folder_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.CreateNewFolder,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.action_add_folder),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        if (bookmarks.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.local_folders_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(bookmarks.size) { index ->
                    val bookmark = bookmarks[index]
                    val selected = bookmark.treeUri == selectedUri
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.clickable { onSelectFolder(bookmark.treeUri) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                                .testTag("local_folder_chip_$index")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = bookmark.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 160.dp)
                            )
                            IconButton(
                                onClick = { onRemoveFolder(bookmark.treeUri) },
                                modifier = Modifier
                                    .size(26.dp)
                                    .testTag("remove_local_folder_$index")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_remove_local_folder),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            when {
                error != null -> {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("local_folder_error")
                    )
                }
                isScanning && files.isEmpty() -> {
                    repeat(2) { DiscoveryPlaceholder() }
                }
                files.isNotEmpty() -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.label_local_folder_count, files.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { onPlayFolder(files) },
                            modifier = Modifier.testTag("local_folder_play_all")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_play_all_folder),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    files.take(20).forEachIndexed { index, file ->
                        LocalFileRow(
                            file = file,
                            onClick = { onPlayFile(file) },
                            modifier = Modifier.testTag("local_folder_file_$index")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalFileRow(
    file: LocalMediaFile,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sizeLabel = LocalMediaRules.formatSize(file.sizeBytes)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 44.dp, height = 32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Icon(
                imageVector = Icons.Filled.Movie,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.parsedTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = buildString {
                if (sizeLabel.isNotBlank()) append(sizeLabel)
                val ext = LocalMediaRules.extensionOf(file.displayName).uppercase()
                if (ext.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(ext)
                }
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = stringResource(R.string.cd_play),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 5. Collapsible YouTube discovery
// ---------------------------------------------------------------------------------------------

@Composable
private fun DiscoverySection(
    category: DiscoveryCategory,
    videos: List<DiscoveryVideo>,
    isLoading: Boolean,
    error: String?,
    collapsed: Boolean,
    pageIndex: Int,
    currentPage: DiscoveryPage?,
    query: String,
    activeQuery: String?,
    isSearchOpen: Boolean,
    onSelectCategory: (DiscoveryCategory) -> Unit,
    onToggleCollapsed: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onNextPage: () -> Unit,
    onPreviousPage: () -> Unit,
    onPlay: (DiscoveryVideo) -> Unit
) {
    // First appearance, a category switch or a new query pulls a fresh first page.
    LaunchedEffect(category, collapsed, activeQuery) {
        if (!collapsed && videos.isEmpty() && !isLoading && error == null) onRefresh()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.label_discovery).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (!collapsed) {
                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.testTag("discovery_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = stringResource(R.string.cd_discovery_search),
                        tint = if (isSearchOpen) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            TextButton(
                onClick = onToggleCollapsed,
                modifier = Modifier.testTag("toggle_discovery_section")
            ) {
                Text(
                    text = stringResource(
                        if (collapsed) R.string.action_show_discovery else R.string.action_hide_discovery
                    ),
                    style = MaterialTheme.typography.labelSmall
                )
                Icon(
                    imageVector = if (collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                    contentDescription = stringResource(R.string.cd_toggle_discovery),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        if (!collapsed) {
            if (isSearchOpen) {
                DiscoverySearchField(
                    query = query,
                    onQueryChange = onQueryChange,
                    onSearch = onSearch,
                    onClose = onCloseSearch
                )
            }

            if (activeQuery == null) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DiscoveryCategory.entries.toList()) { entry ->
                        FilterChip(
                            selected = entry == category,
                            onClick = { onSelectCategory(entry) },
                            label = { Text(entry.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("discovery_category_${entry.name.lowercase()}")
                        )
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Results for \u201C$activeQuery\u201D",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onCloseSearch,
                        modifier = Modifier.testTag("discovery_clear_search")
                    ) {
                        Text(stringResource(R.string.action_clear_search))
                    }
                }
            }

            when {
                isLoading && videos.isEmpty() -> {
                    repeat(3) { DiscoveryPlaceholder() }
                }
                videos.isEmpty() -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = error ?: stringResource(R.string.discovery_offline),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRefresh) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.discovery_retry))
                            }
                        }
                    }
                }
                else -> {
                    videos.take(6).forEach { video ->
                        DiscoveryRow(video = video, onPlay = { onPlay(video) })
                    }
                    DiscoveryPagerRow(
                        pageIndex = pageIndex,
                        canGoPrevious = DiscoveryPager.canGoPrevious(pageIndex),
                        canGoNext = DiscoveryPager.canGoNext(currentPage),
                        isLoading = isLoading,
                        onPrevious = onPreviousPage,
                        onNext = onNextPage
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClose: () -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        placeholder = {
            Text(
                text = stringResource(R.string.placeholder_discovery_search),
                style = MaterialTheme.typography.bodySmall
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp)
            )
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("discovery_search_close")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_dismiss_search),
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onSearch,
                    enabled = query.isNotBlank(),
                    modifier = Modifier.testTag("discovery_search_submit")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.cd_discovery_search),
                        tint = if (query.isNotBlank()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("discovery_search_input")
    )
}

/** « Page N » footer for the discovery rail. */
@Composable
private fun DiscoveryPagerRow(
    pageIndex: Int,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    isLoading: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("discovery_pager")
    ) {
        IconButton(
            onClick = onPrevious,
            enabled = canGoPrevious && !isLoading,
            modifier = Modifier.testTag("discovery_prev_page")
        ) {
            Icon(
                imageVector = Icons.Filled.ChevronLeft,
                contentDescription = stringResource(R.string.cd_discovery_prev_page),
                tint = if (canGoPrevious && !isLoading) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                }
            )
        }
        Text(
            text = DiscoveryPager.pageLabel(pageIndex),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("discovery_page_label")
        )
        if (isLoading) {
            Spacer(Modifier.width(8.dp))
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
        }
        IconButton(
            onClick = onNext,
            enabled = canGoNext && !isLoading,
            modifier = Modifier.testTag("discovery_next_page")
        ) {
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = stringResource(R.string.cd_discovery_next_page),
                tint = if (canGoNext && !isLoading) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                }
            )
        }
    }
}

@Composable
private fun DiscoveryPlaceholder() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(112.dp)
                .height(63.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier
                    .fillMaxWidth(0.8f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            )
            Box(
                Modifier
                    .fillMaxWidth(0.45f)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            )
        }
    }
}

@Composable
private fun DiscoveryRow(video: DiscoveryVideo, onPlay: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .width(112.dp)
                .height(63.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (!video.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (video.durationText.isNotBlank()) {
                Text(
                    text = video.durationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (video.author.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = video.author,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private fun formatClock(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/** Clipboard text if it looks like something FlowSync can play, otherwise null. */
private fun clipboardPlayableUrl(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val raw = manager?.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
        ?.trim()
        ?: return null
    val match = PlayableUrlFullRegex.find(raw)?.value?.trimEnd('.', ',', ')', '"')
    return match?.takeIf { PlayableUrlRegex.containsMatchIn(it) }
}
