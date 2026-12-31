package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.nucleusframework.mediaplayer.VideoPlayerState
import io.github.raghavsatyadev.appkit.energy.EnergyChip
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.dashlink.editor.CropAspect
import io.github.raghavsatyadev.dashlink.editor.ExportState
import io.github.raghavsatyadev.dashlink.editor.FaceFrame
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.companion.ClipSurface
import io.github.raghavsatyadev.dashlink.ui.companion.PlayerControls
import io.github.raghavsatyadev.dashlink.ui.companion.rememberClipPlayer

/** Stateful editor: plays the original read-only and hands [onSaveCopy] the edit to render. */
@Composable
fun ClipEditorRoute(
  clip: Clip,
  state: ClipEditorState,
  unavailableReason: String?,
  onSaveCopy: () -> Unit,
  onBack: () -> Unit,
  faces: FaceActions? = null,
) {
  val player = rememberClipPlayer(clip.localPath)
  LaunchedEffect(player?.aspectRatio, player?.duration) {
    player?.aspectRatio?.takeIf { it > 0f }?.let { state.sourceAspect = it }
    player?.duration?.takeIf { it > 0.0 }?.let { state.durationMs = (it * 1000).toLong() }
  }
  ClipEditorScreen(clip, state, player, unavailableReason, onSaveCopy, onBack, faces)
}

@Composable
fun ClipEditorScreen(
  clip: Clip,
  state: ClipEditorState,
  player: VideoPlayerState?,
  unavailableReason: String?,
  onSaveCopy: () -> Unit,
  onBack: () -> Unit,
  faces: FaceActions? = null,
) {
  val positionMs = player?.let { state.ms(it.sliderPos / 1000f) } ?: state.ms(state.trim.start)
  // Saving while faces are still being looked for would leave them in the copy.
  val busy = state.export is ExportState.Running || state.findingFaces
  DashScaffold(
    title = "Edit a copy",
    subtitle = clip.title,
    onBack = onBack,
    bottomBar = { ActionBar("Save as new copy", onSaveCopy, primaryEnabled = !busy && unavailableReason == null && state.durationMs > 0) },
  ) {
    val video = rememberGraphicsLayer()
    ClipSurface(player, clip.localPath, "Original clip (read-only)", capture = video) { EditorCanvas(state, positionMs, video.takeIf { player != null }) }
    PlayerControls(player, state.trim.start) {
      val maxStart = (state.trim.endInclusive - 0.02f).coerceAtLeast(0f)
      state.trim = it.coerceIn(0f, maxStart)..state.trim.endInclusive
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      EditTool.entries.forEach { EnergyChip(selected = state.tool == it, onClick = { state.tool = it }) { Text(it.label) } }
    }
    unavailableReason?.let { UnavailableBanner(it) }
    when (state.tool) {
      EditTool.Trim -> TrimPanel(state)
      EditTool.Crop -> CropPanel(state)
      EditTool.Overlay -> OverlayPanel(state, positionMs, faces)
      EditTool.Export -> ExportPanel(state, clip.srtPath != null)
    }
  }
}

/** Why "Save as new copy" is disabled. */
@Composable
private fun UnavailableBanner(reason: String) {
  GlassPanel(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    hue = EnergyHue.Coral,
    glow = { 0.40f },
  ) {
    Text(reason, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
  }
}

@Composable
private fun previewState(tool: EditTool, edit: ClipEditorState.() -> Unit = {}) =
  remember { ClipEditorState(60_000).apply { this.tool = tool; trim = 0.1f..0.8f; edit() } }

@Preview
@Composable
private fun EditorTrimLightPreview() =
  DashPreview(dark = false) { ClipEditorScreen(SampleData.clips[1], previewState(EditTool.Trim), null, null, {}, {}) }

@Preview
@Composable
private fun EditorCropDarkPreview() =
  DashPreview(dark = true) {
    ClipEditorScreen(SampleData.clips[1], previewState(EditTool.Crop) { aspect = CropAspect.Tall }, null, null, {}, {})
  }

@Preview
@Composable
private fun EditorShapesDarkPreview() =
  DashPreview(dark = true) {
    val state =
      previewState(EditTool.Overlay) {
        addOverlay(OverlayShape.Circle, OverlayStyle.Blur)
        addOverlay(OverlayShape.Rectangle)
        freeCrop = NormRect(0.05f, 0.1f, 0.95f, 0.9f)
      }
    ClipEditorScreen(SampleData.clips[1], state, null, null, {}, {})
  }

@Preview
@Composable
private fun EditorFacesLightPreview() =
  DashPreview(dark = false) {
    val state =
      previewState(EditTool.Overlay) {
        val face = NormRect(0.3f, 0.3f, 0.4f, 0.5f)
        showFaces(listOf(FaceFrame(8_000, listOf(face, face.movedBy(0.3f, 0f)))), 6_000, 48_000)
        change(1) { it.copy(style = OverlayStyle.Solid, enabled = false) }
      }
    ClipEditorScreen(SampleData.clips[1], state, null, null, {}, {}, faces = FaceActions({}, {}, {}))
  }

@Preview
@Composable
private fun EditorFaceDownloadDarkPreview() =
  DashPreview(dark = true) {
    val state = previewState(EditTool.Overlay) { faceScan = FaceScan.Downloading(0.35f) }
    ClipEditorScreen(SampleData.clips[1], state, null, null, {}, {}, faces = FaceActions({}, {}, {}))
  }

@Preview
@Composable
private fun EditorFollowDarkPreview() =
  DashPreview(dark = true) {
    val state =
      previewState(EditTool.Overlay) {
        addOverlay(OverlayShape.Rectangle, OverlayStyle.Solid)
        addFollowPoint(6_000)
      }
    ClipEditorScreen(SampleData.clips[1], state, null, null, {}, {})
  }

@Preview
@Composable
private fun EditorExportLightPreview() =
  DashPreview(dark = false) {
    val state = previewState(EditTool.Export) { export = ExportState.Running(0.42f) }
    ClipEditorScreen(SampleData.clips[1].copy(srtPath = "seg.srt"), state, null, "ffmpeg isn't on PATH. Install it to export on this PC.", {}, {})
  }
