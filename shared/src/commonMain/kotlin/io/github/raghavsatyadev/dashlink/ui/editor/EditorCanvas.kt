package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay

/**
 * Draws the crop box and shapes over the video (letterbox-aware) and lets a drag move the crop
 * (Crop tool) or the selected shape (Shapes tool). [positionMs] is the playhead on the original clip.
 */
@Composable
fun EditorCanvas(state: ClipEditorState, positionMs: Long, modifier: Modifier = Modifier) {
  val accent = MaterialTheme.colorScheme.primary
  Canvas(
    modifier.fillMaxSize().pointerInput(state) {
      detectDragGestures { change, drag ->
        change.consume()
        val video = videoRect(Size(size.width.toFloat(), size.height.toFloat()), state.sourceAspect)
        val dx = drag.x / video.width
        val dy = drag.y / video.height
        when (state.tool) {
          EditTool.Crop -> state.moveCrop(dx, dy)
          EditTool.Overlay -> state.moveSelected(dx, dy)
          else -> Unit
        }
      }
    }
  ) {
    val video = videoRect(size, state.sourceAspect)
    val crop = video.place(state.crop)
    if (state.crop != NormRect.Full) {
      dimOutside(video, crop)
      drawRect(Color.White.copy(alpha = 0.9f), crop.topLeft, crop.size, style = Stroke(2.dp.toPx()))
    }
    state.overlays.forEachIndexed { i, o ->
      val active = positionMs in o.startMs..o.endMs
      drawOverlay(video.place(o.rect), o, accent, active, selected = i == state.selected)
    }
  }
}

/** Where a [sourceAspect] video sits inside [box] with ContentScale.Fit. */
fun videoRect(box: Size, sourceAspect: Float): Rect {
  val boxAspect = box.width / box.height
  val (w, h) = if (sourceAspect >= boxAspect) box.width to box.width / sourceAspect else box.height * sourceAspect to box.height
  val left = (box.width - w) / 2
  val top = (box.height - h) / 2
  return Rect(left, top, left + w, top + h)
}

private fun Rect.place(r: NormRect) =
  Rect(left + r.left * width, top + r.top * height, left + r.right * width, top + r.bottom * height)

private fun DrawScope.dimOutside(video: Rect, crop: Rect) {
  val dim = Color.Black.copy(alpha = 0.55f)
  drawRect(dim, video.topLeft, Size(video.width, crop.top - video.top))
  drawRect(dim, Offset(video.left, crop.bottom), Size(video.width, video.bottom - crop.bottom))
  drawRect(dim, Offset(video.left, crop.top), Size(crop.left - video.left, crop.height))
  drawRect(dim, Offset(crop.right, crop.top), Size(video.right - crop.right, crop.height))
}

private fun DrawScope.drawOverlay(r: Rect, o: TimedOverlay, accent: Color, active: Boolean, selected: Boolean) {
  val alpha = if (active) 1f else 0.35f
  val circle = o.shape == OverlayShape.Circle
  when (o.style) {
    OverlayStyle.Highlight -> {
      val stroke = Stroke(4.dp.toPx())
      if (circle) drawOval(accent.copy(alpha = alpha), r.topLeft, r.size, style = stroke)
      else drawRect(accent.copy(alpha = alpha), r.topLeft, r.size, style = stroke)
    }
    OverlayStyle.Blur, OverlayStyle.Solid -> {
      val fill = if (o.style == OverlayStyle.Solid) Color.Black.copy(alpha = alpha) else Color.Gray.copy(alpha = 0.75f * alpha)
      if (circle) drawOval(fill, r.topLeft, r.size) else drawRect(fill, r.topLeft, r.size)
    }
  }
  if (selected) {
    val dashed = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
    drawRect(Color.White, r.topLeft, r.size, style = dashed)
  }
}
