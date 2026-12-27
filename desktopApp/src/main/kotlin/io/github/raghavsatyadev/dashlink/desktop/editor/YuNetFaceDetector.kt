package io.github.raghavsatyadev.dashlink.desktop.editor

import io.github.raghavsatyadev.dashlink.editor.DownloadedFacePack
import io.github.raghavsatyadev.dashlink.editor.FACE_FRAME_MAX_SIDE
import io.github.raghavsatyadev.dashlink.editor.FACE_SAMPLE_MS
import io.github.raghavsatyadev.dashlink.editor.FACE_SCORE_THRESHOLD
import io.github.raghavsatyadev.dashlink.editor.FaceDetector
import io.github.raghavsatyadev.dashlink.editor.FaceFrame
import io.github.raghavsatyadev.dashlink.editor.FacePackAssets
import io.github.raghavsatyadev.dashlink.editor.faceRect
import io.github.raghavsatyadev.dashlink.editor.findFfmpeg
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.objdetect.FaceDetectorYN

/** YuNet on the downloaded OpenCV DLL, fed upright frames by the system `ffmpeg`. */
class YuNetFaceDetector(private val ffmpeg: File, override val pack: DownloadedFacePack) : FaceDetector {
  override suspend fun detect(path: String, startMs: Long, endMs: Long, onProgress: (Float) -> Unit): List<FaceFrame> =
    withContext(Dispatchers.IO) {
      pack.load()
      val yunet = FaceDetectorYN.create(pack.model.absolutePath, "", Size(320.0, 320.0), FACE_SCORE_THRESHOLD)
      val side = FACE_FRAME_MAX_SIDE
      val process =
        ProcessBuilder(
            ffmpeg.absolutePath, "-v", "error", "-nostdin",
            "-ss", seconds(startMs), "-t", seconds(endMs - startMs), "-i", path, "-an",
            "-vf", "fps=${1000 / FACE_SAMPLE_MS},scale='min($side,iw)':'min($side,ih)':force_original_aspect_ratio=decrease",
            "-f", "image2pipe", "-c:v", "bmp", "pipe:1",
          )
          .redirectError(ProcessBuilder.Redirect.DISCARD)
          .start()
      val found = Mat()
      try {
        val frames = mutableListOf<FaceFrame>()
        val expected = ((endMs - startMs) / FACE_SAMPLE_MS).coerceAtLeast(1)
        while (true) {
          ensureActive()
          val bytes = nextBmp(process.inputStream) ?: break
          val encoded = MatOfByte(*bytes)
          val image = Imgcodecs.imdecode(encoded, Imgcodecs.IMREAD_COLOR)
          encoded.release()
          yunet.inputSize = image.size()
          yunet.detect(image, found)
          val faces =
            (0 until found.rows()).mapNotNull { row ->
              fun at(column: Int) = found.get(row, column)[0]
              faceRect(at(0), at(1), at(2), at(3), image.cols(), image.rows())
            }
          image.release()
          frames += FaceFrame(startMs + frames.size * FACE_SAMPLE_MS, faces)
          onProgress((frames.size.toFloat() / expected).coerceAtMost(1f))
        }
        if (process.waitFor() != 0 || frames.isEmpty()) throw IOException("ffmpeg couldn't read the whole clip.")
        frames
      } finally {
        found.release()
        process.destroyForcibly()
      }
    }

  private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

  /** The next BMP of the stream (its header carries the length), or null at the end. */
  private fun nextBmp(input: InputStream): ByteArray? {
    val head = input.readNBytes(6)
    if (head.size < 6) return null
    val size = ByteBuffer.wrap(head, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
    val bytes = head.copyOf(size)
    return if (input.readNBytes(bytes, head.size, size - head.size) == size - head.size) bytes else null
  }

  companion object {
    /** Null off Windows x64 (no download for it) and without `ffmpeg`. */
    fun create(): YuNetFaceDetector? {
      val windows = System.getProperty("os.name").startsWith("Windows")
      if (!windows || System.getProperty("os.arch") != "amd64") return null
      val ffmpeg = findFfmpeg() ?: return null
      val local = System.getenv("LOCALAPPDATA") ?: return null
      return YuNetFaceDetector(ffmpeg, DownloadedFacePack(File(local, "DashLink/face-detect"), FacePackAssets.windowsX64, readOnly = false))
    }
  }
}
