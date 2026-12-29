package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ArtifactMasking
import com.example.data.AudioEnhancementConfig
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.MotionVectorGrid
import com.example.data.ColorLookPreset
import com.example.data.PictureTuningConfig
import com.example.data.UpscalerMode
import com.example.data.VideoEnhanceConfig
import com.example.data.SvpConfig
import com.example.data.SvpProfile
import com.example.data.TargetFpsMode
import com.example.data.VideoScaleMode
import com.example.viewmodel.FlowSyncUiState
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PortraitStudioConsole(
    uiState: FlowSyncUiState,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onOpenSvpSheet: () -> Unit,
    onOpenYouTubeVerify: () -> Unit,
    onRefreshStream: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val config = uiState.svpConfig
    val telemetry = uiState.telemetry
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .testTag("player_studio_console"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Error banner if playback failed mid-stream
        if (!uiState.errorMessage.isNullOrBlank() && uiState.currentMedia != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        if (uiState.isYouTubeError) {
                            Button(
                                onClick = onOpenYouTubeVerify,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.onSurface,
                                    contentColor = MaterialTheme.colorScheme.surface
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("error_banner_verify_youtube_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.VerifiedUser,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.btn_verify_youtube))
                            }
                        }
                        // Works for any source (and for YouTube when signing in is not the issue):
                        // re-resolves the link for fresh URLs and resumes at the current position.
                        OutlinedButton(
                            onClick = onRefreshStream,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("error_banner_refresh_stream_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_refresh_stream))
                        }
                    }
                }
            }
        }

        // 1. Essentials: interpolation on/off, motion profile, target frame rate.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Single-line header: keeping the state inline with the kicker instead of stacking
                // a second title row removes ~20dp of dead height from the console's first card.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.label_interpolation_switch).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (config.targetFpsMode == TargetFpsMode.OFF) {
                                stringResource(R.string.label_interpolation_off)
                            } else {
                                stringResource(R.string.label_interpolation_on)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (config.targetFpsMode == TargetFpsMode.OFF) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            maxLines = 1
                        )
                    }
                    Switch(
                        checked = config.targetFpsMode != TargetFpsMode.OFF,
                        onCheckedChange = { enabled ->
                            onUpdateSvpConfig {
                                it.copy(
                                    targetFpsMode = if (enabled) {
                                        TargetFpsMode.MATCH_DISPLAY
                                    } else {
                                        TargetFpsMode.OFF
                                    }
                                )
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.testTag("interpolation_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.label_interpolation_profile).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SvpProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = config.svpProfile == profile,
                                onClick = {
                                    onUpdateSvpConfig {
                                        it.copy(
                                            svpProfile = profile,
                                            artifactMasking = profile.defaultMasking,
                                            vectorGrid = profile.defaultGrid,
                                            motionSmoothness = profile.defaultSmoothness,
                                            filmShutterBlend = profile.defaultFilmShutterBlend
                                        )
                                    }
                                },
                                label = { Text(profile.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    labelColor = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier.testTag("quick_svp_profile_${profile.name.lowercase()}")
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.label_target_fps).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "PANEL ${uiState.gpuCapabilities.maxDisplayHz.toInt()} HZ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(TargetFpsMode.entries) { mode ->
                        val selected = config.targetFpsMode == mode
                        Surface(
                            onClick = { onUpdateSvpConfig { it.copy(targetFpsMode = mode) } },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                1.dp,
                                if (selected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier.testTag("quick_fps_${mode.name.lowercase()}")
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.surface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. Live Optical Telemetry Instrument Card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "OPTICAL TELEMETRY",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.1f", telemetry.sourceFps),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.alignByBaseline()
                                )
                                Text(
                                    text = "→",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.alignByBaseline()
                                )
                                Text(
                                    text = "${String.format(Locale.US, "%.1f", telemetry.outputFps)} FPS",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.alignByBaseline()
                                )
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (telemetry.isUsingGpuFlow) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.tertiary
                                            }
                                        )
                                )
                                Text(
                                    text = telemetry.activeBackendLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    FpsSparklineChart(
                        history = telemetry.fpsHistory,
                        targetFps = telemetry.targetFps,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                    )

                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TelemetryMiniStat("FLOW", String.format(Locale.US, "%.2f ms", telemetry.flowComputeMs))
                        TelemetryMiniStat("FRAME", String.format(Locale.US, "%.1f ms", telemetry.frameTimeMs))
                        TelemetryMiniStat("SYNTH", telemetry.interpolatedFramesTotal.toString())
                        TelemetryMiniStat(
                            if (uiState.isVerticalVideo) "9:16" else "RES",
                            "${uiState.videoWidth}×${uiState.videoHeight}"
                        )
                    }
                }
            }
        }

        // 3. Low-level tuning, folded away by default so the console stays scannable.
        item {
            AdvancedTuningCard(
                expanded = advancedExpanded,
                onToggle = { advancedExpanded = !advancedExpanded },
                config = config,
                maxDisplayHz = uiState.gpuCapabilities.maxDisplayHz,
                onUpdateSvpConfig = onUpdateSvpConfig,
                onOpenSvpSheet = onOpenSvpSheet
            )
        }
    }
}

/**
 * Collapsible "Advanced Tuning" panel: compute backend, diagnostics overlays and the entry point to
 * the full calibration sheet. Everything a viewer needs on a daily basis lives above this card.
 */
@Composable
private fun AdvancedTuningCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    config: SvpConfig,
    maxDisplayHz: Float,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onOpenSvpSheet: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("advanced_tuning_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.label_advanced_tuning),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.label_advanced_tuning_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) {
                        Icons.Filled.ExpandLess
                    } else {
                        Icons.Filled.ExpandMore
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = "COMPUTE ACCELERATION",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ComputeBackend.entries.forEach { backend ->
                                val selected = config.computeBackend == backend
                                Surface(
                                    onClick = { onUpdateSvpConfig { it.copy(computeBackend = backend) } },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("quick_backend_${backend.shortLabel.lowercase()}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = backend.shortLabel,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickToggleTile(
                            icon = Icons.Filled.Compare,
                            label = "Split A/B",
                            active = config.splitScreenCompare,
                            onClick = { onUpdateSvpConfig { it.copy(splitScreenCompare = !it.splitScreenCompare) } },
                            tag = "quick_toggle_split",
                            modifier = Modifier.weight(1f)
                        )
                        QuickToggleTile(
                            icon = Icons.Filled.GridOn,
                            label = "Vectors",
                            active = config.showMotionVectors,
                            onClick = { onUpdateSvpConfig { it.copy(showMotionVectors = !it.showMotionVectors) } },
                            tag = "quick_toggle_vectors",
                            modifier = Modifier.weight(1f)
                        )
                        QuickToggleTile(
                            icon = Icons.Filled.Visibility,
                            label = "HUD",
                            active = config.showTelemetryHud,
                            onClick = { onUpdateSvpConfig { it.copy(showTelemetryHud = !it.showTelemetryHud) } },
                            tag = "quick_toggle_hud",
                            modifier = Modifier.weight(1f)
                        )
                        QuickToggleTile(
                            icon = Icons.Filled.Tune,
                            label = "Tune",
                            active = !config.pictureTuning.isNeutral,
                            onClick = onOpenSvpSheet,
                            tag = "quick_open_tune_sheet",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = "Panel ${maxDisplayHz.toInt()} Hz · ${config.vectorGrid.label} grid · ${config.artifactMasking.label} masking",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickToggleTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            1.dp,
            if (active) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = modifier.testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 11.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

@Composable
private fun TelemetryMiniStat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun FpsSparklineChart(
    history: List<Float>,
    targetFps: Float,
    modifier: Modifier = Modifier
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val fillTop = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val targetLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val wellColor = MaterialTheme.colorScheme.background

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(wellColor)
    ) {
        val w = size.width
        val h = size.height
        val maxVal = maxOf(targetFps * 1.15f, 65f)

        // Subtle mid horizontal rule
        drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)

        // Dashed target FPS reference line
        val targetY = h - (targetFps / maxVal).coerceIn(0.08f, 0.92f) * h
        drawLine(
            color = targetLineColor,
            start = Offset(0f, targetY),
            end = Offset(w, targetY),
            strokeWidth = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
        )

        if (history.size >= 2) {
            val stepX = w / (history.size - 1).coerceAtLeast(1)
            val strokePath = Path()
            val fillPath = Path()
            history.forEachIndexed { idx, fps ->
                val x = idx * stepX
                val y = h - (fps / maxVal).coerceIn(0.08f, 0.92f) * h
                if (idx == 0) {
                    strokePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    strokePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, h)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(listOf(fillTop, Color.Transparent))
            )
            drawPath(
                path = strokePath,
                color = lineColor,
                style = Stroke(width = 3.2f, cap = StrokeCap.Round)
            )
        }
    }
}

/** Which half of the live tune sheet is on screen; mirrors the sidebar's Motion / Display tabs. */
internal enum class TuneSection(val label: String) {
    MOTION("Motion"),
    DISPLAY("Display")
}

/**
 * Live tuning surface used by both the landscape fullscreen sidebar and the portrait bottom sheet.
 *
 * The Motion half is strictly optical-flow / SVP synthesis controls. Everything that changes how a
 * frame looks - fullscreen scale mode, picture grade, upscaler, debanding, colour looks, ambilight
 * and HDR tone-mapping - lives in the Display half.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickSvpTuneSheet(
    config: SvpConfig,
    capabilities: GpuCapabilities,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onUpdatePictureTuning: ((PictureTuningConfig) -> PictureTuningConfig) -> Unit,
    onResetPictureTuning: () -> Unit,
    onSetFullscreenScaleMode: (VideoScaleMode) -> Unit,
    @Suppress("UNUSED_PARAMETER") onUpdateAudioEnhancement: ((AudioEnhancementConfig) -> AudioEnhancementConfig) -> Unit,
    section: TuneSection = TuneSection.MOTION,
    onSelectSection: ((TuneSection) -> Unit)? = null
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.onSurface,
        selectedLabelColor = MaterialTheme.colorScheme.surface,
        containerColor = MaterialTheme.colorScheme.surface,
        labelColor = MaterialTheme.colorScheme.onSurface
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "LIVE CALIBRATION",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = if (section == TuneSection.MOTION) "Motion & Display Tuning" else "Display & Color Tuning",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = capabilities.glRenderer,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Portrait presentation: the bottom sheet has no sidebar tabs, so it carries its own
        // Motion | Display switch. The landscape sidebar passes null and uses its tab row.
        if (onSelectSection != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TuneSection.entries.forEach { entry ->
                    FilterChip(
                        selected = section == entry,
                        onClick = { onSelectSection(entry) },
                        label = { Text(entry.label) },
                        colors = chipColors,
                        modifier = Modifier.testTag("tune_section_${entry.name.lowercase()}")
                    )
                }
            }
        }

        when (section) {
            TuneSection.MOTION -> MotionTuningContent(
                config = config,
                capabilities = capabilities,
                onUpdateSvpConfig = onUpdateSvpConfig,
                chipColors = chipColors
            )
            TuneSection.DISPLAY -> DisplayTuningContent(
                config = config,
                onUpdateSvpConfig = onUpdateSvpConfig,
                onUpdatePictureTuning = onUpdatePictureTuning,
                onResetPictureTuning = onResetPictureTuning,
                onSetFullscreenScaleMode = onSetFullscreenScaleMode,
                chipColors = chipColors
            )
        }
    }
}

/** Optical flow / SVP synthesis controls only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionTuningContent(
    config: SvpConfig,
    capabilities: GpuCapabilities,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    chipColors: SelectableChipColors
) {
    val interpolationOn = config.targetFpsMode != TargetFpsMode.OFF

    LabSwitchRow(
        title = stringResource(R.string.label_interpolation_switch),
        subtitle = if (interpolationOn) {
            stringResource(R.string.label_interpolation_on)
        } else {
            stringResource(R.string.label_interpolation_off)
        },
        checked = interpolationOn,
        onCheckedChange = { enabled ->
            onUpdateSvpConfig {
                it.copy(targetFpsMode = if (enabled) TargetFpsMode.MATCH_DISPLAY else TargetFpsMode.OFF)
            }
        },
        tag = "quick_interpolation_switch"
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.label_interpolation_profile).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SvpProfile.entries.forEach { profile ->
                FilterChip(
                    selected = config.svpProfile == profile,
                    onClick = {
                        onUpdateSvpConfig {
                            it.copy(
                                svpProfile = profile,
                                artifactMasking = profile.defaultMasking,
                                vectorGrid = profile.defaultGrid,
                                motionSmoothness = profile.defaultSmoothness,
                                filmShutterBlend = profile.defaultFilmShutterBlend
                            )
                        }
                    },
                    label = { Text(profile.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("quick_svp_profile_${profile.name.lowercase()}")
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.label_target_fps).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "PANEL ${capabilities.maxDisplayHz.toInt()} HZ",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TargetFpsMode.entries.forEach { mode ->
                FilterChip(
                    selected = config.targetFpsMode == mode,
                    onClick = { onUpdateSvpConfig { it.copy(targetFpsMode = mode) } },
                    label = { Text(mode.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("quick_target_fps_${mode.name.lowercase()}")
                )
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    LabSwitchRow(
        title = stringResource(R.string.label_show_telemetry_hud),
        subtitle = stringResource(R.string.subtitle_show_telemetry_hud),
        checked = config.showTelemetryHud,
        onCheckedChange = { checked -> onUpdateSvpConfig { it.copy(showTelemetryHud = checked) } },
        tag = "toggle_show_telemetry_hud"
    )

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = stringResource(R.string.label_skip_intro_fallback),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "Quick-skip button when a video has no chapters",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(30, 60, 85, 90).forEach { seconds ->
                FilterChip(
                    selected = config.skipIntroFallbackSeconds == seconds,
                    onClick = { onUpdateSvpConfig { it.copy(skipIntroFallbackSeconds = seconds) } },
                    label = { Text("+${seconds}s") },
                    colors = chipColors,
                    modifier = Modifier.testTag("skip_intro_fallback_$seconds")
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = "CUSTOM OP WINDOW",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "Your own Skip Intro interval for shows without chapters or community data",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "START",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(-1, 15, 30, 45, 60, 90).forEach { seconds ->
                FilterChip(
                    selected = config.customSkipStartSeconds == seconds,
                    onClick = { onUpdateSvpConfig { it.copy(customSkipStartSeconds = seconds) } },
                    label = { Text(if (seconds < 0) "Off" else "${seconds}s") },
                    colors = chipColors,
                    modifier = Modifier.testTag("custom_skip_start_$seconds")
                )
            }
        }
        Text(
            text = "END",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(-1, 60, 90, 120, 150, 180).forEach { seconds ->
                FilterChip(
                    selected = config.customSkipEndSeconds == seconds,
                    onClick = { onUpdateSvpConfig { it.copy(customSkipEndSeconds = seconds) } },
                    label = { Text(if (seconds < 0) "Off" else "${seconds}s") },
                    colors = chipColors,
                    modifier = Modifier.testTag("custom_skip_end_$seconds")
                )
            }
        }
        if (config.customSkipStartSeconds >= 0 && config.customSkipEndSeconds >= 0 &&
            config.customSkipEndSeconds <= config.customSkipStartSeconds
        ) {
            Text(
                text = "End must be after start — window disabled until fixed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }

    LabSwitchRow(
        title = stringResource(R.string.label_split_compare),
        subtitle = stringResource(R.string.subtitle_split_compare),
        checked = config.splitScreenCompare,
        onCheckedChange = { checked -> onUpdateSvpConfig { it.copy(splitScreenCompare = checked) } },
        tag = "quick_split_compare_switch"
    )

    LabSwitchRow(
        title = stringResource(R.string.label_vector_overlay),
        subtitle = stringResource(R.string.subtitle_vector_overlay),
        checked = config.showMotionVectors,
        onCheckedChange = { checked -> onUpdateSvpConfig { it.copy(showMotionVectors = checked) } },
        tag = "quick_show_vectors_switch"
    )

    LabSwitchRow(
        title = stringResource(R.string.label_smart_anime_cadence),
        subtitle = stringResource(R.string.subtitle_smart_anime_cadence),
        checked = config.smartAnimeCadenceEnabled,
        onCheckedChange = { checked -> onUpdateSvpConfig { it.copy(smartAnimeCadenceEnabled = checked) } },
        tag = "smart_anime_cadence_switch"
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    val smoothnessPct = (config.motionSmoothness * 100).roundToInt()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.label_motion_smoothness),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "$smoothnessPct%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = config.motionSmoothness.coerceIn(0f, 1f),
            onValueChange = { v ->
                onUpdateSvpConfig { it.copy(motionSmoothness = v.coerceIn(0f, 1f)) }
            },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.testTag("quick_motion_smoothness_slider")
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = stringResource(R.string.label_film_shutter_blend),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.subtitle_film_shutter_blend),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = config.filmShutterBlend,
            onCheckedChange = { checked ->
                onUpdateSvpConfig { it.copy(filmShutterBlend = checked) }
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.testTag("quick_film_shutter_switch")
        )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.label_artifact_masking).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ArtifactMasking.entries.forEach { mask ->
                FilterChip(
                    selected = config.artifactMasking == mask,
                    onClick = { onUpdateSvpConfig { it.copy(artifactMasking = mask) } },
                    label = { Text(mask.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("quick_artifact_mask_${mask.name.lowercase()}")
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.label_vector_grid).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MotionVectorGrid.entries.forEach { grid ->
                FilterChip(
                    selected = config.vectorGrid == grid,
                    onClick = { onUpdateSvpConfig { it.copy(vectorGrid = grid) } },
                    label = { Text(grid.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("quick_vector_grid_${grid.name.lowercase()}")
                )
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // Compact engine diagnostics: which backend is driving the flow and what the renderer reported.
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "DIAGNOSTICS",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Flow backend: ${config.computeBackend.label}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = capabilities.optimizationNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Everything that changes how the frame looks: scale mode, picture grade and Video Enhance. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplayTuningContent(
    config: SvpConfig,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onUpdatePictureTuning: ((PictureTuningConfig) -> PictureTuningConfig) -> Unit,
    onResetPictureTuning: () -> Unit,
    onSetFullscreenScaleMode: (VideoScaleMode) -> Unit,
    chipColors: SelectableChipColors
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.label_fullscreen_scale_mode).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VideoScaleMode.entries.forEach { mode ->
                FilterChip(
                    selected = config.fullscreenScaleMode == mode,
                    onClick = { onSetFullscreenScaleMode(mode) },
                    label = { Text(mode.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("display_scale_mode_${mode.name.lowercase()}")
                )
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // Lightweight In-Shader Picture Tuning (zero extra render pass)
    val pt = config.pictureTuning
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "IN-SHADER PICTURE GRADE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.picture_tuning_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (!pt.isNeutral) {
                TextButton(
                    onClick = onResetPictureTuning,
                    modifier = Modifier.testTag("reset_picture_tuning_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_reset))
                }
            }
        }

        PictureTuningSliderRow(
            label = stringResource(R.string.label_picture_contrast),
            valueText = String.format(Locale.US, "%.2f×", pt.contrast),
            value = pt.contrast,
            valueRange = 0.70f..1.40f,
            onValueChange = { v -> onUpdatePictureTuning { it.copy(contrast = v) } },
            tag = "picture_contrast_slider"
        )
        PictureTuningSliderRow(
            label = stringResource(R.string.label_picture_saturation),
            valueText = "${(pt.saturation * 100f).roundToInt()}%",
            value = pt.saturation,
            valueRange = 0.0f..1.60f,
            onValueChange = { v -> onUpdatePictureTuning { it.copy(saturation = v) } },
            tag = "picture_saturation_slider"
        )
        PictureTuningSliderRow(
            label = stringResource(R.string.label_picture_warmth),
            valueText = when {
                pt.warmth > 0.03f -> "+${(pt.warmth * 100f).roundToInt()} Warm"
                pt.warmth < -0.03f -> "${(pt.warmth * 100f).roundToInt()} Cool"
                else -> "Neutral"
            },
            value = pt.warmth,
            valueRange = -1.0f..1.0f,
            onValueChange = { v -> onUpdatePictureTuning { it.copy(warmth = v) } },
            tag = "picture_warmth_slider"
        )
        PictureTuningSliderRow(
            label = stringResource(R.string.label_picture_sharpness),
            valueText = "${(pt.sharpness * 100f).roundToInt()}%",
            value = pt.sharpness,
            valueRange = 0.0f..1.0f,
            onValueChange = { v -> onUpdatePictureTuning { it.copy(sharpness = v) } },
            tag = "picture_sharpness_slider"
        )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // v1.7.0 Video Enhance: GPU upscaler, debanding, cinema looks, ambilight and HDR tone-map.
    // All of it is fused into the present shader, so there is no extra full-res pass.
    VideoEnhanceSection(
        enhance = config.videoEnhance,
        onUpdateEnhance = { transform ->
            onUpdateSvpConfig { it.copy(videoEnhance = transform(it.videoEnhance)) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoEnhanceSection(
    enhance: VideoEnhanceConfig,
    onUpdateEnhance: ((VideoEnhanceConfig) -> VideoEnhanceConfig) -> Unit
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.onSurface,
        selectedLabelColor = MaterialTheme.colorScheme.surface,
        containerColor = MaterialTheme.colorScheme.surface,
        labelColor = MaterialTheme.colorScheme.onSurface
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "VIDEO ENHANCE",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.label_video_enhance_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        // 1. Spatial upscaler
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.label_upscaler).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                UpscalerMode.entries.forEach { mode ->
                    FilterChip(
                        selected = enhance.upscalerMode == mode,
                        onClick = { onUpdateEnhance { it.copy(upscalerMode = mode) } },
                        label = { Text(mode.label) },
                        colors = chipColors,
                        modifier = Modifier.testTag("upscaler_${mode.name.lowercase()}")
                    )
                }
            }
            if (enhance.upscalerMode != UpscalerMode.OFF) {
                PictureTuningSliderRow(
                    label = stringResource(R.string.label_upscaler_strength),
                    valueText = "${(enhance.upscalerStrength * 100f).roundToInt()}%",
                    value = enhance.upscalerStrength,
                    valueRange = 0f..1f,
                    onValueChange = { v -> onUpdateEnhance { it.copy(upscalerStrength = v) } },
                    tag = "upscaler_strength_slider"
                )
            }
        }

        // 2. 8-bit debanding
        LabSwitchRow(
            title = stringResource(R.string.label_deband),
            subtitle = stringResource(R.string.subtitle_deband),
            checked = enhance.debandEnabled,
            onCheckedChange = { checked -> onUpdateEnhance { it.copy(debandEnabled = checked) } },
            tag = "deband_switch"
        )

        // 3. Cinema color look
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.label_color_look).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ColorLookPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = enhance.colorLook == preset,
                        onClick = { onUpdateEnhance { it.copy(colorLook = preset) } },
                        label = { Text(preset.label) },
                        colors = chipColors,
                        modifier = Modifier.testTag("color_look_${preset.name.lowercase()}")
                    )
                }
            }
        }

        // 4. Ambient glow (Ambilight)
        LabSwitchRow(
            title = stringResource(R.string.label_ambient_glow),
            subtitle = stringResource(R.string.subtitle_ambient_glow),
            checked = enhance.ambientGlowEnabled,
            onCheckedChange = { checked -> onUpdateEnhance { it.copy(ambientGlowEnabled = checked) } },
            tag = "ambient_glow_switch"
        )
        if (enhance.ambientGlowEnabled) {
            PictureTuningSliderRow(
                label = stringResource(R.string.label_ambient_intensity),
                valueText = "${(enhance.ambientGlowIntensity * 100f).roundToInt()}%",
                value = enhance.ambientGlowIntensity,
                valueRange = 0f..1f,
                onValueChange = { v -> onUpdateEnhance { it.copy(ambientGlowIntensity = v) } },
                tag = "ambient_intensity_slider"
            )
        }

        // 5. Auto HDR tone-map & output mode
        LabSwitchRow(
            title = stringResource(R.string.label_hdr_tonemap),
            subtitle = stringResource(R.string.subtitle_hdr_tonemap),
            checked = enhance.hdrToneMapEnabled,
            onCheckedChange = { checked -> onUpdateEnhance { it.copy(hdrToneMapEnabled = checked) } },
            tag = "hdr_tonemap_switch"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            com.example.data.HdrOutputMode.entries.forEach { mode ->
                val selected = enhance.hdrOutputMode == mode
                FilterChip(
                    selected = selected,
                    onClick = { onUpdateEnhance { it.copy(hdrOutputMode = mode) } },
                    label = {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.testTag("hdr_output_${mode.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun LabSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun PictureTuningSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    tag: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}
