package io.github.raghavsatyadev.dashlink.editor

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.ceil

/**
 * Privacy blur: hides the video inside every [OverlayStyle.Blur] shape while it is active. Each
 * region is averaged into a grid of only a few cells ([PrivacyBlur.cell]), then painted back
 * smoothly, so the detail is thrown away rather than softened. Put it before the crop, with rects
 * in the original frame: a circle the crop cuts through then keeps its shape.
 */
@OptIn(UnstableApi::class)
internal class RegionBlurEffect(private val regions: List<TimedOverlay>) : GlEffect {
  override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = RegionBlurProgram(regions, useHdr)
}

/** A region with its tiny averaging texture; [box] is x, y, width, height with y up, as GL samples. */
private class BlurGrid(val region: TimedOverlay, val cols: Int, val rows: Int, val texId: Int, val fboId: Int) {
  val box = FloatArray(4)

  /** Follows the region to where it is at [copyMs]. */
  fun moveTo(copyMs: Long) {
    val r = region.rectAt(copyMs)
    box[0] = r.left
    box[1] = 1f - r.bottom
    box[2] = r.width
    box[3] = r.height
  }
}

@OptIn(UnstableApi::class)
private class RegionBlurProgram(private val regions: List<TimedOverlay>, private val useHdr: Boolean) :
  BaseGlShaderProgram(useHdr, 1) {
  private val clock = CopyClock()
  private val copy: GlProgram
  private val average: GlProgram
  private val paint: GlProgram
  private var grids = emptyList<BlurGrid>()
  private var frame = Size(0, 0)

  init {
    try {
      copy = program(FULL_FRAME_VERTEX, COPY_FRAGMENT)
      average = program(FULL_FRAME_VERTEX, AVERAGE_FRAGMENT)
      paint = program(REGION_VERTEX, PAINT_FRAGMENT)
    } catch (e: GlUtil.GlException) {
      throw VideoFrameProcessingException(e)
    }
  }

  private fun program(vertex: String, fragment: String) =
    GlProgram(vertex, fragment).apply {
      setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

  override fun configure(inputWidth: Int, inputHeight: Int): Size {
    try {
      releaseGrids()
      frame = Size(inputWidth, inputHeight)
      grids = regions.filter { o -> rects(o).any { it.width > 0f && it.height > 0f } }.map(::grid)
    } catch (e: GlUtil.GlException) {
      throw VideoFrameProcessingException(e)
    }
    return frame
  }

  private fun rects(o: TimedOverlay) = o.path.map { it.rect }.ifEmpty { listOf(o.rect) }

  /**
   * The grid is sized once: the fewest cells any point of the region's path asks for, so a moving
   * region is never blurred less than a still one of the same size.
   */
  private fun grid(o: TimedOverlay): BlurGrid {
    val short = minOf(frame.width, frame.height).toFloat()
    val counts =
      rects(o).filter { it.width > 0f && it.height > 0f }.map {
        val w = it.width * frame.width
        val h = it.height * frame.height
        val cell = PrivacyBlur.cell(minOf(w, h), short)
        ceil(w / cell).toInt() to ceil(h / cell).toInt()
      }
    val cols = counts.minOf { it.first }.coerceAtLeast(1)
    val rows = counts.minOf { it.second }.coerceAtLeast(1)
    val tex = GlUtil.createTexture(cols, rows, useHdr)
    return BlurGrid(o, cols, rows, tex, GlUtil.createFboForTexture(tex))
  }

  override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
    val t = clock.ms(presentationTimeUs)
    val active = grids.filter { it.region.activeAt(t) }
    active.forEach { it.moveTo(t) }
    try {
      // The base class has already bound the output frame; remember it while the grids are drawn.
      val output = IntArray(1)
      GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, output, 0)
      active.forEach { g ->
        GlUtil.focusFramebufferUsingCurrentContext(g.fboId, g.cols, g.rows)
        average.use()
        average.setSamplerTexIdUniform("uFrame", inputTexId, 0)
        average.setFloatsUniform("uBox", g.box)
        average.setFloatsUniform("uGrid", floatArrayOf(g.cols.toFloat(), g.rows.toFloat()))
        drawQuad(average)
      }
      GlUtil.focusFramebufferUsingCurrentContext(output[0], frame.width, frame.height)
      copy.use()
      copy.setSamplerTexIdUniform("uFrame", inputTexId, 0)
      drawQuad(copy)
      if (active.isNotEmpty()) paintRegions(active)
    } catch (e: GlUtil.GlException) {
      throw VideoFrameProcessingException(e, presentationTimeUs)
    }
  }

  private fun paintRegions(active: List<BlurGrid>) {
    GLES20.glEnable(GLES20.GL_BLEND)
    // Colour blends over the frame; alpha stays 1.
    GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    try {
      active.forEach { g ->
        paint.use()
        paint.setSamplerTexIdUniform("uCells", g.texId, 0)
        paint.setFloatsUniform("uBox", g.box)
        paint.setFloatsUniform("uGrid", floatArrayOf(g.cols.toFloat(), g.rows.toFloat()))
        paint.setFloatsUniform("uFrameSize", floatArrayOf(frame.width.toFloat(), frame.height.toFloat()))
        paint.setFloatUniform("uCircle", if (g.region.shape == OverlayShape.Circle) 1f else 0f)
        drawQuad(paint)
      }
    } finally {
      GLES20.glDisable(GLES20.GL_BLEND)
    }
  }

  private fun drawQuad(program: GlProgram) {
    program.bindAttributesAndUniforms()
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    GlUtil.checkGlError()
  }

  private fun releaseGrids() {
    grids.forEach {
      GlUtil.deleteFbo(it.fboId)
      GlUtil.deleteTexture(it.texId)
    }
    grids = emptyList()
  }

  override fun release() {
    super.release()
    try {
      releaseGrids()
      listOf(copy, average, paint).forEach { it.delete() }
    } catch (e: GlUtil.GlException) {
      throw VideoFrameProcessingException(e)
    }
  }
}

private const val FULL_FRAME_VERTEX =
  """#version 100
attribute vec4 aPosition;
varying vec2 vUv;
void main() {
  gl_Position = aPosition;
  vUv = aPosition.xy * 0.5 + 0.5;
}
"""

private const val COPY_FRAGMENT =
  """#version 100
precision highp float;
uniform sampler2D uFrame;
varying vec2 vUv;
void main() {
  gl_FragColor = vec4(texture2D(uFrame, vUv).rgb, 1.0);
}
"""

/** One output pixel per grid cell: the mean of 32 x 32 samples spread evenly over that cell. */
private const val AVERAGE_FRAGMENT =
  """#version 100
precision highp float;
uniform sampler2D uFrame;
uniform vec4 uBox;
uniform vec2 uGrid;
varying vec2 vUv;
void main() {
  vec3 sum = vec3(0.0);
  for (int y = 0; y < 32; y++) {
    for (int x = 0; x < 32; x++) {
      vec2 inCell = (vec2(float(x), float(y)) + 0.5) / 32.0 - 0.5;
      sum += texture2D(uFrame, uBox.xy + uBox.zw * (vUv + inCell / uGrid)).rgb;
    }
  }
  gl_FragColor = vec4(sum / 1024.0, 1.0);
}
"""

/** The region plus a 2 px rim, so the edge fades outside the shape and never inside it. */
private const val REGION_VERTEX =
  """#version 100
attribute vec4 aPosition;
uniform vec4 uBox;
uniform vec2 uFrameSize;
varying vec2 vLocal;
void main() {
  vec2 rim = 2.0 / uFrameSize;
  vec2 uv = uBox.xy - rim + (uBox.zw + 2.0 * rim) * (aPosition.xy * 0.5 + 0.5);
  vLocal = (uv - uBox.xy) / uBox.zw;
  gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
"""

/** Paints the grid back with a bell-shaped 5 x 5 cell kernel; no original pixel is read here. */
private const val PAINT_FRAGMENT =
  """#version 100
precision highp float;
uniform sampler2D uCells;
uniform vec4 uBox;
uniform vec2 uGrid;
uniform highp vec2 uFrameSize;
uniform float uCircle;
varying vec2 vLocal;
void main() {
  vec2 sizePx = uBox.zw * uFrameSize;
  vec2 fromCentre = vLocal - 0.5;
  float outsidePx = length(max(abs(fromCentre) - 0.5, 0.0) * sizePx);
  if (uCircle > 0.5) {
    vec2 e = fromCentre * 2.0;
    float k = length(e);
    outsidePx = k <= 1.0 ? 0.0 : (k - 1.0) * k / length(e * 2.0 / sizePx);
  }
  float coverage = 1.0 - clamp(outsidePx / 1.5, 0.0, 1.0);
  if (coverage <= 0.0) discard;

  vec2 at = clamp(vLocal, 0.0, 1.0) * uGrid - 0.5;
  vec2 nearest = floor(at + 0.5);
  vec3 sum = vec3(0.0);
  float total = 0.0;
  for (int y = -2; y <= 2; y++) {
    for (int x = -2; x <= 2; x++) {
      vec2 cell = nearest + vec2(float(x), float(y));
      vec2 d = (cell - at) / 2.5;
      vec2 w = max(1.0 - d * d, 0.0);
      float weight = w.x * w.x * w.y * w.y;
      sum += weight * texture2D(uCells, (clamp(cell, vec2(0.0), uGrid - 1.0) + 0.5) / uGrid).rgb;
      total += weight;
    }
  }
  gl_FragColor = vec4(sum / total, coverage);
}
"""
