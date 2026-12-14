package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.glass.Backdrop
import com.example.ui.glass.drawBackdrop
import com.example.ui.glass.effects.blur
import com.example.ui.glass.highlight.Highlight
import com.example.ui.glass.isRenderEffectSupported
import com.example.ui.glass.shadow.Shadow

/** The dark translucent tint shared by every glass surface in the app. */
val GlassTint: Color = Color(0xFF0B0D12).copy(alpha = 0.42f)

private val GlassRim: Color = Color.White.copy(alpha = 0.16f)
private val GlassRimFaint: Color = Color.White.copy(alpha = 0.02f)
private val GlassSheen: Color = Color.White.copy(alpha = 0.06f)

/**
 * A cheap frosted look (no backdrop sampling): translucent tint, a soft top
 * sheen and a glass rim. Safe to drop on list rows and cards everywhere, and
 * the fallback the heavier [GlassSurface] uses when RenderEffect is missing.
 */
fun Modifier.glassSurface(
    shape: Shape,
    tint: Color = GlassTint,
    rim: Boolean = true
): Modifier =
    this
        .clip(shape)
        .background(tint)
        .background(Brush.verticalGradient(listOf(GlassSheen, Color.Transparent)))
        .then(
            if (rim) {
                Modifier.border(1.dp, Brush.verticalGradient(listOf(GlassRim, GlassRimFaint)), shape)
            } else {
                Modifier
            }
        )

/**
 * A liquid-glass surface.
 *
 * With a [backdrop] and RenderEffect available (Android 12+), it draws a real
 * blurred, refracted sample of the content behind it plus a rim and a soft
 * shadow, the same way the navigation bar does. Elsewhere it falls back to the
 * frosted [glassSurface] look, so the whole app keeps one visual language
 * instead of the effect living only in the bottom bar.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    tint: Color = GlassTint,
    backdrop: Backdrop? = null,
    blurRadius: Dp = 24.dp,
    backdropScale: Float = 0.7f,
    rim: Boolean = true,
    elevation: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val surface = if (backdrop != null && isRenderEffectSupported()) {
        val density = LocalDensity.current
        // The layer is recorded downscaled, so the blur radius scales to match.
        val blurPx = with(density) { blurRadius.toPx() } * backdropScale
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = { blur(blurPx) },
            highlight = { Highlight.Default },
            shadow = { Shadow.Default },
            onDrawSurface = { drawRect(tint, size = size) },
            backdropScale = backdropScale
        )
    } else {
        Modifier
            .then(if (elevation > 0.dp) Modifier.shadow(elevation, shape, clip = false) else Modifier)
            .glassSurface(shape = shape, tint = tint, rim = rim)
    }
    Box(modifier = modifier.then(surface), content = content)
}
