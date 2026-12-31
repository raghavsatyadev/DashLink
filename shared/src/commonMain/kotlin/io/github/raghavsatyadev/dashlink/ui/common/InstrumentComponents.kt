package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyBar
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.EnergySectionHeader
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.appkit.energy.LocalAppEnergyHue
import io.github.raghavsatyadev.appkit.energy.isDarkEnergy
import kotlin.math.roundToInt

/** Formats gigabytes with up to one decimal place (drops trailing `.0`). */
fun formatGb(gb: Float): String {
  val tenths = (gb * 10f).roundToInt()
  return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}

/**
 * Quiet Borealis smoked/frost glass instrument surface with optional specular rim glow.
 */
@Composable
fun InstrumentCard(
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
  shape: CornerBasedShape = RoundedCornerShape(22.dp),
  containerColor: Color = Color.Unspecified,
  borderColor: Color = Color.Unspecified,
  hue: EnergyHue? = null,
  glow: () -> Float = { if (hue != null) 0.45f else 0f },
  content: @Composable ColumnScope.() -> Unit,
) {
  GlassPanel(
    shape = shape,
    color = containerColor,
    hue = hue,
    glow = glow,
    modifier =
      modifier
        .fillMaxWidth()
        .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
  ) {
    Column(content = content)
  }
}

@Composable
fun instrumentSurfaceColor(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
    MaterialTheme.colorScheme.surfaceContainerLow
  } else {
    MaterialTheme.colorScheme.surfaceContainerLowest
  }

/** Luminous automotive storage gauge bar; shifts to amber above 80% and coral above 92%. */
@Composable
fun SegmentedStorageBar(
  fraction: Float,
  modifier: Modifier = Modifier,
  height: Dp = 6.dp,
) {
  val clamped = fraction.coerceIn(0f, 1f)
  val barHue =
    when {
      clamped >= 0.92f -> EnergyHue.Coral
      clamped >= 0.80f -> EnergyHue.Gold
      else -> LocalAppEnergyHue.current
    }
  EnergyBar(
    progress = { clamped },
    hue = barHue,
    modifier = modifier.fillMaxWidth().height(height),
  )
}

/** Tinted icon badge + title/subtitle + chevron row, for grouped navigation cards. */
@Composable
fun InstrumentNavRow(
  title: String,
  subtitle: String,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  iconTint: Color = if (isDarkEnergy) LocalAppEnergyHue.current.darkInk else LocalAppEnergyHue.current.ink,
  iconContainer: Color = LocalAppEnergyHue.current.core.copy(alpha = if (isDarkEnergy) 0.16f else 0.12f),
  trailingText: String? = null,
) {
  Row(
    modifier = modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Box(
      modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(iconContainer),
      contentAlignment = Alignment.Center,
    ) {
      Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (trailingText != null) {
      Text(
        trailingText,
        style = MaterialTheme.typography.labelMedium,
        color = if (isDarkEnergy) LocalAppEnergyHue.current.darkInk else LocalAppEnergyHue.current.ink,
        maxLines = 1,
        softWrap = false,
      )
    }
    Icon(
      DashIcons.ChevronRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
      modifier = Modifier.size(20.dp),
    )
  }
}

/** Borealis section header for automotive instrument groups ("Storage & tools", "Thermal", etc.). */
@Composable
fun InstrumentSectionLabel(text: String, modifier: Modifier = Modifier) {
  EnergySectionHeader(
    title = text,
    modifier = modifier.padding(top = 6.dp, start = 4.dp),
  )
}

@Composable
private fun InstrumentComponentsSample() {
  Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    InstrumentSectionLabel("Storage & tools")
    InstrumentCard {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("38.4 / 64 GB", style = MaterialTheme.typography.titleMedium.tnum(), fontWeight = FontWeight.SemiBold)
        SegmentedStorageBar(0.6f)
        SegmentedStorageBar(0.84f)
        SegmentedStorageBar(0.95f)
      }
    }
    InstrumentCard {
      InstrumentNavRow(
        title = "Line up the view",
        subtitle = "Horizon alignment grid for mounted framing",
        icon = DashIcons.Horizon,
        onClick = {},
      )
    }
  }
}

@Preview
@Composable
private fun InstrumentComponentsLightPreview() = DashPreview(dark = false) { InstrumentComponentsSample() }

@Preview
@Composable
private fun InstrumentComponentsDarkPreview() = DashPreview(dark = true) { InstrumentComponentsSample() }
