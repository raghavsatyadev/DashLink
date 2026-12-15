package io.github.raghavsatyadev.dashlink.recording

import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.camera.core.CameraEffect
import androidx.camera.effects.Frame
import androidx.camera.effects.OverlayEffect
import io.github.raghavsatyadev.dashlink.telemetry.TelemetrySample
import io.github.raghavsatyadev.dashlink.telemetry.TelemetrySidecarWriter
import java.util.Locale

/**
 * Live CameraX [OverlayEffect] that burns wall-clock timestamp, GPS speed, coordinates, and
 * optional vehicle plate onto the Preview stream before encoding. Attached only when
 * [PipelinePlan.overlay] is true (automatically off when parked or at thermal T1+).
 */
class TelemetryOverlay(
  private val sample: () -> TelemetrySample,
  private val config: () -> RecordingConfig,
) : AutoCloseable {
  private val thread = HandlerThread("dashlink-overlay").apply { start() }
  private val handler = Handler(thread.looper)

  private val bgPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.argb(148, 0, 0, 0)
      style = Paint.Style.FILL
    }
  private val textPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
      setShadowLayer(2f, 1f, 1f, Color.BLACK)
    }
  private val pillRect = RectF()

  private var cachedSec = -1L
  private var cachedLine1 = ""
  private var cachedLine2 = ""

  val effect: OverlayEffect =
    OverlayEffect(CameraEffect.PREVIEW, 0, handler) { err -> Log.w(TAG, "overlay error", err) }.apply {
      setOnDrawListener { frame ->
        draw(frame)
        true
      }
    }

  private fun draw(frame: Frame) {
    val canvas = frame.overlayCanvas
    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    val w = canvas.width.toFloat()
    val h = canvas.height.toFloat()
    if (w <= 0f || h <= 0f) return

    refreshLines()
    val shortSide = minOf(w, h)
    val textSize = (shortSide * 0.032f).coerceIn(18f, 44f)
    textPaint.textSize = textSize
    val fm = textPaint.fontMetrics
    val lineH = (fm.descent - fm.ascent) * 1.15f
    val padX = textSize * 0.65f
    val padY = textSize * 0.45f
    val margin = shortSide * 0.03f

    val rot = ((frame.rotationDegrees % 360) + 360) % 360
    val swap = rot == 90 || rot == 270
    val upW = if (swap) h else w
    val upH = if (swap) w else h

    val maxTextW = maxOf(textPaint.measureText(cachedLine1), textPaint.measureText(cachedLine2))
    val boxW = (maxTextW + padX * 2f).coerceAtMost(upW - margin * 2f)
    val boxH = lineH * 2f + padY * 2f

    canvas.save()
    when (rot) {
      90 -> {
        canvas.translate(0f, h)
        canvas.rotate(-90f)
      }
      180 -> canvas.rotate(180f, w / 2f, h / 2f)
      270 -> {
        canvas.translate(w, 0f)
        canvas.rotate(90f)
      }
    }
    val left = margin
    val bottom = upH - margin
    val top = bottom - boxH
    pillRect.set(left, top, left + boxW, bottom)
    canvas.drawRoundRect(pillRect, textSize * 0.35f, textSize * 0.35f, bgPaint)

    val baseline1 = top + padY - fm.ascent
    val baseline2 = baseline1 + lineH
    canvas.drawText(cachedLine1, left + padX, baseline1, textPaint)
    canvas.drawText(cachedLine2, left + padX, baseline2, textPaint)
    canvas.restore()
  }

  private fun refreshLines() {
    val s = sample()
    val sec = s.epochMs / 1_000L
    if (sec == cachedSec && cachedLine1.isNotEmpty()) return
    cachedSec = sec
    val cfg = config()
    val plate = cfg.vehiclePlate.trim()
    val clock = TelemetrySidecarWriter.formatWallClock(s.epochMs)
    cachedLine1 = if (plate.isNotEmpty()) "$clock  $plate" else clock
    val speed = TelemetrySidecarWriter.formatSpeed(s.speedMps, s.hasFix, cfg.speedUnit)
    cachedLine2 =
      if (s.hasFix && !s.lat.isNaN() && !s.lon.isNaN()) {
        String.format(Locale.US, "%s  %.5f, %.5f", speed, s.lat, s.lon)
      } else {
        speed
      }
  }

  override fun close() {
    runCatching { effect.clearOnDrawListener() }
    runCatching { effect.close() }
    thread.quitSafely()
  }

  private companion object {
    const val TAG = "TelemetryOverlay"
  }
}
