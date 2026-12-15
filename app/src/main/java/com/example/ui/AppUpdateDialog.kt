package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppUpdateDownloadState
import com.example.data.AppUpdateInfo
import java.io.File
import java.util.Locale

/**
 * In-app update dialog: displays version, release notes, live APK download progress,
 * and 1-tap FileProvider install (with browser fallback).
 */
@Composable
internal fun AppUpdateDialog(
    update: AppUpdateInfo,
    downloadState: AppUpdateDownloadState = AppUpdateDownloadState.Idle,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onInstallApk: (File) -> Unit = {},
    onOpenBrowser: () -> Unit = {}
) {
    val isDownloading = downloadState is AppUpdateDownloadState.Downloading

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        modifier = Modifier.testTag("app_update_dialog"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.title_app_update),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = update.headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.label_current_version, update.currentVersion),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .testTag("app_update_notes")
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = update.releaseNotes.ifBlank {
                                stringResource(R.string.msg_update_notes_empty)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                when (downloadState) {
                    is AppUpdateDownloadState.Idle -> Unit
                    is AppUpdateDownloadState.Downloading -> {
                        val fraction = downloadState.fraction
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_download_progress")
                        ) {
                            if (fraction != null) {
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            val progressLabel = if (downloadState.totalBytes > 0L) {
                                val pct = ((fraction ?: 0f) * 100f).toInt()
                                "Downloading… ${formatMb(downloadState.downloadedBytes)} / ${formatMb(downloadState.totalBytes)} MB ($pct%)"
                            } else {
                                "Downloading… ${formatMb(downloadState.downloadedBytes)} MB"
                            }
                            Text(
                                text = progressLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    is AppUpdateDownloadState.ReadyToInstall -> {
                        Text(
                            text = "APK ready. Tap Install Now if the installer didn't open automatically.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("update_ready_label")
                        )
                    }
                    is AppUpdateDownloadState.Error -> {
                        Text(
                            text = downloadState.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("update_error_label")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (downloadState) {
                    is AppUpdateDownloadState.Idle -> {
                        TextButton(
                            onClick = onDownload,
                            modifier = Modifier.testTag("update_download_button")
                        ) {
                            Text(
                                if (!update.apkUrl.isNullOrBlank()) "Install Update"
                                else stringResource(R.string.action_download_apk)
                            )
                        }
                    }
                    is AppUpdateDownloadState.Downloading -> {
                        TextButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.testTag("update_download_button")
                        ) {
                            Text("Downloading…")
                        }
                    }
                    is AppUpdateDownloadState.ReadyToInstall -> {
                        TextButton(
                            onClick = { onInstallApk(downloadState.apkFile) },
                            modifier = Modifier.testTag("update_install_button")
                        ) {
                            Text("Install Now")
                        }
                    }
                    is AppUpdateDownloadState.Error -> {
                        TextButton(
                            onClick = onOpenBrowser,
                            modifier = Modifier.testTag("update_browser_fallback_button")
                        ) {
                            Text("Browser")
                        }
                        TextButton(
                            onClick = onDownload,
                            modifier = Modifier.testTag("update_download_button")
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("update_dismiss_button")
            ) {
                Text(if (isDownloading) "Cancel" else stringResource(R.string.action_dismiss))
            }
        }
    )
}

private fun formatMb(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes.coerceAtLeast(0L) / (1024f * 1024f))
