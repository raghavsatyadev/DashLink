package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import kotlin.math.roundToLong

private val FaceStyles = listOf(OverlayStyle.Blur, OverlayStyle.Solid)

/** What "Hide faces" can do with the current clip: look, stop looking, delete the download. */
class FaceActions(val find: () -> Unit, val cancel: () -> Unit, val remove: () -> Unit)

/** "10.4 MB", in millions of bytes. */
private fun megabytes(bytes: Long): String = "${(bytes / 100_000.0).roundToLong() / 10.0} MB"

/** Asks before the first download; after that it looks straight away. */
@Composable
internal fun HideFacesButton(state: ClipEditorState, faces: FaceActions?) {
  var asking by remember { mutableStateOf(false) }
  Button(
    onClick = { if (state.faceDownloadBytes > 0) asking = true else faces?.find?.invoke() },
    // A clip's length is unknown until the player opens it: looking then would check nothing.
    enabled = faces != null && !state.findingFaces && state.durationMs > 0,
  ) {
    Text("Hide faces")
  }
  if (asking) {
    AlertDialog(
      onDismissRequest = { asking = false },
      title = { Text("Download face detection?") },
      text = {
        Text(
          "Finding faces needs a one-time download of ${megabytes(state.faceDownloadBytes)} from GitHub. " +
            "Faces are found on this device, and your video isn't uploaded. You can remove the download later."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            asking = false
            faces?.find?.invoke()
          }
        ) {
          Text("Download")
        }
      },
      dismissButton = { TextButton(onClick = { asking = false }) { Text("Not now") } },
    )
  }
}

@Composable
internal fun FaceScanStatus(state: ClipEditorState, faces: FaceActions?) {
  val small = MaterialTheme.typography.bodyMedium
  when (val scan = state.faceScan) {
    FaceScan.Idle ->
      if (faces == null) Text("Faces can't be found automatically here. Add a shape over each face and let it follow.", style = small)
    is FaceScan.Downloading -> Progress("Downloading face detection", scan.progress, faces)
    is FaceScan.Running -> Progress("Looking for faces", scan.progress, faces)
    is FaceScan.Done -> {
      Text(
        if (scan.found == 0) "No faces found. Add a shape over any face you can see."
        else "Check the whole clip: add a shape over any face that was missed.",
        style = small,
      )
      val spec = state.spec()
      if (spec.trimStartMs < scan.fromMs || spec.trimEndMs > scan.toMs) {
        Text(
          "Faces were looked for from ${clock(scan.fromMs)} to ${clock(scan.toMs)} only. Tap Hide faces again.",
          style = small,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
    is FaceScan.Failed -> Text("Couldn't look for faces: ${scan.message}", style = small, color = MaterialTheme.colorScheme.error)
  }
  if (faces != null && !state.findingFaces) {
    if (state.faceRemovalPending) {
      Text("The face detection download will be removed the next time DashLink starts.", style = small)
    } else if (state.faceInstalledBytes > 0) {
      TextButton(onClick = faces.remove) { Text("Remove face detection download (${megabytes(state.faceInstalledBytes)})") }
    }
  }
}

@Composable
private fun Progress(label: String, progress: Float, faces: FaceActions?) {
  Text("$label… ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
  LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
  TextButton(onClick = { faces?.cancel?.invoke() }) { Text("Cancel") }
}

/** One row per found face: hide it or not, and how; above them the same choice for all. */
@Composable
internal fun FaceList(state: ClipEditorState) {
  val faces = state.overlays.indices.filter { state.overlays[it].face != null }
  if (faces.isEmpty()) return
  val common = faces.map { state.overlays[it].style }.distinct().singleOrNull()
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    Text("All faces", style = MaterialTheme.typography.labelLarge)
    FaceStyles.forEach { s -> FilterChip(selected = common == s, onClick = { state.styleFaces(s) }, label = { Text(s.label) }) }
  }
  faces.forEach { i ->
    val face = state.overlays[i]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
      Checkbox(
        checked = face.enabled,
        onCheckedChange = { on -> state.change(i) { it.copy(enabled = on) } },
        modifier = Modifier.semantics { contentDescription = "Hide face ${face.face}" },
      )
      Text("Face ${face.face} · ${clock(face.startMs)} – ${clock(face.endMs)}", style = MaterialTheme.typography.bodyMedium)
      FaceStyles.forEach { s ->
        FilterChip(selected = face.style == s, enabled = face.enabled, onClick = { state.change(i) { it.copy(style = s) } }, label = { Text(s.label) })
      }
    }
  }
}
