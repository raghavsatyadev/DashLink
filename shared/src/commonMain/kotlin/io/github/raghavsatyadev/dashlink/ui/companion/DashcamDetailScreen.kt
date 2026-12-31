package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyIconButton
import io.github.raghavsatyadev.appkit.energy.EnergySegmentedRow
import io.github.raghavsatyadev.appkit.nav3.sharedContainer
import io.github.raghavsatyadev.dashlink.nav.DetailTab
import io.github.raghavsatyadev.dashlink.nav.SettingsSection
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.ClipKind
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashLazyScaffold
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import io.github.raghavsatyadev.dashlink.ui.common.recRedText
import io.github.raghavsatyadev.dashlink.ui.common.tnum

/**
 * Everything the Client can do with one Dashcam; grows out of its Home card.
 * All per-dashcam settings live in the dedicated Dashcam Settings screen opened from the top bar.
 */
@Composable
fun DashcamDetailScreen(
  dashcam: Dashcam,
  clips: List<Clip>,
  tab: DetailTab,
  actions: DashcamDetailActions,
  storage: StorageSummary = StorageSummary(),
  parkRequest: ParkRequestState = ParkRequestState(),
) {
  val eventClips = clips.filter { it.kind != ClipKind.Loop }
  DashLazyScaffold(
    title = dashcam.name,
    subtitle = dashcam.model,
    onBack = actions.onBack,
    actions = {
      EnergyIconButton(onClick = { actions.onSettings(SettingsSection.Recording) }, modifier = Modifier.padding(end = 8.dp)) {
        Icon(DashIcons.Settings, contentDescription = "Dashcam settings")
      }
    },
    modifier =
      Modifier.fillMaxSize()
        .sharedContainer(dashcamContainerKey(dashcam.id), fullScreen = true, backdrop = MaterialTheme.colorScheme.surface),
  ) {
    item(key = "tabs") {
      DetailTabBar(
        selected = tab,
        eventCount = eventClips.size,
        onSelect = actions.onTab,
      )
    }
    when (tab) {
      DetailTab.Overview ->
        item(key = "overview") {
          Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DashcamOverviewTab(
              dashcam = dashcam,
              storage = storage,
              parkRequest = parkRequest,
              onLive = actions.onLive,
              onPark = actions.onPark,
              onOffload = actions.onOffload,
              onOpenSettings = { actions.onSettings(SettingsSection.Recording) },
            )
          }
        }
      DetailTab.Clips -> {
        if (clips.isEmpty()) {
          item(key = "empty-clips") { EmptyClipsCard("No clips recorded yet.") }
        } else {
          items(clips, key = { it.localPath ?: it.id }) { clip ->
            InstrumentCard { ClipRow(clip = clip, onClick = { actions.onClip(clip) }) }
          }
        }
      }
      DetailTab.Events -> {
        if (eventClips.isEmpty()) {
          item(key = "empty-events") { EmptyClipsCard("No locked events or motion clips yet.") }
        } else {
          items(eventClips, key = { it.localPath ?: it.id }) { clip ->
            InstrumentCard { ClipRow(clip = clip, onClick = { actions.onClip(clip) }) }
          }
        }
      }
    }
  }
}

/** The detail screen's callbacks, grouped so the signature stays readable. */
class DashcamDetailActions(
  val onBack: () -> Unit,
  val onTab: (DetailTab) -> Unit,
  val onLive: () -> Unit,
  val onClip: (Clip) -> Unit,
  val onOffload: () -> Unit,
  val onSettings: (SettingsSection) -> Unit,
  /** True parks the dashcam, false resumes full recording. */
  val onPark: (Boolean) -> Unit,
) {
  companion object {
    val None = DashcamDetailActions({}, {}, {}, {}, {}, {}, {})
  }
}

/** Storage telemetry on both ends, shown in the Overview telemetry deck and offload card. */
data class StorageSummary(
  val dashcamFreeBytes: Long = -1,
  val libraryPath: String? = null,
  val libraryFreeBytes: Long = -1,
  val localClips: Int = 0,
  val freedBytes: Long = 0,
  val keepLocked: Boolean = true,
)

/** Crisp 3-tab Borealis segmented pill bar. */
@Composable
private fun DetailTabBar(
  selected: DetailTab,
  eventCount: Int,
  onSelect: (DetailTab) -> Unit,
) {
  val tabs = DetailTab.entries
  EnergySegmentedRow(
    options =
      tabs.map { t ->
        if (t == DetailTab.Events && eventCount > 0) "${t.label} ($eventCount)" else t.label
      },
    selectedIndex = tabs.indexOf(selected).coerceAtLeast(0),
    onSelect = { onSelect(tabs[it]) },
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun EmptyClipsCard(emptyMessage: String) {
  InstrumentCard {
    Column(
      modifier = Modifier.fillMaxWidth().padding(28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        DashIcons.Videocam,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.size(28.dp),
      )
      Text(
        emptyMessage,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ClipRow(clip: Clip, onClick: () -> Unit) {
  val kindColor =
    when (clip.kind) {
      ClipKind.Event -> recRedText()
      ClipKind.Motion -> instrumentAmber()
      ClipKind.Manual -> MaterialTheme.colorScheme.primary
      ClipKind.Loop -> MaterialTheme.colorScheme.onSurfaceVariant
    }
  val meta =
    listOfNotNull(
      clip.startedAt,
      clip.durationSec.takeIf { it > 0 }?.let { "${it}s" },
      "${clip.sizeMb} MB",
    ).joinToString(" · ")

  Row(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier.width(3.dp).height(36.dp).clip(CircleShape).background(kindColor),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          clip.kind.label.uppercase(),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          color = kindColor,
          maxLines = 1,
          softWrap = false,
        )
        if (clip.offloaded) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Icon(DashIcons.Check, contentDescription = null, tint = nominalEmerald(), modifier = Modifier.size(13.dp))
            Text(
              "Saved",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              color = nominalEmerald(),
              maxLines = 1,
              softWrap = false,
            )
          }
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
        meta,
        style = MaterialTheme.typography.bodySmall.tnum(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
      DashIcons.ChevronRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
      modifier = Modifier.size(20.dp),
    )
  }
}

private val sample = SampleData.dashcams[0]
private val sampleStorage = StorageSummary(25L shl 30, "C:\\Users\\me\\DashLink", 120L shl 30, 4, 133L shl 20)

@Preview
@Composable
private fun DetailOverviewLightPreview() =
  DashPreview(dark = false) {
    DashcamDetailScreen(sample, SampleData.clipsFor(sample.id), DetailTab.Overview, DashcamDetailActions.None, sampleStorage)
  }

@Preview
@Composable
private fun DetailOverviewDarkPreview() =
  DashPreview(dark = true) {
    DashcamDetailScreen(sample, SampleData.clipsFor(sample.id), DetailTab.Overview, DashcamDetailActions.None, sampleStorage)
  }

@Preview
@Composable
private fun DetailClipsDarkPreview() =
  DashPreview(dark = true) {
    DashcamDetailScreen(sample, SampleData.clipsFor(sample.id), DetailTab.Clips, DashcamDetailActions.None, sampleStorage)
  }

@Preview
@Composable
private fun DetailEventsLightPreview() =
  DashPreview(dark = false) {
    DashcamDetailScreen(sample, SampleData.clipsFor(sample.id), DetailTab.Events, DashcamDetailActions.None, sampleStorage)
  }

@Preview(fontScale = 2f, widthDp = 360)
@Composable
private fun DetailTabsLargeFontLightPreview() =
  DashPreview(dark = false) {
    DashcamDetailScreen(sample, SampleData.clipsFor(sample.id), DetailTab.Events, DashcamDetailActions.None, sampleStorage)
  }

@Preview(fontScale = 2f, widthDp = 360)
@Composable
private fun DetailTabsLargeFontDarkPreview() =
  DashPreview(dark = true) {
    DashcamDetailScreen(sample, SampleData.clipsFor(sample.id), DetailTab.Overview, DashcamDetailActions.None, sampleStorage)
  }

@Preview
@Composable
private fun DetailOfflineUnknownPreview() =
  DashPreview(dark = true) {
    DashcamDetailScreen(SampleData.offlineDashcam, emptyList(), DetailTab.Overview, DashcamDetailActions.None, StorageSummary())
  }
