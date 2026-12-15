package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.raghavsatyadev.dashlink.editor.CropAspect
import io.github.raghavsatyadev.dashlink.editor.EditSpec
import io.github.raghavsatyadev.dashlink.editor.ExportState
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay

enum class EditTool(val label: String) {
  Trim("Trim"),
  Crop("Crop"),
  Overlay("Shapes"),
  Export("Export"),
}

/** Editor UI state. Times are fractions 0..1 of the original clip; [spec] converts to milliseconds. */
@Stable
class ClipEditorState(durationMs: Long) {
  /** Original clip length; the player corrects it once the file is open. */
  var durationMs by mutableStateOf(durationMs)

  var tool by mutableStateOf(EditTool.Trim)
  var trim by mutableStateOf(0f..1f)
  var aspect by mutableStateOf(CropAspect.Free)
  var freeCrop by mutableStateOf(NormRect.Full)
  var panX by mutableStateOf(0.5f)
  var panY by mutableStateOf(0.5f)

  /** Width / height of the source video, from the player once it knows. */
  var sourceAspect by mutableStateOf(16f / 9f)
  val overlays = mutableStateListOf<TimedOverlay>()
  var selected by mutableStateOf(-1)
  var burnTelemetry by mutableStateOf(false)
  var stripGpsSpeed by mutableStateOf(true)
  var export by mutableStateOf<ExportState>(ExportState.Idle)

  val crop: NormRect
    get() = aspect.ratio?.let { NormRect.forAspect(it, sourceAspect, panX, panY) } ?: freeCrop

  val selectedOverlay: TimedOverlay?
    get() = overlays.getOrNull(selected)

  fun ms(fraction: Float): Long = (fraction.coerceIn(0f, 1f) * durationMs).toLong()

  fun fraction(ms: Long): Float = if (durationMs <= 0) 0f else (ms.toFloat() / durationMs).coerceIn(0f, 1f)

  fun spec(): EditSpec =
    EditSpec(ms(trim.start), ms(trim.endInclusive), crop, overlays.toList(), burnTelemetry, stripGpsSpeed)

  /** Adds a centred shape that shows for the whole trimmed range, and selects it. */
  fun addOverlay(shape: OverlayShape, style: OverlayStyle = OverlayStyle.Highlight) {
    val h = 0.3f
    val w = if (shape == OverlayShape.Rectangle) 0.3f else h / sourceAspect
    val rect = NormRect(0.5f - w / 2, 0.5f - h / 2, 0.5f + w / 2, 0.5f + h / 2)
    overlays += TimedOverlay(shape, style, rect, ms(trim.start), ms(trim.endInclusive))
    selected = overlays.lastIndex
  }

  fun updateSelected(change: (TimedOverlay) -> TimedOverlay) {
    val o = selectedOverlay ?: return
    overlays[selected] = change(o)
  }

  fun removeSelected() {
    if (selected !in overlays.indices) return
    overlays.removeAt(selected)
    selected = -1
  }

  /** Moves the selected shape by a 0..1 delta, kept inside the frame. */
  fun moveSelected(dx: Float, dy: Float) = updateSelected { it.copy(rect = it.rect.movedBy(dx, dy)) }

  /** Resizes the selected shape around its centre; squares and circles stay square in pixels. */
  fun resizeSelected(width: Float, height: Float) =
    updateSelected { o ->
      val h = height.coerceIn(0.05f, 1f)
      val w = if (o.shape == OverlayShape.Rectangle) width.coerceIn(0.05f, 1f) else (h / sourceAspect).coerceAtMost(1f)
      val cx = (o.rect.left + o.rect.right) / 2
      val cy = (o.rect.top + o.rect.bottom) / 2
      o.copy(rect = NormRect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2).movedBy(0f, 0f))
    }

  /** Drags the crop: pans a fixed-aspect crop, or moves the freeform box. */
  fun moveCrop(dx: Float, dy: Float) {
    val c = crop
    if (aspect.ratio == null) {
      freeCrop = c.movedBy(dx, dy)
    } else {
      if (c.width < 1f) panX = (panX + dx / (1f - c.width)).coerceIn(0f, 1f)
      if (c.height < 1f) panY = (panY + dy / (1f - c.height)).coerceIn(0f, 1f)
    }
  }
}

/** Shifts by (dx, dy) without leaving 0..1; the size is kept. */
fun NormRect.movedBy(dx: Float, dy: Float): NormRect {
  val l = (left + dx).coerceIn(0f, (1f - width).coerceAtLeast(0f))
  val t = (top + dy).coerceIn(0f, (1f - height).coerceAtLeast(0f))
  return NormRect(l, t, l + width.coerceAtMost(1f), t + height.coerceAtMost(1f))
}
