package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.DashcamLinkState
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
import io.github.raghavsatyadev.dashlink.ui.common.recRedText
import io.github.raghavsatyadev.dashlink.ui.common.tnum
import kotlin.math.roundToInt

/** Overview cockpit: Hero Live Viewfinder, 3-column Telemetry Deck, Verified Offload, Health strip. */
@Composable
internal fun DashcamOverviewTab(
  dashcam: Dashcam,
  storage: StorageSummary,
  parkRequest: ParkRequestState,
  onLive: () -> Unit,
  onPark: (Boolean) -> Unit,
  onOffload: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  HeroViewfinderCard(dashcam = dashcam, onLive = onLive)
  dashcam.parked?.let { ParkControlCard(parked = it, stateLabel = dashcam.stateLabel, request = parkRequest, onPark = onPark) }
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
      RecordingState.Paused,
      null -> Color(0xFF94A3B8)
    }
  val badgeText =
    when (dashcam.state) {
      RecordingState.Recording -> "REC"
      RecordingState.Parked -> "PARKED"
      RecordingState.Paused -> "PAUSED"
      RecordingState.Overheated -> "COOLING"
      null -> if (dashcam.link == DashcamLinkState.Connecting) "CONNECTING" else "OFFLINE"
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
      val isRecording = dashcam.state == RecordingState.Recording
      ViewfinderReticle(recording = isRecording, modifier = Modifier.fillMaxSize())

      Row(
        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ViewfinderBadge {
          val pulseAlpha =
            if (isRecording && animationsEnabled()) {
              rememberInfiniteTransition(label = "recDot")
                .animateFloat(
                  initialValue = 0.35f,
                  targetValue = 1f,
                  animationSpec = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                  label = "recDotAlpha",
                )
                .value
            } else 1f
          Box(Modifier.size(8.dp).clip(CircleShape).background(badgeDot.copy(alpha = pulseAlpha)))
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
        modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            lensCaption,
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelSmall.tnum(),
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            dashcam.lastSeen?.let { "Seen $it" } ?: dashcam.link.label,
            color = Color.White.copy(alpha = 0.56f),
            style = MaterialTheme.typography.labelSmall.tnum(),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
private fun TelemetryDeckCard(dashcam: Dashcam, storage: StorageSummary) {
  val total = dashcam.storageTotalGb?.takeIf { it > 0f }
  val used = dashcam.storageUsedGb
  val usedFraction = if (total != null && used != null) (used / total).coerceIn(0f, 1f) else 0f
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

  val temp = dashcam.temperatureC
  val thermalColor =
    when {
      temp == null -> MaterialTheme.colorScheme.onSurfaceVariant
      temp >= 52 -> recRedText()
      temp >= 45 -> instrumentAmber()
      else -> MaterialTheme.colorScheme.onSurface
    }
  val thermalStatus =
    when {
      temp == null -> "Unknown"
      temp >= 52 -> "Paused hot"
      temp >= 45 -> "Throttled"
      else -> "Nominal"
    }
  val thermalStatusColor =
    when {
      temp == null -> MaterialTheme.colorScheme.onSurfaceVariant
      temp >= 52 -> recRedText()
      temp >= 45 -> instrumentAmber()
      else -> nominalEmerald()
    }
  val battery = dashcam.batteryPercent
  val batteryColor =
    when {
      battery == null -> MaterialTheme.colorScheme.onSurfaceVariant
      battery <= 15 -> recRedText()
      battery <= 25 -> instrumentAmber()
      else -> MaterialTheme.colorScheme.onSurface
    }
  val batteryStatus =
    when {
      battery == null -> "Unknown"
      battery <= 15 -> "Cutoff soon"
      battery <= 25 -> "Low"
      else -> "Protected"
    }
  val freeText =
    when {
      storage.dashcamFreeBytes >= 0 -> "${formatBytes(storage.dashcamFreeBytes)} free"
      total != null && used != null -> "${formatGb((total - used).coerceAtLeast(0f))} GB free"
      else -> "Unknown"
    }

  InstrumentCard {
    val storageCell: @Composable (Modifier) -> Unit = {
      val value = if (used != null && total != null) formatGb(used) else "—"
      val unit = total?.let { "/ ${it.toInt()} GB" }
      TelemetryCell("STORAGE", value, freeText, it, unit = unit)
    }
    val thermalCell: @Composable (Modifier) -> Unit = {
      val a11y = temp?.let { "Temperature $it degrees, $thermalStatus" } ?: "Temperature unknown"
      TelemetryCell(
        "THERMAL",
        temp?.let { "${it}°C" } ?: "—",
        thermalStatus,
        it.semantics(mergeDescendants = true) { contentDescription = a11y },
        valueColor = thermalColor,
        footnoteColor = thermalStatusColor,
      )
    }
    val batteryCell: @Composable (Modifier) -> Unit = {
      val a11y = battery?.let { "Battery $it percent, $batteryStatus" } ?: "Battery unknown"
      TelemetryCell(
        "BATTERY",
        battery?.let { "${it}%" } ?: "—",
        batteryStatus,
        it.semantics(mergeDescendants = true) { contentDescription = a11y },
        valueColor = batteryColor,
      )
    }
    // Three columns are too narrow for large text, so storage gets its own row there.
    val largeText = LocalDensity.current.fontScale > 1.3f
    if (largeText) {
      storageCell(Modifier.fillMaxWidth())
      HorizontalDivider(color = dividerColor)
    }
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
      if (!largeText) {
        storageCell(Modifier.weight(1.2f))
        Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
      }
      thermalCell(Modifier.weight(0.95f))
      Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
      batteryCell(Modifier.weight(0.95f))
    }
    HorizontalDivider(color = dividerColor)
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SegmentedStorageBar(fraction = usedFraction, height = 6.dp)
      FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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
        Text("Download all & clear", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Copies every clip, verifies SHA-256 checksums, then frees dashcam storage.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (storage.freedBytes > 0) {
          Text("${formatBytes(storage.freedBytes)} freed this session", style = MaterialTheme.typography.labelSmall.tnum(), fontWeight = FontWeight.SemiBold, color = nominalEmerald())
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
  val temp = dashcam.temperatureC
  val healthDot =
    when {
      dashcam.state == RecordingState.Overheated || (temp != null && temp >= 52) -> RecRed
      (temp != null && temp >= 45) || dashcam.transport == LinkTransport.Offline -> instrumentAmber()
      else -> nominalEmerald()
    }
  val summary =
    when {
      dashcam.state == RecordingState.Overheated -> "Thermal pause active · cools before resuming"
      dashcam.transport == LinkTransport.Offline -> "Dashcam offline · reconnects automatically"
      temp != null && temp >= 45 -> "Thermal step-down · ${dashcam.transport.label}"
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
        Text(summary, style = MaterialTheme.typography.bodySmall.tnum(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
