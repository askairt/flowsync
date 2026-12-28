package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AudioEnhancementConfig
import com.example.data.AudioPreset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Equalizer / bass boost / loudness section, shared by the portrait Extras sheet and the
 * landscape fullscreen settings sidebar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioEqualizerSection(
    config: AudioEnhancementConfig,
    onUpdateAudioEnhancement: ((AudioEnhancementConfig) -> AudioEnhancementConfig) -> Unit,
    modifier: Modifier = Modifier,
    enabledLabel: String = stringResource(R.string.label_audio_enhancement)
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.onSurface,
        selectedLabelColor = MaterialTheme.colorScheme.surface,
        containerColor = MaterialTheme.colorScheme.surface,
        labelColor = MaterialTheme.colorScheme.onSurface
    )
    val sanitized = config.sanitized()
    val bands = sanitized.normalizedBandLevels()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Equalizer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_audio_equalizer),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = enabledLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.subtitle_audio_enhancement),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = sanitized.enabled,
                onCheckedChange = { checked ->
                    onUpdateAudioEnhancement { it.copy(enabled = checked) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.testTag("audio_enhancement_switch")
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AudioPreset.entries.forEach { preset ->
                FilterChip(
                    selected = sanitized.preset == preset,
                    onClick = {
                        onUpdateAudioEnhancement { it.withPreset(preset, enable = true) }
                    },
                    label = { Text(preset.label) },
                    colors = chipColors,
                    modifier = Modifier.testTag("audio_preset_${preset.name.lowercase()}")
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 5-band EQ
        Text(
            text = stringResource(R.string.label_equalizer_bands).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        bands.forEachIndexed { index, levelMb ->
            AudioSliderRow(
                label = AudioEnhancementConfig.bandLabel(index),
                valueText = AudioLevelText.signedDb(levelMb),
                value = levelMb.toFloat(),
                valueRange = AudioEnhancementConfig.MIN_BAND_MB.toFloat()..
                    AudioEnhancementConfig.MAX_BAND_MB.toFloat(),
                enabled = sanitized.enabled,
                onValueChange = { raw ->
                    val level = raw.roundToInt()
                    onUpdateAudioEnhancement { it.withBandLevel(index, level) }
                },
                tag = "audio_band_slider_$index"
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        AudioSliderRow(
            label = stringResource(R.string.label_bass_boost),
            valueText = "${(sanitized.bassBoostStrength / 10f).roundToInt()}%",
            value = sanitized.bassBoostStrength.toFloat(),
            valueRange = 0f..AudioEnhancementConfig.MAX_BASS_STRENGTH.toFloat(),
            enabled = sanitized.enabled,
            onValueChange = { raw ->
                val strength = raw.roundToInt()
                onUpdateAudioEnhancement { it.withBassBoost(strength) }
            },
            tag = "audio_bass_slider"
        )

        AudioSliderRow(
            label = stringResource(R.string.label_loudness_gain),
            valueText = AudioLevelText.signedDb(sanitized.loudnessGainMb),
            value = sanitized.loudnessGainMb.toFloat(),
            valueRange = 0f..AudioEnhancementConfig.MAX_LOUDNESS_GAIN_MB.toFloat(),
            enabled = sanitized.enabled,
            onValueChange = { raw ->
                val gain = raw.roundToInt()
                onUpdateAudioEnhancement { it.withLoudnessGain(gain) }
            },
            tag = "audio_loudness_slider"
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Bluetooth Audio Sync Delay works independently of the EQ toggle.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = stringResource(R.string.label_audio_delay),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.subtitle_audio_delay),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = AudioLevelText.signedMs(sanitized.audioDelayMs),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (sanitized.audioDelayMs != 0L) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Slider(
                value = sanitized.audioDelayMs.toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / AudioEnhancementConfig.AUDIO_DELAY_STEP_MS).roundToInt() *
                        AudioEnhancementConfig.AUDIO_DELAY_STEP_MS)
                        .coerceIn(
                            AudioEnhancementConfig.MIN_AUDIO_DELAY_MS,
                            AudioEnhancementConfig.MAX_AUDIO_DELAY_MS
                        )
                    onUpdateAudioEnhancement { it.withAudioDelay(snapped) }
                },
                valueRange = AudioEnhancementConfig.MIN_AUDIO_DELAY_MS.toFloat()..
                    AudioEnhancementConfig.MAX_AUDIO_DELAY_MS.toFloat(),
                steps = ((AudioEnhancementConfig.MAX_AUDIO_DELAY_MS - AudioEnhancementConfig.MIN_AUDIO_DELAY_MS) /
                    AudioEnhancementConfig.AUDIO_DELAY_STEP_MS).toInt() - 1,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                modifier = Modifier.testTag("audio_delay_slider")
            )
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.note_audio_effect_support),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (!sanitized.isNeutral) {
                    TextButton(
                        onClick = { onUpdateAudioEnhancement { it.reset() } },
                        modifier = Modifier.testTag("audio_reset_button")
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
        }
    }
}

@Composable
private fun AudioSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    tag: String
) {
    val safeValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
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
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Slider(
            value = safeValue,
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

/** Shared mB → dB label helper so the panel and tests agree on formatting. */
internal object AudioLevelText {
    fun signedDb(levelMb: Int): String {
        if (abs(levelMb) < 5) return "0 dB"
        val db = levelMb / 100f
        return if (db > 0f) {
            String.format(Locale.US, "+%.1f dB", db)
        } else {
            String.format(Locale.US, "%.1f dB", db)
        }
    }

    fun signedMs(delayMs: Long): String = when {
        delayMs > 0L -> "+${delayMs} ms"
        delayMs < 0L -> "${delayMs} ms"
        else -> "0 ms"
    }
}
