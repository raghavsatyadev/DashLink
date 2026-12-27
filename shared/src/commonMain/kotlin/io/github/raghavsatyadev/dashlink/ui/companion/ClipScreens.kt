@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.nucleusframework.mediaplayer.VideoPlayerState
import io.github.raghavsatyadev.dashlink.editor.EVIDENCE_NOTICE
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.SectionHeader

/** Stateful player: Nucleus Media Player for an offloaded or edited `.mp4`, a placeholder otherwise. */
@Composable
fun ClipPlayerRoute(
  clip: Clip,
  showTelemetry: Boolean,
  onTelemetry: (Boolean) -> Unit,
  position: Float,
  onSeek: (Float) -> Unit,
  onEdit: () -> Unit,
  onBack: () -> Unit,
) {
  val player = rememberClipPlayer(clip.localPath)
  TelemetrySubtitles(player, clip.srtPath, showTelemetry)
  ClipPlayerScreen(clip, player, showTelemetry, onTelemetry, position, onSeek, onEdit, onBack)
}

@Composable
fun ClipPlayerScreen(
  clip: Clip,
  player: VideoPlayerState?,
  showTelemetry: Boolean,
  onTelemetry: (Boolean) -> Unit,
  position: Float,
  onSeek: (Float) -> Unit,
  onEdit: () -> Unit,
  onBack: () -> Unit,
) {
  DashScaffold(
    title = clip.title,
    subtitle = "${clip.startedAt} · ${clip.kind.label}",
    onBack = onBack,
    bottomBar = { ActionBar("Edit a copy", onEdit, primaryEnabled = clip.localPath != null || player == null) },
  ) {
    ClipSurface(player, clip.localPath, if (clip.localPath == null) "Download this clip to play it" else "Nucleus Media Player") {
      if (player == null && clip.localPath != null) Icon(DashIcons.Play, contentDescription = null, modifier = Modifier.align(Alignment.Center).padding(top = 48.dp))
    }
    PlayerControls(player, position, onSeek)
    ListItem(
      leadingContent = { Icon(DashIcons.Subtitles, contentDescription = null) },
      headlineContent = { Text("Telemetry subtitles") },
      supportingContent = { Text(if (clip.srtPath != null) "Time, speed and GPS from the .srt file" else "No telemetry file for this clip") },
      trailingContent = { Switch(checked = showTelemetry && clip.srtPath != null, onCheckedChange = null, enabled = clip.srtPath != null) },
      modifier =
        Modifier.toggleable(value = showTelemetry, enabled = clip.srtPath != null, role = Role.Switch, onValueChange = onTelemetry),
    )
    SectionHeader("Evidence")
    Text("SHA-256 ${clip.sha256.ifBlank { "not recorded" }}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    Text("${clip.sizeMb} MB · ${clip.lens.label} camera", style = MaterialTheme.typography.bodyMedium)
  }
}

@Preview
@Composable
private fun ClipPlayerLightPreview() =
  DashPreview(dark = false) { ClipPlayerScreen(SampleData.clips[1], null, false, {}, 0.3f, {}, {}, {}) }

@Preview
@Composable
private fun ClipPlayerDarkPreview() =
  DashPreview(dark = true) {
    ClipPlayerScreen(SampleData.clips[1].copy(srtPath = "seg-0411.srt"), null, true, {}, 0.3f, {}, {}, {})
  }

/** Shown in the editor and on export: originals and their SHA-256 are never touched. */
@Composable
fun EvidenceBanner() {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.tertiaryContainer,
    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Icon(DashIcons.Shield, contentDescription = null)
      Text(EVIDENCE_NOTICE, style = MaterialTheme.typography.bodyMedium)
    }
  }
}
