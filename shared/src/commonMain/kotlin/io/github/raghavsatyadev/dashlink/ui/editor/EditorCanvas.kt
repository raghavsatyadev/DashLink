package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.PrivacyBlur
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay
import kotlin.math.ceil

/**
 * Draws the crop box and shapes over the video (letterbox-aware) and lets a drag move the crop
 * (Crop tool) or the selected shape (Shapes tool). [positionMs] is the playhead on the original clip.
 * Blur shapes redraw [videoLayer] (the recorded player picture, same bounds) blurred; without it, or
 * where blur effects don't run (before Android 12), they are opaque grey so they still read as hidden.
 */
@Composable
fun EditorCanvas(state: ClipEditorState, positionMs: Long, videoLayer: GraphicsLayer? = null, modifier: Modifier = Modifier) {
  val accent = MaterialTheme.colorScheme.primary
  val blurLayers = List(state.overlays.size) { rememberGraphicsLayer() }
  val playhead by rememberUpdatedState(positionMs)
  Canvas(
    modifier.fillMaxSize().pointerInput(state) {
      detectDragGestures { change, drag ->
        change.consume()
        val video = videoRect(Size(size.width.toFloat(), size.height.toFloat()), state.sourceAspect)
        val dx = drag.x / video.width
        val dy = drag.y / video.height
        when (state.tool) {
          EditTool.Crop -> state.moveCrop(dx, dy)
          EditTool.Overlay -> state.moveSelected(dx, dy, playhead)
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
      val selected = i == state.selected
      // Found faces are many: draw each only while it is on screen.
      if (o.face != null && !active && !selected) return@forEachIndexed
      val r = video.place(o.rectAt(positionMs))
      if (!o.enabled) {
        drawDashed(r, Color.White.copy(alpha = 0.6f))
        return@forEachIndexed
      }
      if (o.style == OverlayStyle.Blur && active) drawPrivacyBlur(r, o.shape, video, videoLayer, blurLayers[i])
      drawOverlay(r, o, accent, active, selected)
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

/** Opaque grey first (the player may have no picture to blur yet), then the blurred video over it. */
private fun DrawScope.drawPrivacyBlur(r: Rect, shape: OverlayShape, video: Rect, source: GraphicsLayer?, blurred: GraphicsLayer) {
  val outline = Path().apply { if (shape == OverlayShape.Circle) addOval(r) else addRect(r) }
  drawPath(outline, HiddenGrey)
  if (source == null || r.isEmpty) return
  val cell = PrivacyBlur.cell(r.minDimension, video.minDimension)
  val effect = BlurEffect(cell * SIGMA_TO_RADIUS, cell * SIGMA_TO_RADIUS, TileMode.Clamp)
  if (!effect.isSupported()) return
  blurred.renderEffect = effect
  // Only the region itself is recorded, so nothing around it bleeds in.
  blurred.record(size = IntSize(ceil(r.width).toInt(), ceil(r.height).toInt())) { translate(-r.left, -r.top) { drawLayer(source) } }
  clipPath(outline) { translate(r.left, r.top) { drawLayer(blurred) } }
}

private val HiddenGrey = Color(0xFF606064)

/** Compose turns a blur radius into a Gaussian sigma of about radius / 1.73. */
private const val SIGMA_TO_RADIUS = 1.73f

private fun DrawScope.drawOverlay(r: Rect, o: TimedOverlay, accent: Color, active: Boolean, selected: Boolean) {
  val alpha = if (active) 1f else 0.35f
  val circle = o.shape == OverlayShape.Circle
  when (o.style) {
    OverlayStyle.Highlight -> {
      val stroke = Stroke(4.dp.toPx())
      if (circle) drawOval(accent.copy(alpha = alpha), r.topLeft, r.size, style = stroke)
      else drawRect(accent.copy(alpha = alpha), r.topLeft, r.size, style = stroke)
    }
    // An active blur is already drawn; outside its time only a faint shape shows where it is.
    OverlayStyle.Blur, OverlayStyle.Solid -> {
      val fill = if (o.style == OverlayStyle.Solid) Color.Black else Color.Gray
      if (o.style == OverlayStyle.Solid || !active) {
        if (circle) drawOval(fill.copy(alpha = alpha), r.topLeft, r.size) else drawRect(fill.copy(alpha = alpha), r.topLeft, r.size)
      }
    }
  }
  if (selected) drawDashed(r, Color.White)
}

private fun DrawScope.drawDashed(r: Rect, color: Color) =
  drawRect(color, r.topLeft, r.size, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
