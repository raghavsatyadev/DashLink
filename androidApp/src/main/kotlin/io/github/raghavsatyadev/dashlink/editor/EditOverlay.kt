package io.github.raghavsatyadev.dashlink.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.media3.common.util.Size
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay

/**
 * One frame-sized bitmap with every shape and telemetry line active at a frame's time. Times are on
 * the trimmed copy: the first presentation time seen is taken as 0, since clipping may or may not
 * rebase timestamps. The bitmap is only redrawn when the active set changes.
 */
@OptIn(UnstableApi::class)
internal class EditOverlay(private val overlays: List<TimedOverlay>, private val cues: List<SrtCue>) : BitmapOverlay() {
  private var size = Size(1920, 1080)
  private var baseUs = -1L
  private var key: String? = null
  private var bitmap: Bitmap? = null

  override fun configure(videoSize: Size) {
    if (videoSize.width != size.width || videoSize.height != size.height) key = null
    size = videoSize
  }

  override fun getBitmap(presentationTimeUs: Long): Bitmap {
    if (baseUs < 0) baseUs = presentationTimeUs
    val t = (presentationTimeUs - baseUs) / 1000
    val active = overlays.filter { t >= it.startMs && t <= it.endMs }
    val cue = cues.firstOrNull { t >= it.startMs && t < it.endMs }
    val k = "${active.hashCode()}|${cue?.startMs}"
    val current = bitmap
    if (k == key && current != null) return current
    key = k
    return draw(active, cue?.text).also { bitmap = it }
  }

  private fun draw(active: List<TimedOverlay>, text: String?): Bitmap {
    val w = size.width.coerceAtLeast(2)
    val h = size.height.coerceAtLeast(2)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    active.forEach { o ->
      val r = RectF(o.rect.left * w, o.rect.top * h, o.rect.right * w, o.rect.bottom * h)
      val paint = paintFor(o.style, h)
      if (o.shape == OverlayShape.Circle) canvas.drawOval(r, paint) else canvas.drawRect(r, paint)
    }
    text?.let { drawTelemetry(canvas, it, w, h) }
    return bmp
  }

  private fun paintFor(style: OverlayStyle, h: Int) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      when (style) {
        OverlayStyle.Highlight -> {
          this.style = Paint.Style.STROKE
          strokeWidth = (h / 120f).coerceAtLeast(4f)
          color = HIGHLIGHT
        }
        // No region blur in Media3 effects: an opaque frosted grey hides the area just as well.
        OverlayStyle.Blur -> color = Color.rgb(96, 96, 100)
        OverlayStyle.Solid -> color = Color.BLACK
      }
    }

  private fun drawTelemetry(canvas: Canvas, text: String, w: Int, h: Int) {
    val lines = text.lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = h / 28f }
    val pad = paint.textSize / 2
    val lineH = paint.fontSpacing
    val boxW = lines.maxOf { paint.measureText(it) } + pad * 2
    val top = h - pad - lineH * lines.size - pad
    canvas.drawRect(pad, top, (pad + boxW).coerceAtMost(w.toFloat()), h - pad, Paint().apply { color = Color.argb(150, 0, 0, 0) })
    lines.forEachIndexed { i, line -> canvas.drawText(line, pad * 2, top + pad + lineH * (i + 1) - paint.descent(), paint) }
  }

  private companion object {
    val HIGHLIGHT = Color.rgb(255, 214, 10)
  }
}
