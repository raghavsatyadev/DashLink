package io.github.raghavsatyadev.dashlink.pairing

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline QR scanner for DashScanPair: CameraX back camera, ZXing on the luminance plane. Reports
 * the first `dashlink://` payload once, on the main thread, then ignores further frames.
 */
@Composable
fun QrScannerView(
  modifier: Modifier,
  onText: (String) -> Unit,
  onCameraUnavailable: () -> Unit = {},
) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  val latest by rememberUpdatedState(onText)
  val latestUnavailable by rememberUpdatedState(onCameraUnavailable)
  val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
  DisposableEffect(owner) {
    val executor = Executors.newSingleThreadExecutor()
    val reported = AtomicBoolean(false)
    val reader = QrReader()
    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
    val analysis =
      ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also {
        it.setAnalyzer(executor) { image ->
          val text = image.use { reader.decode(it) }
          if (text != null && text.startsWith("dashlink://") && reported.compareAndSet(false, true)) {
            ContextCompat.getMainExecutor(context).execute { latest(text) }
          }
        }
      }
    var provider: ProcessCameraProvider? = null
    var disposed = false
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      // Left the screen before the provider was ready: never grab the camera from the recorder.
      if (disposed) return@addListener
      runCatching {
        val camProvider = future.get()
        provider = camProvider
        if (!camProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
          Log.w(TAG, "No back camera available for QR scanner; falling back to paste mode")
          latestUnavailable()
        } else {
          camProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }
      }.onFailure {
        Log.w(TAG, "QR camera bind failed", it)
        latestUnavailable()
      }
    }, ContextCompat.getMainExecutor(context))
    onDispose {
      disposed = true
      // Only our own use cases: the recording engine may share the process-wide provider.
      runCatching { provider?.unbind(preview, analysis) }
      analysis.clearAnalyzer()
      executor.shutdown()
    }
  }
  AndroidView(factory = { previewView }, modifier = modifier)
}

/** Decodes QR codes from the Y plane of a YUV_420_888 frame (rotation doesn't matter for QR). */
private class QrReader {
  private val reader =
    MultiFormatReader().apply {
      setHints(
        mapOf(
          DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
          DecodeHintType.TRY_HARDER to true,
        ),
      )
    }
  private var buffer = ByteArray(0)

  fun decode(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val stride = plane.rowStride
    val w = image.width
    val h = image.height
    val size = stride * h
    if (buffer.size != size) buffer = ByteArray(size)
    val src = plane.buffer.duplicate().apply { rewind() }
    // The last row may be shorter than rowStride; the rest of the array stays zero.
    src.get(buffer, 0, minOf(src.remaining(), size))
    val source = PlanarYUVLuminanceSource(buffer, stride, h, 0, 0, w, h, false)
    return try {
      reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
      null
    } finally {
      reader.reset()
    }
  }
}

private const val TAG = "QrScannerView"
