package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.InkSurface
import com.example.ui.theme.InkSurfaceVariant
import com.example.ui.theme.SmoothCornerShape

/**
 * An animated shimmer placeholder.
 *
 * The sweep value is read inside [drawBehind], so the block redraws rather than
 * recomposing every frame. With a screenful of placeholders that is the
 * difference between a smooth and a stuttering first paint.
 */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val sweep by transition.animateFloat(
        initialValue = -400f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerX"
    )
    androidx.compose.foundation.layout.Box(
        modifier = modifier
            .clip(SmoothCornerShape(corner))
            .drawBehind {
                val x = sweep
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(InkSurface, InkSurfaceVariant, InkSurface),
                        start = Offset(x - 400f, 0f),
                        end = Offset(x, 0f)
                    )
                )
            }
    )
}

/** A poster-shaped shimmer that mirrors the grid card layout. */
@Composable
fun ShimmerPosterCard(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
            corner = 18.dp
        )
        Spacer(Modifier.height(8.dp))
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp),
            corner = 6.dp
        )
        Spacer(Modifier.height(6.dp))
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(11.dp),
            corner = 6.dp
        )
    }
}
