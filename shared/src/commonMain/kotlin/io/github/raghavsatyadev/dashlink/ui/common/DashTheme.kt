package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import io.github.raghavsatyadev.appkit.components.PreviewHost
import io.github.raghavsatyadev.appkit.theme.ui.BrandPalette

/**
 * DashLink automotive-instrument palette: deep carbon-slate dark surfaces, crisp precision cobalt,
 * signal teal, and cockpit amber — paired with [RecRed] reserved for live REC indicators.
 */
val DashPalette =
  BrandPalette(
    primaryLight = Color(0xFF1D4ED8),
    primaryDark = Color(0xFF7CB4FF),
    secondaryLight = Color(0xFF0E6B74),
    secondaryDark = Color(0xFF56D4DD),
    tertiaryLight = Color(0xFFB45309),
    tertiaryDark = Color(0xFFF5A623),
    surfaceDark = Color(0xFF0A0D12),
    surfaceLight = Color(0xFFF4F6FA),
  )

/** The recording dot and REC labels: always signal red, in both themes. */
val RecRed = Color(0xFFFF3B30)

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
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF34D399) else Color(0xFF059669)

/** Tabular numerals (`tnum`) so live telemetry readouts never jitter horizontally. */
fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Previews: the app theme with DashLink's palette. */
@Composable
fun DashPreview(dark: Boolean, content: @Composable () -> Unit) =
  PreviewHost(darkTheme = dark, palette = DashPalette, content = content)
