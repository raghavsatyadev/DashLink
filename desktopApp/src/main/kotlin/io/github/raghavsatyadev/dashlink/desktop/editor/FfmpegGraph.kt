package io.github.raghavsatyadev.dashlink.desktop.editor

import io.github.raghavsatyadev.dashlink.editor.EditSpec
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.SrtCue
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

/**
 * Builds the ffmpeg filtergraph for an [EditSpec] in pixels: even-sized `crop`, then each shape as
 * a timed `overlay` (PNG rings/masks drawn with Java2D; blur is a real `boxblur` of that region,
 * circle-masked with `alphamerge`), then the telemetry strip as one concat-demuxer image stream.
 * Extra inputs (PNGs, the concat list) go in [inputs] in order, starting at input 1.
 */
internal class FfmpegGraph(private val spec: EditSpec, private val work: File, srcW: Int, srcH: Int, cues: List<SrtCue>) {
  val inputs = mutableListOf<List<String>>()
  val script: String

  private val crop = pixels(spec.crop, srcW, srcH)
  private val w = crop.w
  private val h = crop.h

  init {
    val g = StringBuilder()
    var label = "v0"
    g.append(if (spec.crop == NormRect.Full) "[0:v]null[v0];\n" else "[0:v]crop=${crop.w}:${crop.h}:${crop.x}:${crop.y},setsar=1[v0];\n")
    spec.overlaysForOutput().forEachIndexed { i, o ->
      val r = pixels(o.rect, w, h)
      val on = "enable='between(t,${sec(o.startMs)},${sec(o.endMs)})'"
      val next = "v${i + 1}"
      val circle = o.shape == OverlayShape.Circle
      when (o.style) {
        OverlayStyle.Highlight, OverlayStyle.Solid -> {
          val k = addImage(shapeImage(r.w, r.h, circle, o.style), "shape$i")
          g.append("[$label][$k:v]overlay=${r.x}:${r.y}:$on[$next];\n")
        }
        OverlayStyle.Blur -> {
          val radius = (minOf(r.w, r.h) / 8).coerceAtLeast(1)
          val chroma = (radius / 2).coerceAtLeast(1)
          g.append("[$label]split[${label}a][${label}b];\n")
          g.append("[${label}b]crop=${r.w}:${r.h}:${r.x}:${r.y},boxblur=luma_radius=$radius:luma_power=3:chroma_radius=$chroma:chroma_power=3")
          if (circle) {
            val k = addImage(maskImage(r.w, r.h), "mask$i")
            g.append(",format=yuva420p[b$i];\n[$k:v]format=gray,scale=${r.w}:${r.h}[m$i];\n[b$i][m$i]alphamerge[bm$i];\n")
            g.append("[${label}a][bm$i]overlay=${r.x}:${r.y}:$on[$next];\n")
          } else {
            g.append("[b$i];\n[${label}a][b$i]overlay=${r.x}:${r.y}:$on[$next];\n")
          }
        }
      }
      label = next
    }
    if (cues.isNotEmpty()) {
      val (k, stripH) = addTelemetry(cues)
      g.append("[$k:v]format=rgba[tel];\n[$label][tel]overlay=0:${h - stripH}:eof_action=pass[vt];\n")
      label = "vt"
    }
    g.append("[$label]format=yuv420p[vout]")
    script = g.toString()
  }

  private data class Px(val x: Int, val y: Int, val w: Int, val h: Int)

  /** [r] in a [fw]x[fh] frame, snapped to even pixels and at least 16 px, kept inside the frame. */
  private fun pixels(r: NormRect, fw: Int, fh: Int): Px {
    fun even(v: Float, max: Int) = ((v * max).toInt() / 2 * 2).coerceIn(0, max)
    val x = even(r.left, fw).coerceAtMost((fw - MIN_PX).coerceAtLeast(0) / 2 * 2)
    val y = even(r.top, fh).coerceAtMost((fh - MIN_PX).coerceAtLeast(0) / 2 * 2)
    val pw = (even(r.right, fw) - x).coerceIn(MIN_PX, fw - x) / 2 * 2
    val ph = (even(r.bottom, fh) - y).coerceIn(MIN_PX, fh - y) / 2 * 2
    return Px(x, y, pw, ph)
  }

  private fun addImage(img: BufferedImage, name: String): Int {
    val f = File(work, "$name.png")
    ImageIO.write(img, "png", f)
    inputs += listOf("-i", f.absolutePath)
    return inputs.size
  }

  private fun shapeImage(pw: Int, ph: Int, circle: Boolean, style: OverlayStyle): BufferedImage =
    paint(pw, ph) { g ->
      if (style == OverlayStyle.Highlight) {
        val t = (h / 120).coerceAtLeast(4)
        g.color = HIGHLIGHT
        g.stroke = BasicStroke(t.toFloat())
        if (circle) g.drawOval(t / 2, t / 2, pw - t, ph - t) else g.drawRect(t / 2, t / 2, pw - t, ph - t)
      } else {
        g.color = Color.BLACK
        if (circle) g.fillOval(0, 0, pw, ph) else g.fillRect(0, 0, pw, ph)
      }
    }

  private fun maskImage(pw: Int, ph: Int): BufferedImage =
    paint(pw, ph) { g ->
      g.color = Color.BLACK
      g.fillRect(0, 0, pw, ph)
      g.color = Color.WHITE
      g.fillOval(0, 0, pw, ph)
    }

  /** One PNG per cue plus a blank, timed with a concat list; returns (input index, strip height). */
  private fun addTelemetry(cues: List<SrtCue>): Pair<Int, Int> {
    val font = Font(Font.SANS_SERIF, Font.PLAIN, (h / 28).coerceAtLeast(12))
    val lineH = (font.size * 1.3f).toInt()
    val pad = font.size / 2
    val maxLines = cues.maxOf { c -> c.text.lines().count { it.isNotBlank() } }.coerceAtLeast(1)
    val stripH = (lineH * maxLines + pad * 3) / 2 * 2
    val blank = File(work, "tel-blank.png").also { ImageIO.write(BufferedImage(w, stripH, BufferedImage.TYPE_INT_ARGB), "png", it) }
    val list = StringBuilder("ffconcat version 1.0\n")
    // Relative filenames inside `work` avoid path-character / single-quote escaping pitfalls.
    fun entry(f: File, ms: Long) = list.append("file '${f.name}'\nduration ${sec(ms)}\n")
    var cursor = 0L
    cues.sortedBy { it.startMs }.forEachIndexed { i, c ->
      if (c.startMs > cursor) entry(blank, c.startMs - cursor)
      val img =
        paint(w, stripH) { g ->
          g.font = font
          val lines = c.text.lines().filter { it.isNotBlank() }
          val boxW = (lines.maxOfOrNull { g.fontMetrics.stringWidth(it) } ?: 0) + pad * 2
          g.color = Color(0, 0, 0, 150)
          g.fillRect(pad, stripH - pad - lineH * lines.size - pad, boxW, lineH * lines.size + pad)
          g.color = Color.WHITE
          lines.forEachIndexed { n, line -> g.drawString(line, pad * 2, stripH - pad - lineH * (lines.size - n - 1) - pad) }
        }
      val f = File(work, "tel$i.png").also { ImageIO.write(img, "png", it) }
      entry(f, c.endMs - maxOf(c.startMs, cursor))
      cursor = c.endMs
    }
    if (cursor < spec.durationMs) entry(blank, spec.durationMs - cursor)
    // The concat demuxer ignores the last entry's duration unless the file is listed again.
    list.append("file '${blank.name}'\n")
    val listFile = File(work, "telemetry.ffconcat").apply { writeText(list.toString()) }
    inputs += listOf("-f", "concat", "-i", listFile.absolutePath)
    return inputs.size to stripH
  }

  private fun paint(pw: Int, ph: Int, draw: (Graphics2D) -> Unit): BufferedImage {
    val img = BufferedImage(pw, ph, BufferedImage.TYPE_INT_ARGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    try {
      draw(g)
    } finally {
      g.dispose()
    }
    return img
  }

  companion object {
    private const val MIN_PX = 16
    private val HIGHLIGHT = Color(255, 214, 10)

    fun sec(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
  }
}
