package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.BitCyan
import com.example.ui.theme.Ink
import com.example.ui.theme.InkSurfaceVariant

/** The primary call to action: a filled accent pill. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false
) {
    Pressable(
        onClick = { if (!busy) onClick() },
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary, BitCyan)))
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 30.dp, vertical = 15.dp),
            contentAlignment = Alignment.Center
        ) {
            ButtonLabel(text = text, color = Ink, busy = busy)
        }
    }
}

/** A liquid-glass pill, for secondary actions that should sit in the glass language. */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = BitCyan.copy(alpha = 0.30f),
    busy: Boolean = false
) {
    Pressable(
        onClick = { if (!busy) onClick() },
        modifier = modifier.glassSurface(RoundedCornerShape(percent = 50), tint = tint)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 30.dp, vertical = 15.dp),
            contentAlignment = Alignment.Center
        ) {
            ButtonLabel(text = text, color = Color.White, busy = busy)
        }
    }
}

/** A quiet pill on the flat surface color. */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Pressable(
        onClick = onClick,
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(InkSurfaceVariant)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 15.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun ButtonLabel(text: String, color: Color, busy: Boolean) {
    if (busy) {
        CircularProgressIndicator(color = color, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
    } else {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}

/** A small, quiet metadata pill. */
@Composable
fun Chip(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else InkSurfaceVariant)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1
        )
    }
}

/** A shelf title with an optional trailing action. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (action != null) {
            val label: @Composable () -> Unit = {
                Text(text = action, color = BitCyan, style = MaterialTheme.typography.labelLarge)
            }
            if (onAction != null) {
                Pressable(onClick = onAction) { label() }
            } else {
                label()
            }
        }
    }
}

/**
 * A title that keeps to [maxLines] lines in the given [style]. It exists so
 * cards in a row or grid reserve the same height and stay aligned.
 */
@Composable
fun FitTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontWeight: FontWeight? = null,
    maxLines: Int = 2
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = style,
        fontWeight = fontWeight,
        maxLines = maxLines,
        minLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}
