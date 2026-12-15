@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.nav3.DefaultCardCorner
import io.github.raghavsatyadev.appkit.nav3.sharedContainer
import io.github.raghavsatyadev.appkit.onboarding.DeviceLinkGraphic
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.appkit.theme.ui.ExpressiveThemeToggleButton
import io.github.raghavsatyadev.dashlink.CompanionPriority
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.ClipKind
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.SegmentedStorageBar
import io.github.raghavsatyadev.dashlink.ui.common.StatusPill
import io.github.raghavsatyadev.dashlink.ui.common.formatGb
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import io.github.raghavsatyadev.dashlink.ui.common.tnum

/** Shared-element key: a dashcam card grows into its detail screen. */
fun dashcamContainerKey(id: String) = "dashcam-card-$id"

/**
 * De-convoluted Companion Home: focuses on the primary paired Dashcam Live Status Hero Card with
 * ONE priority-tailored CTA ("Open Live View" / "Sync Clips", or "Pair Dashcam" when unpaired)
 * plus a compact latest-clips strip.
 */
@Composable
fun HomeScreen(
  dashcams: List<Dashcam>,
  latestClips: List<Clip> = emptyList(),
  priority: CompanionPriority = CompanionPriority.LiveView,
  theme: AppThemeMode = AppThemeMode.DARK,
  onTheme: (AppThemeMode) -> Unit = {},
  onOpen: (Dashcam) -> Unit,
  onLive: (Dashcam) -> Unit,
  onSync: (Dashcam) -> Unit = onOpen,
  onClip: (Clip) -> Unit = {},
  onAllClips: (Dashcam) -> Unit = onOpen,
  onAdd: () -> Unit,
  onTrySample: (() -> Unit)? = null,
  onSettings: () -> Unit,
) {
  DashScaffold(
    title = "DashLink",
    onBack = null,
    actions = {
      ExpressiveThemeToggleButton(mode = theme, onModeChange = onTheme)
      IconButton(onClick = onSettings) { Icon(DashIcons.Settings, contentDescription = "Settings") }
    },
  ) {
    val primary = dashcams.firstOrNull()
    if (primary == null) {
      UnpairedHeroCard(onAdd = onAdd, onTrySample = onTrySample)
    } else {
      PrimaryDashcamHeroCard(
        dashcam = primary,
        priority = priority,
        onOpen = { onOpen(primary) },
        onLive = { onLive(primary) },
        onSync = { onSync(primary) },
      )
      if (latestClips.isNotEmpty()) {
        LatestClipsStrip(
          clips = latestClips.take(6),
          onClip = onClip,
          onAllClips = { onAllClips(primary) },
        )
      }
      val others = dashcams.drop(1)
      if (others.isNotEmpty()) {
        Text(
          "Other paired dashcams",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(top = 4.dp),
        )
        others.forEach { cam ->
          SecondaryDashcamRow(dashcam = cam, onOpen = { onOpen(cam) })
        }
      }
      OutlinedButton(
        onClick = onAdd,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      ) {
        Icon(DashIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Pair another dashcam")
      }
    }
  }
}

@Composable
private fun UnpairedHeroCard(onAdd: () -> Unit, onTrySample: (() -> Unit)?) {
  InstrumentCard(shape = RoundedCornerShape(DefaultCardCorner)) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      DeviceLinkGraphic(Modifier.fillMaxWidth().height(132.dp))
      Text(
        "Pair your windshield dashcam",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
      )
      Text(
        "Connect an old phone once via QR. After that it reconnects automatically over Wi-Fi or BLE.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Button(
        onClick = onAdd,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().height(52.dp),
      ) {
        Icon(DashIcons.Add, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Pair Dashcam", style = MaterialTheme.typography.titleSmall)
      }
      if (onTrySample != null) {
        TextButton(onClick = onTrySample, shapes = ButtonDefaults.shapes()) {
          Text("Explore with sample dashcams")
        }
      }
    }
  }
}

@Composable
private fun PrimaryDashcamHeroCard(
  dashcam: Dashcam,
  priority: CompanionPriority,
  onOpen: () -> Unit,
  onLive: () -> Unit,
  onSync: () -> Unit,
) {
  val stateDot = stateDotColor(dashcam.state)
  val total = dashcam.storageTotalGb.coerceAtLeast(1f)
  val usedFraction = (dashcam.storageUsedGb / total).coerceIn(0f, 1f)
  val primaryIsLive = priority == CompanionPriority.LiveView

  InstrumentCard(
    onClick = onOpen,
    shape = RoundedCornerShape(DefaultCardCorner),
    modifier = Modifier.sharedContainer(dashcamContainerKey(dashcam.id)),
  ) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(stateDot))
            Text(
              dashcam.name,
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            "${dashcam.state.label} · ${dashcam.model}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(Modifier.width(8.dp))
        StatusPill(dashcam.transport.label)
      }

      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SegmentedStorageBar(fraction = usedFraction, height = 6.dp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(
            "${formatGb(dashcam.storageUsedGb)} / ${total.toInt()} GB",
            style = MaterialTheme.typography.labelMedium.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            "${dashcam.temperatureC}°C · ${dashcam.batteryPercent}% · ${dashcam.lastSeen}",
            style = MaterialTheme.typography.labelMedium.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Button(
        onClick = if (primaryIsLive) onLive else onSync,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().height(52.dp),
      ) {
        Icon(
          imageVector = if (primaryIsLive) DashIcons.Play else DashIcons.Download,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = if (primaryIsLive) "Open Live View" else "Sync Clips",
          style = MaterialTheme.typography.titleSmall,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = if (primaryIsLive) onSync else onLive,
          shapes = ButtonDefaults.shapes(),
          modifier = Modifier.weight(1f),
        ) {
          Text(if (primaryIsLive) "Sync Clips" else "Live View", maxLines = 1, softWrap = false)
        }
        OutlinedButton(
          onClick = onOpen,
          shapes = ButtonDefaults.shapes(),
          modifier = Modifier.weight(1f),
        ) {
          Text("Details & Config", maxLines = 1, softWrap = false)
        }
      }
    }
  }
}

@Composable
private fun LatestClipsStrip(clips: List<Clip>, onClip: (Clip) -> Unit, onAllClips: () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        "Latest clips",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      TextButton(onClick = onAllClips, shapes = ButtonDefaults.shapes()) {
        Text("All clips")
      }
    }
    LazyRow(
      contentPadding = PaddingValues(end = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(clips, key = { it.id }) { clip ->
        LatestClipCard(clip = clip, onClick = { onClip(clip) })
      }
    }
  }
}

@Composable
private fun LatestClipCard(clip: Clip, onClick: () -> Unit) {
  val badgeColor =
    when (clip.kind) {
      ClipKind.Event -> RecRed
      ClipKind.Motion -> instrumentAmber()
      ClipKind.Manual -> MaterialTheme.colorScheme.primary
      ClipKind.Loop -> MaterialTheme.colorScheme.onSurfaceVariant
    }
  InstrumentCard(onClick = onClick, modifier = Modifier.width(176.dp)) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = badgeColor.copy(alpha = 0.14f),
        ) {
          Text(
            clip.kind.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
          )
        }
        if (clip.offloaded) {
          Icon(
            DashIcons.Check,
            contentDescription = "Downloaded",
            tint = nominalEmerald(),
            modifier = Modifier.size(16.dp),
          )
        }
      }
      Text(
        clip.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        "${clip.startedAt} · ${clip.sizeMb} MB",
        style = MaterialTheme.typography.labelSmall.tnum(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun SecondaryDashcamRow(dashcam: Dashcam, onOpen: () -> Unit) {
  InstrumentCard(
    onClick = onOpen,
    modifier = Modifier.sharedContainer(dashcamContainerKey(dashcam.id)),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(Modifier.size(9.dp).clip(CircleShape).background(stateDotColor(dashcam.state)))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(dashcam.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
          "${dashcam.state.label} · ${dashcam.transport.label}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        DashIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun stateDotColor(state: RecordingState): Color =
  when (state) {
    RecordingState.Recording -> RecRed
    RecordingState.Parked,
    RecordingState.Overheated -> instrumentAmber()
    RecordingState.Paused -> MaterialTheme.colorScheme.outline
  }

@Preview
@Composable
private fun HomeLightPreview() =
  DashPreview(dark = false) {
    HomeScreen(
      dashcams = SampleData.dashcams,
      latestClips = SampleData.clips,
      priority = CompanionPriority.LiveView,
      theme = AppThemeMode.LIGHT,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }

@Preview
@Composable
private fun HomeDarkPreview() =
  DashPreview(dark = true) {
    HomeScreen(
      dashcams = SampleData.dashcams,
      latestClips = SampleData.clips,
      priority = CompanionPriority.AutoOffload,
      theme = AppThemeMode.DARK,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }

@Preview
@Composable
private fun HomeEmptyPreview() =
  DashPreview(dark = true) {
    HomeScreen(
      dashcams = emptyList(),
      theme = AppThemeMode.DARK,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onTrySample = {},
      onSettings = {},
    )
  }
