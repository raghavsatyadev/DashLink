package io.github.raghavsatyadev.dashlink.desktop.editor

import io.github.raghavsatyadev.dashlink.editor.EditSpec
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.PrivacyBlur
import io.github.raghavsatyadev.dashlink.editor.SrtCue
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

/**
 * Builds the ffmpeg filtergraph for an [EditSpec]. Shapes are drawn on the ORIGINAL frame: each
 * layer (one per blur strength, black blocks, highlights) is a full-frame picture cut out by its
 * moving mask ([FfmpegMasks], input 1) and laid over the video. Blur averages the frame into
 * [PrivacyBlur.cell]-sized blocks and paints them back smoothly, like the Android shader. Then the
 * even-sized `crop`, then the telemetry strip as one concat-demuxer image stream. Extra inputs go in
 * [inputs] in order, starting at input 1.
 */
internal class FfmpegGraph(
  private val spec: EditSpec,
  private val work: File,
  private val srcW: Int,
  private val srcH: Int,
  fps: Double,
  cues: List<SrtCue>,
) {
  val inputs = mutableListOf<List<String>>()
  val script: String
  /** Non-null when the graph reads masks from stdin; write them while ffmpeg runs. */
  var masks: FfmpegMasks? = null
    private set

  private val crop = pixels(spec.crop)
  private val w = crop.w
  private val h = crop.h

  private data class Layer(val source: String, val shapes: List<TimedOverlay>)

  init {
    val g = StringBuilder("[0:v]setsar=1[v0];\n")
    var label = "v0"
    val layers = layers(spec.overlaysForOutput())
    if (layers.isNotEmpty()) {
      // Half-size masks are plenty (they are scaled back smoothly) and four times cheaper to pipe.
      val mw = (srcW / 2).coerceAtLeast(2)
      val mh = (srcH / 2).coerceAtLeast(2)
      masks = FfmpegMasks(layers.map { it.shapes }, mw, mh, fps, spec.durationMs).also { inputs += it.input }
      g.append("[1:v]split=${layers.size}${layers.indices.joinToString("") { "[s$it]" }};\n")
      layers.forEachIndexed { i, layer ->
        g.append("[s$i]crop=$mw:$mh:0:${mh * i},scale=$srcW:$srcH,format=gray[m$i];\n")
        g.append("[$label]split[p$i][q$i];\n[q$i]${layer.source},format=yuva420p[b$i];\n")
        g.append("[b$i][m$i]alphamerge[a$i];\n[p$i][a$i]overlay=0:0[v${i + 1}];\n")
        label = "v${i + 1}"
      }
    }
    if (spec.crop != NormRect.Full) {
      g.append("[$label]crop=${crop.w}:${crop.h}:${crop.x}:${crop.y}[vc];\n")
      label = "vc"
    }
    if (cues.isNotEmpty()) {
      val (k, stripH) = addTelemetry(cues)
      g.append("[$k:v]format=rgba[tel];\n[$label][tel]overlay=0:${h - stripH}:eof_action=pass[vt];\n")
      label = "vt"
    }
    g.append("[$label]format=yuv420p[vout]")
    script = g.toString()
  }

  /** Blur layers first (one per block size), then black blocks, then highlight borders on top. */
  private fun layers(overlays: List<TimedOverlay>): List<Layer> {
    val frameShort = minOf(srcW, srcH).toFloat()
    fun cell(o: TimedOverlay): Int {
      val rects = o.path.map { it.rect }.ifEmpty { listOf(o.rect) }
      return rects.maxOf { PrivacyBlur.cell(minOf(it.width * srcW, it.height * srcH), frameShort) }.toInt().coerceAtLeast(2)
    }
    val blurs =
      overlays.filter { it.style == OverlayStyle.Blur }.groupBy(::cell).map { (c, shapes) ->
        val cols = (srcW / c).coerceAtLeast(1)
        val rows = (srcH / c).coerceAtLeast(1)
        Layer("format=yuv444p,scale=$cols:$rows:flags=area,$SMOOTH,scale=$srcW:$srcH:flags=bicubic", shapes)
      }
    fun flat(style: OverlayStyle, color: String) =
      overlays.filter { it.style == style }.takeIf { it.isNotEmpty() }?.let {
        Layer("drawbox=x=0:y=0:w=iw:h=ih:color=$color:t=fill", it)
      }
    return blurs + listOfNotNull(flat(OverlayStyle.Solid, "black"), flat(OverlayStyle.Highlight, HIGHLIGHT))
  }

  private data class Px(val x: Int, val y: Int, val w: Int, val h: Int)

  /** [r] in the source frame, snapped to even pixels and at least 16 px, kept inside the frame. */
  private fun pixels(r: NormRect): Px {
    fun even(v: Float, max: Int) = ((v * max).toInt() / 2 * 2).coerceIn(0, max)
    val x = even(r.left, srcW).coerceAtMost((srcW - MIN_PX).coerceAtLeast(0) / 2 * 2)
    val y = even(r.top, srcH).coerceAtMost((srcH - MIN_PX).coerceAtLeast(0) / 2 * 2)
    val pw = (even(r.right, srcW) - x).coerceAtLeast(MIN_PX).coerceAtMost(srcW - x) / 2 * 2
    val ph = (even(r.bottom, srcH) - y).coerceAtLeast(MIN_PX).coerceAtMost(srcH - y) / 2 * 2
    return Px(x, y, pw, ph)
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
    /**
     * A 3x3 box over the blocks, about the spread of the Android shader's bell-shaped paint kernel.
     * Not `gblur`: it paints grids of a few blocks green (seen with ffmpeg 9.1).
     */
    private const val SMOOTH = "avgblur=sizeX=1:sizeY=1"
    private const val HIGHLIGHT = "0xFFD60A"

    fun sec(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
  }
}
