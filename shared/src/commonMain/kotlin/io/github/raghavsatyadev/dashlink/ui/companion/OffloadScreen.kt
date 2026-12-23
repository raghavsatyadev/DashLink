@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.components.CelebrationKind
import io.github.raghavsatyadev.appkit.components.CelebrationOverlay
import io.github.raghavsatyadev.dashlink.offload.OffloadEntry
import io.github.raghavsatyadev.dashlink.offload.OffloadState
import io.github.raghavsatyadev.dashlink.offload.OffloadStatus
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard

/** Download All & Clear: resumable, checksum-verified, and only then deleted on the Dashcam. */
@Composable
fun OffloadQueueScreen(
  state: OffloadState,
  keepLocked: Boolean,
  onKeepLocked: (Boolean) -> Unit,
  onStartAll: () -> Unit,
  onPause: () -> Unit,
  onBack: () -> Unit,
  dashcamName: String? = null,
) {
  var origin by remember { mutableStateOf(Offset.Zero) }
  val progressSubtitle =
    if (state.entries.isEmpty()) null else "${state.done} of ${state.entries.size} saved · ${formatBytes(state.freedBytes)} freed"
  val subtitle = listOfNotNull(dashcamName, progressSubtitle).joinToString(" · ").ifBlank { null }
  Box(Modifier.fillMaxSize().onSizeChanged { origin = Offset(it.width / 2f, it.height / 3f) }) {
    DashScaffold(
      title = "Download all & clear",
      subtitle = subtitle,
      onBack = onBack,
      bottomBar = {
        if (state.running) ActionBar("Pause", onPause) else ActionBar(if (state.entries.isEmpty()) "Download all" else "Resume", onStartAll)
      },
    ) {
      KeepLockedToggle(keepLocked, onKeepLocked)
      state.message?.let { InfoCard("Status", it) }
      if (state.entries.isEmpty() && !state.running) {
        HeroText("Ready when you are", "Copies every clip, checks its SHA-256, then frees space on the Dashcam.")
      }
      state.entries.forEach { OffloadRow(it) }
    }
    CelebrationOverlay(
      trigger = state.celebrations,
      kind = CelebrationKind.Burst,
      label = "${formatBytes(state.freedBytes)} freed",
      origin = origin,
    )
  }
}

/** "Keep locked clips on dashcam" (default) vs "Also move & clear locked clips". */
@Composable
fun KeepLockedToggle(keepLocked: Boolean, onKeepLocked: (Boolean) -> Unit) {
  ListItem(
    headlineContent = { Text(if (keepLocked) "Keep locked clips on dashcam" else "Also move & clear locked clips") },
    supportingContent = {
      Text(
        if (keepLocked) "Locked events are copied here too, but stay on the Dashcam."
        else "Locked events are copied, verified, then cleared like every other clip."
      )
    },
    trailingContent = { Switch(checked = keepLocked, onCheckedChange = null) },
    modifier = Modifier.toggleable(value = keepLocked, role = Role.Switch, onValueChange = onKeepLocked),
  )
}

@Composable
private fun OffloadRow(entry: OffloadEntry) {
  val seg = entry.segment
  ListItem(
    overlineContent = { Text(if (seg.locked) "Locked ${seg.category.lowercase()}" else seg.category.lowercase().replaceFirstChar { it.uppercase() }) },
    headlineContent = { Text(seg.id) },
    supportingContent = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(statusText(entry))
        if (entry.status == OffloadStatus.Downloading || entry.status == OffloadStatus.Queued) {
          LinearWavyProgressIndicator(progress = { entry.progress }, modifier = Modifier.fillMaxWidth())
        }
      }
    },
    trailingContent = {
      if (entry.status in setOf(OffloadStatus.Verified, OffloadStatus.Cleared, OffloadStatus.KeptOnDashcam)) {
        Text("✓", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
      }
    },
  )
}

private fun statusText(e: OffloadEntry): String =
  when (e.status) {
    OffloadStatus.Queued -> "Waiting · ${formatBytes(e.segment.sizeBytes)}"
    OffloadStatus.Downloading -> "${(e.progress * 100).toInt()}% of ${formatBytes(e.segment.sizeBytes)}"
    OffloadStatus.Verified -> "Verified · clearing on the Dashcam"
    OffloadStatus.Cleared -> "Verified and cleared on the Dashcam"
    OffloadStatus.KeptOnDashcam ->
      if (e.segment.sha256Hex.isBlank()) "Saved · kept on the Dashcam (no checksum to verify)" else "Verified · kept on the Dashcam (locked)"
    OffloadStatus.Failed -> "Couldn't finish: ${e.error ?: "link dropped"} · resumes next time"
  }

fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1L shl 30 -> "${(bytes * 10 / (1L shl 30)) / 10.0} GB"
    bytes >= 1L shl 20 -> "${bytes / (1L shl 20)} MB"
    bytes >= 1L shl 10 -> "${bytes / (1L shl 10)} KB"
    else -> "$bytes B"
  }

@Preview
@Composable
private fun OffloadLightPreview() = DashPreview(dark = false) { OffloadQueueScreen(SampleData.offloadState, true, {}, {}, {}, {}) }

@Preview
@Composable
private fun OffloadDarkPreview() =
  DashPreview(dark = true) { OffloadQueueScreen(SampleData.offloadState.copy(running = false), false, {}, {}, {}, {}) }

@Preview
@Composable
private fun OffloadEmptyPreview() = DashPreview(dark = true) { OffloadQueueScreen(OffloadState(), true, {}, {}, {}, {}) }
