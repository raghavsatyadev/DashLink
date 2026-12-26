package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import io.github.raghavsatyadev.appkit.components.PreviewHost
import io.github.raghavsatyadev.appkit.theme.ui.BrandPalette

/**
 * DashLink palette from the logo: headlight orange on carbon black, with amber as the accent, paired with [RecRed] reserved for live REC indicators.
 */
val DashPalette =
  BrandPalette(
    primaryLight = Color(0xFFA84E00),
    primaryDark = Color(0xFFFF9A59),
    secondaryLight = Color(0xFF775842),
    secondaryDark = Color(0xFFE7BEA3),
    tertiaryLight = Color(0xFF7F5600),
    tertiaryDark = Color(0xFFFFBA3E),
    surfaceDark = Color(0xFF15100D),
    surfaceLight = Color(0xFFFFF8F4),
  )

/** The recording dot and REC indicators: always signal red, in both themes. */
val RecRed = Color(0xFFFF3B30)

/** Contrast-safe recording/event red for text on light surfaces; signal red in dark. */
@Composable
fun recRedText(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) RecRed else Color(0xFFBA1A1A)

/** Deep optical black-slate backdrop for live camera viewfinders. */
val ViewfinderBg = Color(0xFF070A0F)
val ViewfinderGlow = Color(0xFF141C2B)

/** Cockpit amber for parked watch, thermal warmth, and motion warnings. */
@Composable
fun instrumentAmber(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFF5A623) else Color(0xFFB45309)

/** Nominal emerald for healthy telemetry and verified checksums. */
@Composable
fun nominalEmerald(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF34D399) else Color(0xFF047857)

/** Tabular numerals (`tnum`) so live telemetry readouts never jitter horizontally. */
fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Previews: the app theme with DashLink's palette. */
@Composable
fun DashPreview(dark: Boolean, content: @Composable () -> Unit) =
  PreviewHost(darkTheme = dark, palette = DashPalette, content = content)
