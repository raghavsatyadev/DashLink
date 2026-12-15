package io.github.raghavsatyadev.dashlink.recording

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import io.github.raghavsatyadev.dashlink.link.LivePreviewHub
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Feeds [LivePreviewHub] directly from [CameraCaptureEngine]'s existing `ImageAnalysis` YUV stream.
 * Does zero work when `hub.hasSubscribers` is false, and caps output to `<= 10 fps` and
 * `<= 640 px` wide (upright) when a Client or Android Auto is watching.
 */
class PreviewFrameEncoder(
  private val hub: LivePreviewHub,
  private val maxWidth: Int = MAX_WIDTH,
  private val quality: Int = JPEG_QUALITY,
) : AnalysisSink {
  // Single-threaded on CameraCaptureEngine's dashlink-analysis executor; reuse buffers to avoid GC churn.
  private var nv21 = ByteArray(0)
  private val jpegOut = ByteArrayOutputStream(32 * 1024)

  override fun onFrame(image: ImageProxy) {
    if (!hub.hasSubscribers) return
    hub.offer(SystemClock.elapsedRealtime()) { encode(image) }
  }

  private fun encode(image: ImageProxy): ByteArray? {
    if (image.format != ImageFormat.YUV_420_888 || image.planes.size < 3) return null
    val w = image.width
    val h = image.height
    if (w <= 0 || h <= 0) return null
    val raw = yuvToNv21(image, w, h)
    jpegOut.reset()
    YuvImage(raw, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), quality, jpegOut)
    val rot = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
    if (rot == 0 && w <= maxWidth) return jpegOut.toByteArray()

    // Rotate upright and/or downscale to <= maxWidth only when CameraX delivered a rotated or wider buffer.
    val rawBytes = jpegOut.toByteArray()
    val src = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
    val outW = if (rot == 90 || rot == 270) src.height else src.width
    val scale = if (outW > maxWidth) maxWidth.toFloat() / outW else 1f
    val matrix = Matrix().apply {
      if (rot != 0) postRotate(rot.toFloat())
      if (scale < 1f) postScale(scale, scale)
    }
    val transformed =
      try {
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
      } finally {
        src.recycle()
      }
    return try {
      jpegOut.reset()
      transformed.compress(Bitmap.CompressFormat.JPEG, quality, jpegOut)
      jpegOut.toByteArray()
    } finally {
      transformed.recycle()
    }
  }

  private fun yuvToNv21(image: ImageProxy, w: Int, h: Int): ByteArray {
    val ySize = w * h
    val need = ySize + (ySize / 2)
    if (nv21.size != need) nv21 = ByteArray(need)
    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]

    copyY(yPlane.buffer, w, h, yPlane.rowStride, yPlane.pixelStride, nv21)
    copyVu(
      vBuf = vPlane.buffer,
      uBuf = uPlane.buffer,
      w = w / 2,
      h = h / 2,
      vRowStride = vPlane.rowStride,
      uRowStride = uPlane.rowStride,
      vPixelStride = vPlane.pixelStride,
      uPixelStride = uPlane.pixelStride,
      dst = nv21,
      offset = ySize,
    )
    return nv21
  }

  private fun copyY(buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pixelStride: Int, dst: ByteArray) {
    val dup = buf.duplicate()
    if (pixelStride == 1 && rowStride == w) {
      dup.position(0)
      dup.get(dst, 0, w * h)
      return
    }
    var out = 0
    for (row in 0 until h) {
      val rowStart = row * rowStride
      if (pixelStride == 1) {
        dup.position(rowStart)
        dup.get(dst, out, w)
        out += w
      } else {
        for (col in 0 until w) dst[out++] = dup.get(rowStart + col * pixelStride)
      }
    }
  }

  private fun copyVu(
    vBuf: ByteBuffer,
    uBuf: ByteBuffer,
    w: Int,
    h: Int,
    vRowStride: Int,
    uRowStride: Int,
    vPixelStride: Int,
    uPixelStride: Int,
    dst: ByteArray,
    offset: Int,
  ) {
    val vDup = vBuf.duplicate()
    val uDup = uBuf.duplicate()
    var out = offset
    for (row in 0 until h) {
      val vRow = row * vRowStride
      val uRow = row * uRowStride
      for (col in 0 until w) {
        dst[out++] = vDup.get(vRow + col * vPixelStride)
        dst[out++] = uDup.get(uRow + col * uPixelStride)
      }
    }
  }

  private companion object {
    const val MAX_WIDTH = 640
    const val JPEG_QUALITY = 72
  }
}
