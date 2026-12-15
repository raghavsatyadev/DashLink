package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import kotlin.math.roundToInt

/** Formats gigabytes with up to one decimal place (drops trailing `.0`). */
fun formatGb(gb: Float): String {
  val tenths = (gb * 10f).roundToInt()
  return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}

/**
 * Crisp hairline-bordered automotive instrument surface. Replaces generic uniform elevated cards
 * with high-contrast carbon-slate (dark) or precision aluminum-white (light) panels.
 */
@Composable
fun InstrumentCard(
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
  shape: Shape = RoundedCornerShape(20.dp),
  containerColor: Color = instrumentSurfaceColor(),
  borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
  content: @Composable ColumnScope.() -> Unit,
) {
  val border = BorderStroke(1.dp, borderColor)
  if (onClick != null) {
    Surface(
      onClick = onClick,
      modifier = modifier.fillMaxWidth(),
      shape = shape,
      color = containerColor,
      border = border,
    ) {
      Column(content = content)
    }
  } else {
    Surface(
      modifier = modifier.fillMaxWidth(),
      shape = shape,
      color = containerColor,
      border = border,
    ) {
      Column(content = content)
    }
  }
}

@Composable
fun instrumentSurfaceColor(): Color =
  if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
    MaterialTheme.colorScheme.surfaceContainerLow
  } else {
    MaterialTheme.colorScheme.surfaceContainerLowest
  }

/** Sleek automotive storage gauge bar; shifts to amber above 80% and signal red above 92%. */
@Composable
fun SegmentedStorageBar(
  fraction: Float,
  modifier: Modifier = Modifier,
  height: Dp = 6.dp,
) {
  val clamped = fraction.coerceIn(0f, 1f)
  val fillColor =
    when {
      clamped >= 0.92f -> RecRed
      clamped >= 0.80f -> instrumentAmber()
      else -> MaterialTheme.colorScheme.primary
    }
  val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
  Box(
    modifier = modifier.fillMaxWidth().height(height).clip(CircleShape).background(trackColor),
  ) {
    if (clamped > 0f) {
      Box(
        modifier = Modifier.fillMaxWidth(clamped).fillMaxHeight().clip(CircleShape).background(fillColor),
      )
    }
  }
}

/** Tinted icon badge + title/subtitle + chevron row, for grouped navigation cards. */
@Composable
fun InstrumentNavRow(
  title: String,
  subtitle: String,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  iconTint: Color = MaterialTheme.colorScheme.primary,
  iconContainer: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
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
        color = MaterialTheme.colorScheme.primary,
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

/** Uppercase micro-label for automotive instrument headers ("STORAGE", "THERMAL", "CAMERA & ACCESS"). */
@Composable
fun InstrumentSectionLabel(text: String, modifier: Modifier = Modifier) {
  Text(
    text = text.uppercase(),
    style = MaterialTheme.typography.labelMedium.tnum(),
    fontWeight = FontWeight.SemiBold,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    softWrap = false,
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
