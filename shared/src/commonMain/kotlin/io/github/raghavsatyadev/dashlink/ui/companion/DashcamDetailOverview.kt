package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.LinkTransport
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.SegmentedStorageBar
import io.github.raghavsatyadev.dashlink.ui.common.ViewfinderBg
import io.github.raghavsatyadev.dashlink.ui.common.ViewfinderGlow
import io.github.raghavsatyadev.dashlink.ui.common.formatGb
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import io.github.raghavsatyadev.dashlink.ui.common.tnum
import kotlin.math.roundToInt

/** Overview cockpit: Hero Live Viewfinder, 3-column Telemetry Deck, Verified Offload, Health strip. */
@Composable
internal fun DashcamOverviewTab(
  dashcam: Dashcam,
  storage: StorageSummary,
  onLive: () -> Unit,
  onOffload: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  HeroViewfinderCard(dashcam = dashcam, onLive = onLive)
  TelemetryDeckCard(dashcam = dashcam, storage = storage)
  OffloadActionCard(storage = storage, onOffload = onOffload)
  HealthSummaryCard(dashcam = dashcam, onOpenSettings = onOpenSettings)
}

@Composable
private fun HeroViewfinderCard(dashcam: Dashcam, onLive: () -> Unit) {
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val border = if (isDark) Color.White.copy(alpha = 0.14f) else MaterialTheme.colorScheme.outlineVariant
  val badgeDot =
    when (dashcam.state) {
      RecordingState.Recording -> RecRed
      RecordingState.Parked,
      RecordingState.Overheated -> Color(0xFFF5A623)
      RecordingState.Paused -> Color(0xFF94A3B8)
    }
  val badgeText =
    when (dashcam.state) {
      RecordingState.Recording -> "REC"
      RecordingState.Parked -> "PARKED"
      RecordingState.Paused -> "PAUSED"
      RecordingState.Overheated -> "COOLING"
    }
  val lensCaption = dashcam.lenses.joinToString(" · ") { it.label.uppercase() }.ifBlank { "FRONT" }

  Surface(
    onClick = onLive,
    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
    shape = RoundedCornerShape(22.dp),
    color = ViewfinderBg,
    border = BorderStroke(1.dp, border),
  ) {
    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(ViewfinderGlow, ViewfinderBg)))) {
      ViewfinderReticle(Modifier.fillMaxSize())

      Row(
        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ViewfinderBadge {
          Box(Modifier.size(8.dp).clip(CircleShape).background(badgeDot))
          Text(
            badgeText,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium.tnum(),
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            softWrap = false,
          )
        }
        ViewfinderBadge {
          Icon(DashIcons.Wifi, contentDescription = null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(14.dp))
          Text(
            dashcam.transport.label,
            color = Color.White.copy(alpha = 0.92f),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            lensCaption,
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelSmall.tnum(),
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp,
            maxLines = 1,
            softWrap = false,
          )
          Text(
            "Seen ${dashcam.lastSeen}",
            color = Color.White.copy(alpha = 0.56f),
            style = MaterialTheme.typography.labelSmall.tnum(),
            maxLines = 1,
            softWrap = false,
          )
        }
        Surface(
          onClick = onLive,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(DashIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(
              "Watch live",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ViewfinderBadge(content: @Composable () -> Unit) {
  Surface(
    shape = CircleShape,
    color = Color.Black.copy(alpha = 0.62f),
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      content()
    }
  }
}

@Composable
private fun ViewfinderReticle(modifier: Modifier = Modifier) {
  Canvas(modifier) {
    val inset = 22.dp.toPx()
    val arm = 18.dp.toPx()
    val stroke = 1.5.dp.toPx()
    val bracketColor = Color.White.copy(alpha = 0.28f)
    val tickColor = Color.White.copy(alpha = 0.16f)
    val w = size.width
    val h = size.height

    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
      drawLine(bracketColor, Offset(x, y), Offset(x + dx, y), stroke, StrokeCap.Round)
      drawLine(bracketColor, Offset(x, y), Offset(x, y + dy), stroke, StrokeCap.Round)
    }
    corner(inset, inset, arm, arm)
    corner(w - inset, inset, -arm, arm)
    corner(inset, h - inset, arm, -arm)
    corner(w - inset, h - inset, -arm, -arm)

    val midY = h * 0.5f
    val midX = w * 0.5f
    drawLine(tickColor, Offset(inset, midY), Offset(inset + 10.dp.toPx(), midY), stroke, StrokeCap.Round)
    drawLine(tickColor, Offset(w - inset - 10.dp.toPx(), midY), Offset(w - inset, midY), stroke, StrokeCap.Round)
    drawLine(tickColor, Offset(midX - 8.dp.toPx(), midY), Offset(midX + 8.dp.toPx(), midY), stroke, StrokeCap.Round)
    drawLine(tickColor, Offset(midX, midY - 8.dp.toPx()), Offset(midX, midY + 8.dp.toPx()), stroke, StrokeCap.Round)
  }
}

@Composable
private fun TelemetryDeckCard(dashcam: Dashcam, storage: StorageSummary) {
  val total = dashcam.storageTotalGb.coerceAtLeast(1f)
  val usedFraction = (dashcam.storageUsedGb / total).coerceIn(0f, 1f)
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

  val thermalColor =
    when {
      dashcam.temperatureC >= 52 -> RecRed
      dashcam.temperatureC >= 45 -> instrumentAmber()
      else -> MaterialTheme.colorScheme.onSurface
    }
  val thermalStatus =
    when {
      dashcam.temperatureC >= 52 -> "Paused hot"
      dashcam.temperatureC >= 45 -> "Throttled"
      else -> "Nominal"
    }
  val thermalStatusColor =
    when {
      dashcam.temperatureC >= 52 -> RecRed
      dashcam.temperatureC >= 45 -> instrumentAmber()
      else -> nominalEmerald()
    }
  val batteryColor =
    when {
      dashcam.batteryPercent <= 15 -> RecRed
      dashcam.batteryPercent <= 25 -> instrumentAmber()
      else -> MaterialTheme.colorScheme.onSurface
    }
  val batteryStatus =
    when {
      dashcam.batteryPercent <= 15 -> "Cutoff soon"
      dashcam.batteryPercent <= 25 -> "Low"
      else -> "Protected"
    }
  val freeText =
    if (storage.dashcamFreeBytes >= 0) "${formatBytes(storage.dashcamFreeBytes)} free"
    else "${formatGb((total - dashcam.storageUsedGb).coerceAtLeast(0f))} GB free"

  InstrumentCard {
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
      TelemetryCell("STORAGE", formatGb(dashcam.storageUsedGb), freeText, Modifier.weight(1.2f), unit = "/ ${total.toInt()} GB")
      Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
      TelemetryCell("THERMAL", "${dashcam.temperatureC}°C", thermalStatus, Modifier.weight(0.95f), valueColor = thermalColor, footnoteColor = thermalStatusColor)
      Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
      TelemetryCell("BATTERY", "${dashcam.batteryPercent}%", batteryStatus, Modifier.weight(0.95f), valueColor = batteryColor)
    }
    HorizontalDivider(color = dividerColor)
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SegmentedStorageBar(fraction = usedFraction, height = 6.dp)
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
          "${(usedFraction * 100).roundToInt()}% loop storage used",
          style = MaterialTheme.typography.labelSmall.tnum(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
        )
        Text(
          if (storage.localClips > 0) "${storage.localClips} saved locally" else "Auto-loops oldest",
          style = MaterialTheme.typography.labelSmall.tnum(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
        )
      }
    }
  }
}

@Composable
private fun TelemetryCell(
  label: String,
  value: String,
  footnote: String,
  modifier: Modifier = Modifier,
  unit: String? = null,
  valueColor: Color = MaterialTheme.colorScheme.onSurface,
  footnoteColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  Column(modifier = modifier.padding(horizontal = 12.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      letterSpacing = 0.7.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      softWrap = false,
    )
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
      Text(
        value,
        style = MaterialTheme.typography.titleLarge.tnum(),
        fontWeight = FontWeight.Bold,
        color = valueColor,
        maxLines = 1,
        softWrap = false,
      )
      if (unit != null) {
        Text(
          unit,
          style = MaterialTheme.typography.labelSmall.tnum(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.padding(bottom = 3.dp),
        )
      }
    }
    Text(
      footnote,
      style = MaterialTheme.typography.labelSmall.tnum(),
      color = footnoteColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun OffloadActionCard(storage: StorageSummary, onOffload: () -> Unit) {
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.30f else 0.48f)
  val border = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.42f else 0.30f)

  InstrumentCard(onClick = onOffload, containerColor = container, borderColor = border) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Box(
        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
      ) {
        Icon(DashIcons.Download, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp))
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Download all & clear", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Copies every clip, verifies SHA-256 checksums, then frees dashcam storage.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (storage.freedBytes > 0) {
          Text("${formatBytes(storage.freedBytes)} freed this session", style = MaterialTheme.typography.labelSmall.tnum(), fontWeight = FontWeight.SemiBold, color = nominalEmerald(), maxLines = 1, softWrap = false)
        }
      }
      Box(
        modifier = Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(DashIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
      }
    }
  }
}

@Composable
private fun HealthSummaryCard(dashcam: Dashcam, onOpenSettings: () -> Unit) {
  val healthDot =
    when {
      dashcam.state == RecordingState.Overheated || dashcam.temperatureC >= 52 -> RecRed
      dashcam.temperatureC >= 45 || dashcam.transport == LinkTransport.Offline -> instrumentAmber()
      else -> nominalEmerald()
    }
  val summary =
    when {
      dashcam.state == RecordingState.Overheated -> "Thermal pause active · cools before resuming"
      dashcam.transport == LinkTransport.Offline -> "Dashcam offline · reconnects automatically"
      dashcam.temperatureC >= 45 -> "Thermal step-down · ${dashcam.transport.label}"
      else -> "Encoder & storage nominal · ${dashcam.transport.label}"
    }

  InstrumentCard {
    Row(
      modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(Modifier.size(9.dp).clip(CircleShape).background(healthDot))
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Dashcam health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        Text(summary, style = MaterialTheme.typography.bodySmall.tnum(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      Surface(
        onClick = onOpenSettings,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(DashIcons.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
          Text("Settings", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
      }
    }
  }
}
