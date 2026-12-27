package io.github.raghavsatyadev.dashlink.desktop.editor

import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.OutputStream

/**
 * The moving masks ffmpeg reads from its stdin: raw 8-bit grey frames, one [width]x[height] tile per
 * entry of [layers], stacked top to bottom. White is where that layer shows. Every frame is drawn
 * from [TimedOverlay.rectAt], so shapes move and resize exactly as in the preview.
 */
internal class FfmpegMasks(private val layers: List<List<TimedOverlay>>, val width: Int, val height: Int, val fps: Double, durationMs: Long) {
  private val frames = (durationMs * fps / 1000).toInt() + 1

  val input: List<String>
    get() = listOf("-f", "rawvideo", "-pix_fmt", "gray", "-s", "${width}x${height * layers.size}", "-r", fps.toString(), "-i", "pipe:0")

  fun write(out: OutputStream) {
    val image = BufferedImage(width, height * layers.size, BufferedImage.TYPE_BYTE_GRAY)
    val bytes = (image.raster.dataBuffer as DataBufferByte).data
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    g.stroke = BasicStroke((height / 120f).coerceAtLeast(2f))
    try {
      repeat(frames) { n ->
        // The middle of the frame's time on screen, so a moving shape is never a whole frame behind.
        val ms = ((n + 0.5) * 1000 / fps).toLong()
        g.clip = null
        g.color = Color.BLACK
        g.fillRect(0, 0, width, height * layers.size)
        layers.forEachIndexed { i, shapes ->
          g.clip = Rectangle2D.Float(0f, (i * height).toFloat(), width.toFloat(), height.toFloat())
          g.color = Color.WHITE
          shapes.forEach { o ->
            if (ms !in o.startMs..o.endMs) return@forEach
            val r = o.rectAt(ms)
            val x = r.left * width
            val y = r.top * height + i * height
            val shape =
              if (o.shape == OverlayShape.Circle) Ellipse2D.Float(x, y, r.width * width, r.height * height)
              else Rectangle2D.Float(x, y, r.width * width, r.height * height)
            if (o.style == OverlayStyle.Highlight) g.draw(shape) else g.fill(shape)
          }
        }
        out.write(bytes)
      }
    } finally {
      g.dispose()
    }
  }
}
