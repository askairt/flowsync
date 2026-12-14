package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.ArtifactMasking
import com.example.data.BenchmarkSummary
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.MotionVectorGrid
import com.example.data.SvpConfig
import com.example.data.SvpProfile
import com.example.data.TargetFpsMode
import com.example.ui.components.Chip
import com.example.ui.components.GlassButton
import com.example.ui.components.Pressable
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.glassSurface
import com.example.ui.theme.BitCyan
import com.example.ui.theme.SmoothCornerShape
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EngineLabScreen(
    config: SvpConfig,
    capabilities: GpuCapabilities,
    themeMode: AppThemeMode,
    isBenchmarkRunning: Boolean,
    benchmarkProgressLabel: String,
    benchmarkProgress: Float,
    benchmarkSummary: BenchmarkSummary?,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onUpdateConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onRunBenchmark: () -> Unit,
    onApplyBenchmarkRecommendation: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Masthead: a quiet title block instead of the old kicker eyebrow, so the
            // screen opens on content rather than chrome.
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(BitCyan)
                        )
                        Text(
                            text = "Optical Flow Studio",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = "Precision motion estimation, frame pacing, and cadence tuning across CPU and GPU pipelines.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Detected hardware: the one frosted card, so the machine's identity reads as glass.
            item {
                HardwareSpecCard(capabilities = capabilities)
            }

            // On-device GPU benchmark and auto-tuner.
            item {
                GpuBenchmarkCard(
                    isRunning = isBenchmarkRunning,
                    progressLabel = benchmarkProgressLabel,
                    progress = benchmarkProgress,
                    summary = benchmarkSummary,
                    onRunBenchmark = onRunBenchmark,
                    onApplyRecommendation = onApplyBenchmarkRecommendation
                )
            }

            // Appearance theme selector (System / Light / Dark).
            item {
                LabGroup(
                    title = stringResource(R.string.label_appearance),
                    subtitle = "Light, dark, or follow the Android system setting."
                ) {
                    FlowRow(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            SelectPill(
                                label = mode.label,
                                selected = themeMode == mode,
                                onClick = { onSetThemeMode(mode) },
                                tag = "theme_mode_${mode.name.lowercase()}"
                            )
                        }
                    }
                }
            }

            // Compute engine and threading.
            item {
                LabGroup(
                    title = stringResource(R.string.label_compute_backend),
                    subtitle = "Motion-estimation pipeline and CPU worker allocation."
                ) {
                    ComputeBackend.entries.forEachIndexed { index, backend ->
                        val selected = config.computeBackend == backend
                        val badgeLabel = when {
                            backend == ComputeBackend.AUTO_HYBRID -> "SMART"
                            backend == capabilities.recommendedBackend -> "OPTIMAL"
                            else -> null
                        }
                        SelectableOptionRow(
                            title = backend.label,
                            subtitle = backend.description,
                            badge = badgeLabel,
                            selected = selected,
                            onClick = { onUpdateConfig { it.copy(computeBackend = backend) } },
                            tag = "backend_${backend.name.lowercase()}"
                        )
                        if (index < ComputeBackend.entries.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "CPU Optical Flow Worker Threads",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${config.cpuThreads} / ${capabilities.cpuCores} CORES",
                                style = MaterialTheme.typography.labelMedium,
                                color = BitCyan
                            )
                        }
                        Slider(
                            value = config.cpuThreads.toFloat(),
                            onValueChange = { v ->
                                onUpdateConfig { it.copy(cpuThreads = v.roundToInt().coerceAtLeast(1)) }
                            },
                            valueRange = 1f..capabilities.cpuCores.coerceAtLeast(2).toFloat(),
                            steps = (capabilities.cpuCores - 2).coerceAtLeast(0),
                            colors = cleanSliderColors(),
                            modifier = Modifier.testTag("cpu_threads_slider")
                        )
                    }
                }
            }

            // Target frame rate pacing.
            item {
                LabGroup(
                    title = stringResource(R.string.label_target_fps),
                    subtitle = "Pin a fixed output rate, match the panel, or scale the source cadence."
                ) {
                    FlowRow(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TargetFpsMode.entries.forEach { mode ->
                            SelectPill(
                                label = mode.label,
                                selected = config.targetFpsMode == mode,
                                onClick = { onUpdateConfig { it.copy(targetFpsMode = mode) } },
                                tag = "target_fps_${mode.name.lowercase()}"
                            )
                        }
                    }
                }
            }

            // Motion profile, smoothness and the 180° film shutter.
            item {
                LabGroup(
                    title = stringResource(R.string.label_interpolation_profile),
                    subtitle = "Named motion presets with fine smoothing and 180° shutter control."
                ) {
                    SvpProfile.entries.forEachIndexed { index, profile ->
                        SelectableOptionRow(
                            title = profile.label,
                            subtitle = profile.description,
                            badge = profile.badge,
                            selected = config.svpProfile == profile,
                            onClick = {
                                onUpdateConfig {
                                    it.copy(
                                        svpProfile = profile,
                                        artifactMasking = profile.defaultMasking,
                                        vectorGrid = profile.defaultGrid,
                                        motionSmoothness = profile.defaultSmoothness,
                                        filmShutterBlend = profile.defaultFilmShutterBlend
                                    )
                                }
                            },
                            tag = "svp_profile_${profile.name.lowercase()}"
                        )
                        if (index < SvpProfile.entries.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    val smoothnessPct = (config.motionSmoothness * 100).roundToInt()
                    val smoothnessHint = when {
                        smoothnessPct <= 15 -> "Native Cadence"
                        smoothnessPct <= 85 -> "Cinema Weighted"
                        else -> "Max Fluidity"
                    }
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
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
                                text = "$smoothnessPct% · $smoothnessHint",
                                style = MaterialTheme.typography.labelMedium,
                                color = BitCyan
                            )
                        }
                        Text(
                            text = "Dial down below 100% to preserve natural film cadence and eliminate the Soap Opera Effect.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = config.motionSmoothness.coerceIn(0f, 1f),
                            onValueChange = { v ->
                                onUpdateConfig { it.copy(motionSmoothness = v.coerceIn(0f, 1f)) }
                            },
                            valueRange = 0f..1f,
                            colors = cleanSliderColors(),
                            modifier = Modifier.testTag("motion_smoothness_slider")
                        )
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )

                    LabToggleRow(
                        title = stringResource(R.string.label_film_shutter_blend),
                        subtitle = stringResource(R.string.subtitle_film_shutter_blend),
                        checked = config.filmShutterBlend,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(filmShutterBlend = checked) }
                        },
                        tag = "toggle_film_shutter_blend"
                    )
                }
            }

            // Optical flow precision and masking.
            item {
                LabGroup(
                    title = "Optical Precision",
                    subtitle = "Vector search grid, artifact masking strength, and scene-cut sensitivity."
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.label_vector_grid),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MotionVectorGrid.entries.forEach { grid ->
                                    SelectPill(
                                        label = grid.label,
                                        selected = config.vectorGrid == grid,
                                        onClick = { onUpdateConfig { it.copy(vectorGrid = grid) } },
                                        tag = "grid_${grid.name.lowercase()}"
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.label_artifact_masking),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ArtifactMasking.entries.forEach { mask ->
                                    SelectPill(
                                        label = mask.label,
                                        selected = config.artifactMasking == mask,
                                        onClick = { onUpdateConfig { it.copy(artifactMasking = mask) } },
                                        tag = "mask_${mask.name.lowercase()}"
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.label_scene_sensitivity),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${(config.sceneChangeThreshold * 100).roundToInt()}% SAD",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = BitCyan
                                )
                            }
                            Slider(
                                value = config.sceneChangeThreshold,
                                onValueChange = { v -> onUpdateConfig { it.copy(sceneChangeThreshold = v) } },
                                valueRange = 0.12f..0.60f,
                                colors = cleanSliderColors(),
                                modifier = Modifier.testTag("scene_threshold_slider")
                            )
                        }
                    }
                }
            }

            // Diagnostic overlays.
            item {
                LabGroup(
                    title = "Inspection Overlays",
                    subtitle = "Debug and comparison overlays drawn over the live video."
                ) {
                    LabToggleRow(
                        title = stringResource(R.string.label_split_compare),
                        subtitle = "Compare native source FPS on left against interpolated output on right",
                        checked = config.splitScreenCompare,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(splitScreenCompare = checked) } },
                        tag = "toggle_split_compare"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LabToggleRow(
                        title = stringResource(R.string.label_vector_overlay),
                        subtitle = "Overlay live optical flow vectors and occlusion zones over playback",
                        checked = config.showMotionVectors,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(showMotionVectors = checked) } },
                        tag = "toggle_vector_overlay"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LabToggleRow(
                        title = stringResource(R.string.label_telemetry_hud),
                        subtitle = "Display live Source to Output FPS, compute time, and active engine pill",
                        checked = config.showTelemetryHud,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(showTelemetryHud = checked) } },
                        tag = "toggle_telemetry_hud"
                    )
                }
            }

            // Playback continuity (background audio and auto-play queue).
            item {
                LabGroup(
                    title = "Background & Playlist",
                    subtitle = "Behavior when you leave the app or a video finishes."
                ) {
                    LabToggleRow(
                        title = stringResource(R.string.label_background_audio),
                        subtitle = stringResource(R.string.subtitle_background_audio),
                        checked = config.backgroundAudioEnabled,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(backgroundAudioEnabled = checked) }
                        },
                        tag = "toggle_background_audio"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LabToggleRow(
                        title = stringResource(R.string.label_auto_play_queue),
                        subtitle = stringResource(R.string.subtitle_auto_play_queue),
                        checked = config.autoPlayQueue,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(autoPlayQueue = checked) }
                        },
                        tag = "toggle_auto_play_queue"
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun GpuBenchmarkCard(
    isRunning: Boolean,
    progressLabel: String,
    progress: Float,
    summary: BenchmarkSummary?,
    onRunBenchmark: () -> Unit,
    onApplyRecommendation: () -> Unit
) {
    LabGroup(
        title = stringResource(R.string.benchmark_title),
        subtitle = stringResource(R.string.benchmark_subtitle)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (isRunning) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = progressLabel.ifBlank { stringResource(R.string.benchmark_running) },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${(progress * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = BitCyan
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }

            if (summary != null && !isRunning) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = SmoothCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${summary.backendUsed.shortLabel} · ${summary.deviceLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${summary.displayHz.roundToInt()} HZ TARGET",
                                style = MaterialTheme.typography.labelSmall,
                                color = BitCyan
                            )
                        }

                        summary.gridResults.forEach { res ->
                            val isRecommended = res.grid == summary.recommendedGrid
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(SmoothCornerShape(10.dp))
                                    .background(
                                        if (isRecommended) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isRecommended) {
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Text(
                                        text = res.grid.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isRecommended) FontWeight.Bold else FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = String.format(Locale.US, "%.1f ms/f", res.avgFrameTimeMs),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        color = if (res.sustainsDisplayHz) {
                                            BitCyan.copy(alpha = 0.16f)
                                        } else if (res.sustains60Fps) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        },
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(
                                            text = when {
                                                res.sustainsDisplayHz -> "${summary.displayHz.roundToInt()} Hz OK"
                                                res.sustains60Fps -> "60 FPS OK"
                                                else -> "${res.estimatedMaxFps.roundToInt()} FPS"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (res.sustainsDisplayHz) {
                                                BitCyan
                                            } else if (res.sustains60Fps) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = summary.verdictNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PrimaryButton(
                    text = if (isRunning) {
                        stringResource(R.string.benchmark_running)
                    } else if (summary != null) {
                        stringResource(R.string.benchmark_rerun)
                    } else {
                        stringResource(R.string.benchmark_run)
                    },
                    onClick = onRunBenchmark,
                    busy = isRunning,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("run_gpu_benchmark_button")
                )

                if (summary != null && !isRunning) {
                    GlassButton(
                        text = stringResource(R.string.benchmark_apply),
                        onClick = onApplyRecommendation,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("apply_benchmark_preset_button")
                    )
                }
            }
        }
    }
}

@Composable
private fun HardwareSpecCard(capabilities: GpuCapabilities) {
    // Frosted glass for the machine identity card; the group header renders above it.
    LabGroup(
        title = "Detected Hardware",
        subtitle = capabilities.glRenderer,
        frosted = true
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            HardwareSpecCell(
                label = "CORES",
                value = "${capabilities.cpuCores}×",
                modifier = Modifier.weight(1f)
            )
            VerticalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.fillMaxHeight()
            )
            HardwareSpecCell(
                label = "PANEL",
                value = "${capabilities.maxDisplayHz.toInt()} Hz",
                modifier = Modifier.weight(1f)
            )
            VerticalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.fillMaxHeight()
            )
            HardwareSpecCell(
                label = "PIPELINE",
                value = when {
                    capabilities.supportsFp16Flow -> "GLES3 FP16"
                    capabilities.supportsGles3 -> "GLES 3.0"
                    else -> "GLES 2.0"
                },
                modifier = Modifier.weight(1f)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Text(
                text = capabilities.optimizationNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HardwareSpecCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * One calm group: a section header with a short muted subtitle stacked over a
 * squircle card. [frosted] swaps the flat surface for a liquid-glass card so the
 * hardware identity reads differently from the tuning groups.
 */
@Composable
private fun LabGroup(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader(title = title)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (frosted) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(SmoothCornerShape(20.dp))
            ) {
                content()
            }
        } else {
            Surface(
                shape = SmoothCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(content = content)
            }
        }
    }
}

@Composable
private fun SelectableOptionRow(
    title: String,
    subtitle: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Pressable(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    else Color.Transparent
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Tactile precision radio dot.
            Box(
                modifier = Modifier
                    .padding(top = 3.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!badge.isNullOrBlank()) {
                        Surface(
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * A selectable chip wrapped in [Pressable] so the whole pill is the tap target
 * (the base [Chip] is presentational). Keeps the tactile press scale and the
 * caller's testTag on the clickable node.
 */
@Composable
private fun SelectPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Pressable(
        onClick = onClick,
        modifier = Modifier.testTag(tag)
    ) {
        Chip(text = label, selected = selected)
    }
}

@Composable
private fun LabToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 14.dp),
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
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun cleanSliderColors() = SliderDefaults.colors(
    thumbColor = BitCyan,
    activeTrackColor = BitCyan,
    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
)
