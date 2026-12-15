package io.github.raghavsatyadev.dashlink.auto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface

/**
 * Draws the Android Auto `NavigationTemplate` surface at `<= 10 fps` inside `stableArea` using
 * [Surface.lockHardwareCanvas]. Shows either the live camera JPEG feed + HUD overlay strip, or a
 * crisp dark status-only HUD when live preview while driving is turned off.
 */
internal class LiveSurfaceRenderer {
  private val thread = HandlerThread("dashlink-aa-render").apply { start() }
  private val handler = Handler(thread.looper)

  private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
  private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val dstRect = RectF()
  private val srcRect = Rect()
  private val pillRect = RectF()

  private val lock = Any()
  private var surface: Surface? = null
  private var width = 0
  private var height = 0
  private var stable = Rect()
  private var visible = Rect()
  private var running = false
  private var paused = false
  private var generation = 0L

  @Volatile private var snapshot = AutoHudSnapshot()
  @Volatile private var showVideo = true
  @Volatile private var pendingJpeg: ByteArray? = null
  @Volatile private var lastFrameAtMs = 0L

  private var decodedBitmap: Bitmap? = null

  fun attach(surface: Surface?, width: Int, height: Int) {
    synchronized(lock) {
      this.surface = surface
      this.width = width
      this.height = height
      stable.setEmpty()
      visible.setEmpty()
      updateLoopLocked()
    }
  }

  fun setPaused(isPaused: Boolean) {
    synchronized(lock) {
      if (paused == isPaused) return
      paused = isPaused
      updateLoopLocked()
    }
  }

  fun updateStableArea(area: Rect) {
    synchronized(lock) { stable.set(area) }
  }

  fun updateVisibleArea(area: Rect) {
    synchronized(lock) { visible.set(area) }
  }

  fun updateState(snapshot: AutoHudSnapshot, showVideo: Boolean) {
    this.snapshot = snapshot
    this.showVideo = showVideo
  }

  fun submitJpeg(bytes: ByteArray) {
    pendingJpeg = bytes
    lastFrameAtMs = SystemClock.elapsedRealtime()
  }

  fun detach() {
    synchronized(lock) {
      surface = null
      updateLoopLocked()
    }
  }

  fun release() {
    detach()
    handler.post {
      decodedBitmap?.recycle()
      decodedBitmap = null
    }
    thread.quitSafely()
  }

  private fun updateLoopLocked() {
    val shouldRun = surface != null && !paused
    if (shouldRun == running) return
    running = shouldRun
    generation++
    handler.removeCallbacksAndMessages(null)
    if (shouldRun) {
      val gen = generation
      handler.post { tick(gen) }
    }
  }

  private fun tick(gen: Long) {
    val t0 = SystemClock.uptimeMillis()
    val stillRunning = drawFrame(gen)
    if (stillRunning) {
      handler.postAtTime({ tick(gen) }, t0 + FRAME_INTERVAL_MS)
    }
  }

  private fun drawFrame(gen: Long): Boolean {
    val latest = pendingJpeg
    if (latest != null) {
      pendingJpeg = null
      if (showVideo) decodeLatest(latest)
    }

    synchronized(lock) {
      if (!running || gen != generation) return false
      val s = surface?.takeIf { it.isValid } ?: return false
      val w = width
      val h = height
      if (w <= 0 || h <= 0) return true

      val area =
        when {
          !stable.isEmpty -> Rect(stable)
          !visible.isEmpty -> Rect(visible)
          else -> Rect(0, 0, w, h)
        }
      if (!area.intersect(0, 0, w, h)) area.set(0, 0, w, h)

      val canvas =
        try {
          s.lockHardwareCanvas()
        } catch (e: Exception) {
          Log.w(TAG, "lockHardwareCanvas failed", e)
          return true
        }
      try {
        canvas.drawColor(Color.BLACK)
        canvas.save()
        canvas.clipRect(area)
        val snap = snapshot
        val videoActive = showVideo && decodedBitmap != null && SystemClock.elapsedRealtime() - lastFrameAtMs <= FRAME_STALE_MS
        if (!showVideo) {
          drawStatusOnlyHud(canvas, area, snap)
        } else if (videoActive) {
          drawBitmapCropped(canvas, area, decodedBitmap!!)
          drawHudStrip(canvas, area, snap)
        } else {
          drawWaitingPlaceholder(canvas, area, snap)
          drawHudStrip(canvas, area, snap)
        }
        canvas.restore()
      } finally {
        runCatching { s.unlockCanvasAndPost(canvas) }
      }
      return running && gen == generation
    }
  }

  private fun decodeLatest(bytes: ByteArray) {
    val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return
    decodedBitmap?.recycle()
    decodedBitmap = bmp
  }

  private fun drawBitmapCropped(canvas: Canvas, area: Rect, bmp: Bitmap) {
    val bw = bmp.width.toFloat()
    val bh = bmp.height.toFloat()
    val aw = area.width().toFloat()
    val ah = area.height().toFloat()
    if (bw <= 0f || bh <= 0f || aw <= 0f || ah <= 0f) return
    val srcAspect = bw / bh
    val dstAspect = aw / ah
    if (srcAspect > dstAspect) {
      val cropW = (bh * dstAspect).toInt().coerceIn(1, bmp.width)
      val left = (bmp.width - cropW) / 2
      srcRect.set(left, 0, left + cropW, bmp.height)
    } else {
      val cropH = (bw / dstAspect).toInt().coerceIn(1, bmp.height)
      val top = (bmp.height - cropH) / 2
      srcRect.set(0, top, bmp.width, top + cropH)
    }
    dstRect.set(area)
    canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
  }

  private fun drawHudStrip(canvas: Canvas, area: Rect, snap: AutoHudSnapshot) {
    val stripH = (area.height() * 0.13f).coerceIn(44f, 72f)
    val margin = (area.width() * 0.02f).coerceIn(12f, 24f)
    val top = area.top + margin * 0.6f
    pillRect.set(area.left + margin, top, area.right - margin, top + stripH)
    fillPaint.color = Color.argb(176, 14, 16, 20)
    canvas.drawRoundRect(pillRect, stripH / 2f, stripH / 2f, fillPaint)

    val textSize = (stripH * 0.44f).coerceIn(18f, 30f)
    textPaint.textSize = textSize
    val baseline = pillRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f

    // Left: status dot + badge
    val dotR = (stripH * 0.15f).coerceIn(6f, 11f)
    val dotX = pillRect.left + stripH * 0.45f
    fillPaint.color = if (snap.recording) COLOR_REC else COLOR_WARN
    canvas.drawCircle(dotX, pillRect.centerY(), dotR, fillPaint)
    textPaint.color = Color.WHITE
    textPaint.textAlign = Paint.Align.LEFT
    canvas.drawText(snap.badgeLabel, dotX + dotR * 2f, baseline, textPaint)

    // Center: speed
    val speedText = snap.speedKmh?.let { "$it km/h" } ?: "-- km/h"
    textPaint.textAlign = Paint.Align.CENTER
    canvas.drawText(speedText, pillRect.centerX(), baseline, textPaint)

    // Right: thermal + storage pill text
    val rightText = "${snap.thermalLabel} · ${snap.storageFreeLabel}"
    textPaint.textAlign = Paint.Align.RIGHT
    textPaint.color = Color.rgb(215, 224, 236)
    canvas.drawText(rightText, pillRect.right - stripH * 0.45f, baseline, textPaint)
  }

  private fun drawWaitingPlaceholder(canvas: Canvas, area: Rect, snap: AutoHudSnapshot) {
    fillPaint.color = Color.rgb(12, 14, 18)
    canvas.drawRect(area, fillPaint)
    subPaint.color = Color.rgb(175, 184, 198)
    subPaint.textAlign = Paint.Align.CENTER
    subPaint.textSize = (area.height() * 0.06f).coerceIn(20f, 34f)
    val msg =
      when {
        !snap.connected -> "Waiting for Dashcam (${snap.transportLabel})"
        !snap.recording -> "Dashcam is ${snap.stateLabel.lowercase()}"
        else -> "Connecting live camera feed…"
      }
    canvas.drawText(msg, area.exactCenterX(), area.exactCenterY(), subPaint)
  }

  private fun drawStatusOnlyHud(canvas: Canvas, area: Rect, snap: AutoHudSnapshot) {
    fillPaint.color = Color.rgb(8, 10, 14)
    canvas.drawRect(area, fillPaint)
    val cx = area.exactCenterX()
    val cy = area.exactCenterY()

    // Prominent REC / state header
    val titleSize = (area.height() * 0.11f).coerceIn(28f, 54f)
    textPaint.textSize = titleSize
    textPaint.textAlign = Paint.Align.CENTER
    textPaint.color = if (snap.recording) COLOR_REC else COLOR_WARN
    canvas.drawText("${snap.badgeLabel} · ${snap.stateLabel}", cx, cy - titleSize * 1.15f, textPaint)

    // Speed readout
    val speedSize = (area.height() * 0.16f).coerceIn(38f, 76f)
    textPaint.textSize = speedSize
    textPaint.color = Color.WHITE
    val speedText = snap.speedKmh?.let { "$it km/h" } ?: "-- km/h"
    canvas.drawText(speedText, cx, cy + speedSize * 0.2f, textPaint)

    // Details row (thermal, storage, battery)
    val infoSize = (area.height() * 0.055f).coerceIn(18f, 30f)
    subPaint.textSize = infoSize
    subPaint.textAlign = Paint.Align.CENTER
    subPaint.color = Color.rgb(198, 208, 222)
    val meta = "${snap.thermalLabel} · ${snap.storageFreeLabel} free · Battery ${snap.batteryLabel}"
    canvas.drawText(meta, cx, cy + speedSize * 0.9f, subPaint)

    // Policy note
    subPaint.textSize = (infoSize * 0.82f).coerceAtLeast(15f)
    subPaint.color = Color.rgb(128, 138, 152)
    canvas.drawText("Live preview hidden while driving", cx, area.bottom - infoSize * 1.1f, subPaint)
  }

  private companion object {
    const val TAG = "DashLinkAA"
    const val FRAME_INTERVAL_MS = 100L // <= 10 fps
    const val FRAME_STALE_MS = 4_000L
    val COLOR_REC = Color.rgb(239, 68, 68)
    val COLOR_WARN = Color.rgb(245, 158, 11)
  }
}
