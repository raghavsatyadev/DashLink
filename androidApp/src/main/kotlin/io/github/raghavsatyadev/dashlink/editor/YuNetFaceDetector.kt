package io.github.raghavsatyadev.dashlink.editor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Process
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN

/** YuNet on the OpenCV library downloaded into the app's private files. Keep one per process. */
class YuNetFaceDetector(context: Context) : FaceDetector {
  // The library has to match this process, which is 32-bit for a 32-bit APK on a 64-bit phone.
  private val abi = (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).first()

  override val pack =
    DownloadedFacePack(File(context.filesDir, "face-detect"), checkNotNull(FacePackAssets.android(abi)), readOnly = true)

  override suspend fun detect(path: String, startMs: Long, endMs: Long, onProgress: (Float) -> Unit): List<FaceFrame> =
    withContext(Dispatchers.Default) {
      pack.load()
      val yunet = FaceDetectorYN.create(pack.model.absolutePath, "", Size(320.0, 320.0), FACE_SCORE_THRESHOLD)
      val retriever = MediaMetadataRetriever()
      val rgba = Mat()
      val bgr = Mat()
      val found = Mat()
      try {
        retriever.setDataSource(path)
        val frames = mutableListOf<FaceFrame>()
        var time = startMs
        while (time < endMs) {
          ensureActive()
          val bitmap =
            retriever.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST, FACE_FRAME_MAX_SIDE, FACE_FRAME_MAX_SIDE)
          if (bitmap != null) {
            Utils.bitmapToMat(bitmap, rgba)
            bitmap.recycle()
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            yunet.inputSize = bgr.size()
            yunet.detect(bgr, found)
            frames += FaceFrame(time, boxes(found, bgr.cols(), bgr.rows()))
          } else if (frames.isEmpty() || time < endMs - END_SLACK_MS) {
            // A skipped frame would leave a face showing while the editor says the clip was checked.
            throw IOException("Couldn't read the whole clip.")
          }
          time += FACE_SAMPLE_MS
          onProgress(((time - startMs).toFloat() / (endMs - startMs)).coerceAtMost(1f))
        }
        frames
      } finally {
        retriever.release()
        rgba.release()
        bgr.release()
        found.release()
      }
    }

  private fun boxes(found: Mat, width: Int, height: Int) =
    (0 until found.rows()).mapNotNull { row ->
      fun at(column: Int) = found.get(row, column)[0]
      faceRect(at(0), at(1), at(2), at(3), width, height)
    }

  private companion object {
    /** The last moments of a clip can have no frame. */
    const val END_SLACK_MS = 500L
  }
}
