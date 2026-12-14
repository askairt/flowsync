package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// FlowSync Ink palette.
//
// Dark-first, the way the rest of the product family reads: one near-black
// canvas, quiet surfaces a step above it, and a single cool accent family
// instead of the four loud hues the app used to carry. Keeping the accent
// space small is what lets the video and the glass surfaces stay the focus.

/** Accents. One cool family; [BitBlue] leads, the rest are sparing highlights. */
val BitBlue = Color(0xFF5B8CFF)
val BitCyan = Color(0xFF22D3EE)
val BitViolet = Color(0xFFA78BFA)
val BitMagenta = Color(0xFFFF4D8D)
val BitBlueDim = Color(0xFF22315E)
val BitGreen = Color(0xFF34D399)

/** Surfaces, dark-first. */
val Ink = Color(0xFF0B0D12)
val InkSurface = Color(0xFF12141A)
val InkSurfaceVariant = Color(0xFF1A1D26)
val InkOutline = Color(0xFF2A2E3A)

/** Text on the dark surfaces. */
val CloudWhite = Color(0xFFE6E9F0)
val CloudMuted = Color(0xFF9AA0AE)
val CloudFaint = Color(0xFF5F6675)

/**
 * Player stage tokens.
 *
 * Playback is always dark regardless of the app theme: these sit over live
 * video, so they are fixed translucent inks rather than scheme colors.
 */
val StageInk = Ink
val StageOverlayGlass = Color(0xC4121418)
val StageOverlayPill = Color(0xCC181A1F)
val StageInkText = CloudWhite
val StageMutedText = Color(0xFFB7B6B0)
val StageAccent = BitCyan
val StageGood = BitGreen

/** The light counterpart of the palette, for the explicit light theme. */
val DayCanvas = Color(0xFFF4F5F8)
val DaySurface = Color(0xFFFFFFFF)
val DaySurfaceVariant = Color(0xFFE9EBF0)
val DayOutline = Color(0xFFD8DCE4)
val DayText = Color(0xFF14161C)
val DayTextMuted = Color(0xFF5A6172)
val BitBlueDeep = Color(0xFF3B6FE0)
