package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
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
import com.example.engine.neural.NeuralBackendManager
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
    isCheckingForUpdates: Boolean = false,
    availableUpdateVersion: String? = null,
    onCheckForUpdates: () -> Unit = {},
    codecCapabilities: com.example.engine.CodecCapabilitySummary = com.example.engine.CodecCapabilitySummary.EMPTY,
    modifier: Modifier = Modifier
) {
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
                .testTag("engine_lab_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // 1. Editorial Header
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "CALIBRATION LAB",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Optical Flow Studio",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Precision motion estimation, frame pacing, and cadence tuning across CPU and GPU pipelines.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2. Architectural Hardware Spec Sheet
            item {
                HardwareSpecCard(capabilities = capabilities, codecCapabilities = codecCapabilities)
            }

            // 2a. On-Device GPU Benchmark & Auto-Tuner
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

            // 2b. App version + update check
            item {
                LabSection(
                    kicker = "BUILD",
                    title = stringResource(R.string.label_app_update_section)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.label_current_version,
                                    BuildConfig.VERSION_NAME
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = availableUpdateVersion?.let {
                                    "FlowSync $it is available"
                                } ?: stringResource(R.string.msg_up_to_date),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (isCheckingForUpdates) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            TextButton(
                                onClick = onCheckForUpdates,
                                modifier = Modifier.testTag("check_for_updates_button")
                            ) {
                                Text(stringResource(R.string.label_check_for_updates))
                            }
                        }
                    }
                }
            }

            // 2c. Appearance Theme Selector (System / Light / Dark)
            item {
                LabSection(
                    kicker = "APPEARANCE",
                    title = stringResource(R.string.label_appearance)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AppThemeMode.entries.forEach { mode ->
                                    val selected = themeMode == mode
                                    val icon = when (mode) {
                                        AppThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
                                        AppThemeMode.LIGHT -> Icons.Filled.LightMode
                                        AppThemeMode.DARK -> Icons.Filled.DarkMode
                                    }
                                    Surface(
                                        onClick = { onSetThemeMode(mode) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                        border = if (selected) {
                                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        } else null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("theme_mode_${mode.name.lowercase()}")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.size(6.dp))
                                            Text(
                                                text = mode.label,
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
                        Text(
                            text = "Switches between Clean-Room Alabaster (Light) and Matte Charcoal Darkroom (Dark), or follows your Android system setting.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 3. Compute Engine & Threading
            item {
                LabSection(
                    kicker = "COMPUTE ENGINE",
                    title = stringResource(R.string.label_compute_backend)
                ) {
                    Column {
                        ComputeBackend.entries.forEachIndexed { index, backend ->
                            val selected = config.computeBackend == backend
                            val badgeLabel = when {
                                backend == ComputeBackend.NEURAL_NNAPI ->
                                    if (NeuralBackendManager.isNeuralFlowReady) "MODEL READY" else "NO MODEL"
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

                    }
                }
            }

            // 3b. Neural model catalog: import/download/remove tflite models (Studio Lab)
            item {
                NeuralModelsSection()
            }

            // 4. Everyday essentials: on/off, motion profile, target cadence
            item {
                // Compact header on purpose: a full LabSection title here made the card the
                // tallest element on the page for two controls.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "EVERYDAY CONTROLS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.label_interpolation_switch),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (config.targetFpsMode == TargetFpsMode.OFF) {
                                        stringResource(R.string.label_interpolation_off)
                                    } else {
                                        stringResource(R.string.label_interpolation_on)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (config.targetFpsMode == TargetFpsMode.OFF) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                            }
                            Switch(
                                checked = config.targetFpsMode != TargetFpsMode.OFF,
                                onCheckedChange = { enabled ->
                                    onUpdateConfig {
                                        it.copy(
                                            targetFpsMode = if (enabled) {
                                                TargetFpsMode.MATCH_DISPLAY
                                            } else {
                                                TargetFpsMode.OFF
                                            }
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("lab_interpolation_switch")
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.label_interpolation_profile).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SvpProfile.entries.forEach { profile ->
                                    TactileOptionPill(
                                        label = profile.label,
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
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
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
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TargetFpsMode.entries.forEach { mode ->
                                    TactileOptionPill(
                                        label = mode.label,
                                        selected = config.targetFpsMode == mode,
                                        onClick = { onUpdateConfig { it.copy(targetFpsMode = mode) } },
                                        tag = "target_fps_${mode.name.lowercase()}"
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }

            // 5. Cadence: motion smoothness (profiles and shutter live above / in Advanced Tuning)
            item {
                LabSection(
                    kicker = "CADENCE",
                    title = stringResource(R.string.label_motion_smoothness)
                ) {
                    Column {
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
                                    color = MaterialTheme.colorScheme.primary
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
                    }
                }
            }

            // 6. Low-level tuning, folded away by default
            item {
                AdvancedTuningLabCard(
                    expanded = advancedExpanded,
                    onToggle = { advancedExpanded = !advancedExpanded },
                    config = config,
                    capabilities = capabilities,
                    onUpdateConfig = onUpdateConfig
                )
            }

            // 7. Playback Continuity (Background Audio & Auto-Play Queue)
            item {
                LabSection(
                    kicker = "PLAYBACK & CONTINUITY",
                    title = "Background & Playlist"
                ) {
                    Column {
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
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

/**
 * Collapsible low-level panel: vector grid, artifact masking, scene-cut threshold, shutter blend,
 * CPU worker threads and the diagnostic overlays. Kept out of the default view so the lab screen
 * reads as three everyday controls instead of a wall of sliders.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedTuningLabCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    config: SvpConfig,
    capabilities: GpuCapabilities,
    onUpdateConfig: ((SvpConfig) -> SvpConfig) -> Unit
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
                    .padding(horizontal = 18.dp, vertical = 16.dp)
                    .testTag("lab_advanced_tuning_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.label_advanced_tuning),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.label_advanced_tuning_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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
                                TactileOptionPill(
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
                                TactileOptionPill(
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
                                color = MaterialTheme.colorScheme.primary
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

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                color = MaterialTheme.colorScheme.primary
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

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LabToggleRow(
                        title = stringResource(R.string.label_film_shutter_blend),
                        subtitle = stringResource(R.string.subtitle_film_shutter_blend),
                        checked = config.filmShutterBlend,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(filmShutterBlend = checked) }
                        },
                        tag = "toggle_film_shutter_blend"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LabToggleRow(
                        title = stringResource(R.string.label_split_compare),
                        subtitle = "Compare native source FPS on left against interpolated output on right",
                        checked = config.splitScreenCompare,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(splitScreenCompare = checked) }
                        },
                        tag = "toggle_split_compare"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LabToggleRow(
                        title = stringResource(R.string.label_vector_overlay),
                        subtitle = "Overlay live optical flow vectors and occlusion zones over playback",
                        checked = config.showMotionVectors,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(showMotionVectors = checked) }
                        },
                        tag = "toggle_vector_overlay"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LabToggleRow(
                        title = stringResource(R.string.label_telemetry_hud),
                        subtitle = "Display live Source→Output FPS, compute time and the engine pill",
                        checked = config.showTelemetryHud,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(showTelemetryHud = checked) }
                        },
                        tag = "toggle_telemetry_hud"
                    )
                }
            }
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
    LabSection(
        kicker = "PERFORMANCE CALIBRATION",
        title = stringResource(R.string.benchmark_title)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.benchmark_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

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
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }

            if (summary != null && !isRunning) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        summary.gridResults.forEach { res ->
                            val isRecommended = res.grid == summary.recommendedGrid
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isRecommended) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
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
                                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
                                        } else if (res.sustains60Fps) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = when {
                                                res.sustainsDisplayHz -> "${summary.displayHz.roundToInt()} Hz OK"
                                                res.sustains60Fps -> "60 FPS OK"
                                                else -> "${res.estimatedMaxFps.roundToInt()} FPS"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (res.sustainsDisplayHz) {
                                                MaterialTheme.colorScheme.tertiary
                                            } else if (res.sustains60Fps) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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
                Button(
                    onClick = onRunBenchmark,
                    enabled = !isRunning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("run_gpu_benchmark_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = if (isRunning) {
                            stringResource(R.string.benchmark_running)
                        } else if (summary != null) {
                            stringResource(R.string.benchmark_rerun)
                        } else {
                            stringResource(R.string.benchmark_run)
                        }
                    )
                }

                if (summary != null && !isRunning) {
                    Button(
                        onClick = onApplyRecommendation,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("apply_benchmark_preset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.benchmark_apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun HardwareSpecCard(
    capabilities: GpuCapabilities,
    codecCapabilities: com.example.engine.CodecCapabilitySummary = com.example.engine.CodecCapabilitySummary.EMPTY
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "DETECTED HARDWARE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = capabilities.glRenderer,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = capabilities.optimizationNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = codecCapabilities.compactSummary(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("codec_hdr_capabilities")
                    )
                }
            }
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
        modifier = modifier.padding(horizontal = 14.dp, vertical = 12.dp),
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

@Composable
private fun LabSection(
    kicker: String,
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = kicker,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            content()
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Tactile precision radio dot
        Box(
            modifier = Modifier
                .padding(top = 3.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(
                    if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant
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
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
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

@Composable
private fun TactileOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        },
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.testTag(tag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
        )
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
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun cleanSliderColors() = SliderDefaults.colors(
    thumbColor = MaterialTheme.colorScheme.primary,
    activeTrackColor = MaterialTheme.colorScheme.primary,
    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
)
