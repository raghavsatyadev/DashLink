package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import io.github.raghavsatyadev.appkit.components.PreviewHost
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.LocalAppEnergyHue
import io.github.raghavsatyadev.appkit.energy.energyDarkColorScheme
import io.github.raghavsatyadev.appkit.energy.energyLightColorScheme
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.appkit.theme.ui.BrandPalette
import io.github.raghavsatyadev.appkit.theme.ui.ExpressiveAppTheme

/**
 * DashLink palette from the logo: headlight coral-orange on pure black/white, with cockpit amber
 * as secondary and nominal emerald as tertiary, paired with [RecRed] reserved for live REC dots.
 */
val DashPalette =
  BrandPalette(
    primaryLight = EnergyHue.Coral.ink,
    primaryDark = EnergyHue.Coral.darkInk,
    secondaryLight = EnergyHue.Gold.ink,
    secondaryDark = EnergyHue.Gold.darkInk,
    tertiaryLight = EnergyHue.Emerald.ink,
    tertiaryDark = EnergyHue.Emerald.darkInk,
    surfaceDark = Color(0xFF000000),
    surfaceLight = Color(0xFFFFFFFF),
  )

/** Root Borealis AI-Era theme for DashLink (Android + Desktop). */
@Composable
fun DashLinkTheme(
  mode: AppThemeMode,
  content: @Composable () -> Unit,
) {
  val dark = mode == AppThemeMode.DARK
  val scheme =
    if (dark) {
      energyDarkColorScheme(
        hue = EnergyHue.Coral,
        secondary = EnergyHue.Gold,
        tertiary = EnergyHue.Emerald,
      )
    } else {
      energyLightColorScheme(
        hue = EnergyHue.Coral,
        secondary = EnergyHue.Gold,
        tertiary = EnergyHue.Emerald,
      )
    }
  CompositionLocalProvider(LocalAppEnergyHue provides EnergyHue.Coral) {
    ExpressiveAppTheme(mode = mode, colorScheme = scheme, content = content)
  }
}

/** The recording dot and REC indicators: always signal red, in both themes. */
val RecRed = Color(0xFFFF3B30)

/** Contrast-safe recording/event red for text on light surfaces; signal red in dark. */
@Composable
fun recRedText(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) EnergyHue.Coral.darkInk else EnergyHue.Coral.ink

/** Deep optical black-slate backdrop for live camera viewfinders. */
val ViewfinderBg = Color(0xFF070A0F)
val ViewfinderGlow = Color(0xFF141C2B)

/** Cockpit amber for parked watch, thermal warmth, and motion warnings. */
@Composable
fun instrumentAmber(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) EnergyHue.Gold.darkInk else EnergyHue.Gold.ink

/** Nominal emerald for healthy telemetry and verified checksums. */
@Composable
fun nominalEmerald(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) EnergyHue.Emerald.darkInk else EnergyHue.Emerald.ink

/** Tabular numerals (`tnum`) so live telemetry readouts never jitter horizontally. */
fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Previews: the app theme with DashLink's Borealis Coral palette. */
@Composable
fun DashPreview(dark: Boolean, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalAppEnergyHue provides EnergyHue.Coral) {
    PreviewHost(
      darkTheme = dark,
      colorScheme =
        if (dark) {
          energyDarkColorScheme(EnergyHue.Coral, secondary = EnergyHue.Gold, tertiary = EnergyHue.Emerald)
        } else {
          energyLightColorScheme(EnergyHue.Coral, secondary = EnergyHue.Gold, tertiary = EnergyHue.Emerald)
        },
      content = content,
    )
  }
}
