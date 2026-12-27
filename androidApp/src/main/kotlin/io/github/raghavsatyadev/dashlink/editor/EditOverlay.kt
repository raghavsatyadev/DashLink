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
 * Frame times on the trimmed copy, in ms: the first presentation time seen is taken as 0, since
 * clipping may or may not rebase timestamps. Each effect sees every frame, so each keeps its own.
 */
internal class CopyClock {
  private var baseUs = -1L

  fun ms(presentationTimeUs: Long): Long {
    if (baseUs < 0) baseUs = presentationTimeUs
    return (presentationTimeUs - baseUs) / 1000
  }
}

internal fun TimedOverlay.activeAt(copyMs: Long) = copyMs in startMs..endMs

/**
 * One frame-sized bitmap with every highlight, solid mask and telemetry line active at a frame's
 * time (see [CopyClock]). Blur shapes are [RegionBlurEffect]'s job; one that reaches this class is
 * the fallback for a device that cannot run that shader, and is painted opaque so it still hides
 * the area. The bitmap is only redrawn when a shape appears, moves or goes.
 */
@OptIn(UnstableApi::class)
internal class EditOverlay(private val overlays: List<TimedOverlay>, private val cues: List<SrtCue>) : BitmapOverlay() {
  private var size = Size(1920, 1080)
  private val clock = CopyClock()
  private var key: String? = null
  private var bitmap: Bitmap? = null

  override fun configure(videoSize: Size) {
    if (videoSize.width != size.width || videoSize.height != size.height) key = null
    size = videoSize
  }

  override fun getBitmap(presentationTimeUs: Long): Bitmap {
    val t = clock.ms(presentationTimeUs)
    val active = overlays.filter { it.activeAt(t) }
    val cue = cues.firstOrNull { t >= it.startMs && t < it.endMs }
    // Where each shape is now is part of the key, so moving ones are redrawn.
    val k = "${active.map { it.style to it.rectAt(t) }.hashCode()}|${cue?.startMs}"
    val current = bitmap
    if (k == key && current != null) return current
    key = k
    return draw(active, t, cue?.text).also { bitmap = it }
  }

  private fun draw(active: List<TimedOverlay>, t: Long, text: String?): Bitmap {
    val w = size.width.coerceAtLeast(2)
    val h = size.height.coerceAtLeast(2)
    // One bitmap is reused: media3 re-uploads it because drawing changes its generation id.
    val bmp = bitmap?.takeIf { it.width == w && it.height == h }?.apply { eraseColor(Color.TRANSPARENT) } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    active.forEach { o ->
      val at = o.rectAt(t)
      val r = RectF(at.left * w, at.top * h, at.right * w, at.bottom * h)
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
