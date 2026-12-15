package io.github.raghavsatyadev.dashlink.recording

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Lightweight concurrent cabin camera pipeline: single `Preview` surface -> 720p24 @ 3.5 Mbps
 * video-only [VideoAudioEncoder] -> [SampleBus] -> [SegmentWriter] writing sibling `camCabin`
 * segments into the shared [SegmentLedger] + Room with the same `sessionGroupId`.
 *
 * Failures are non-fatal to the primary road camera: errors are logged and the cabin encoder stops
 * quietly so road recording keeps running.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CabinRecorder(
  private val context: Context,
  private val quota: StorageQuotaManager,
  private val ledger: SegmentLedger,
  private val codec: VideoCodec,
  private val segmentSeconds: Int,
  private val fragmentMs: Long,
  private val sessionGroupId: String,
  private val onCabinFailed: () -> Unit = {},
) {
  private var bus: SampleBus? = null
  private var encoder: VideoAudioEncoder? = null
  private var choice: EncoderChoice? = null
  @Volatile private var stopped = false

  /** Builds the single-surface `UseCaseGroup` to bind with CameraX `ConcurrentCamera`. */
  fun prepareUseCaseGroup(): UseCaseGroup? {
    val selected = EncoderSelector.select(codec, VideoProfile.HD)
    if (selected == null) {
      Log.w(TAG, "no 720p encoder available for cabin camera")
      return null
    }
    choice = selected
    val newBus = SampleBus { err -> failAsync("cabin bus error", err) }
    val newEncoder = VideoAudioEncoder(newBus) { err -> failAsync("cabin encoder error", err) }
    val host =
      object : SegmentHost {
        override fun directoryFor(category: SegmentCategory): File? = quota.dirFor(category)

        override fun currentCategory(): SegmentCategory = SegmentCategory.LOOP

        override fun cameraId(): String = CAMERA_ID

        override fun codec(): VideoCodec = selected.codec

        override fun sessionGroupId(): String = sessionGroupId

        override fun requestSyncFrame() = newEncoder.requestSyncFrame()

        override fun onSegmentOpened(segment: OpenSegment) = ledger.segmentOpened(segment)

        override fun onSegmentClosed(record: SegmentRecord) = ledger.segmentClosed(record)

        override fun onWriterError(error: Throwable) {
          failAsync("cabin writer error", error)
        }
      }
    val writer = SegmentWriter(host, segmentSeconds * 1_000L, fragmentMs, expectAudio = false, mode = WriteMode.ALL)
    newBus.addSink(writer)
    bus = newBus
    encoder = newEncoder

    val previewBuilder =
      Preview.Builder()
        .setResolutionSelector(
          ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
              ResolutionStrategy(Size(CABIN_WIDTH, CABIN_HEIGHT), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            )
            .build()
        )
        .setTargetRotation(Surface.ROTATION_90)
    Camera2Interop.Extender(previewBuilder)
      .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(CABIN_FPS, CABIN_FPS))
    val preview = previewBuilder.build()
    preview.setSurfaceProvider(ContextCompat.getMainExecutor(context), ::onSurfaceRequest)
    return UseCaseGroup.Builder().addUseCase(preview).build()
  }

  /** Rebases sensor timestamps once CameraX binds the concurrent cabin camera. */
  fun onCameraBound(camera: Camera) {
    val enc = encoder ?: return
    val info = Camera2CameraInfo.from(camera.cameraInfo)
    val source = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
    enc.ptsOffsetUs =
      if (source == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) 0L
      else (SystemClock.elapsedRealtimeNanos() - System.nanoTime()) / 1_000L
    Log.i(TAG, "cabin camera ${info.cameraId} bound @ ${CABIN_WIDTH}x${CABIN_HEIGHT}p$CABIN_FPS ${CABIN_BITRATE / 1000} kbps")
  }

  /** Drains the cabin encoder and seals its open segment (call on an IO thread after camera unbind). */
  fun stop() {
    if (stopped) return
    stopped = true
    runCatching { encoder?.stop() }
    runCatching { bus?.flush() }
    runCatching { bus?.shutdown() }
    encoder = null
    bus = null
  }

  private fun failAsync(label: String, err: Throwable) {
    Log.w(TAG, label, err)
    if (stopped) return
    Thread({ stop(); onCabinFailed() }, "dashlink-cabin-stop").start()
  }

  private fun onSurfaceRequest(request: SurfaceRequest) {
    val enc = encoder
    val selected = choice
    if (stopped || enc == null || selected == null || enc.size != null) {
      request.willNotProvideSurface()
      return
    }
    request.setTransformationInfoListener(ContextCompat.getMainExecutor(context)) { info ->
      enc.rotationDegrees = info.rotationDegrees
    }
    val size = request.resolution
    val surface =
      runCatching {
          if (!EncoderSelector.supports(selected, size.width, size.height, CABIN_FPS)) {
            error("cabin encoder cannot encode ${size.width}x${size.height}@$CABIN_FPS")
          }
          enc.startVideo(selected, size.width, size.height, CABIN_FPS, CABIN_BITRATE)
        }
        .onFailure { failAsync("cabin encoder start failed at $size; falling back to road-only", it) }
        .getOrNull()
    if (surface == null) {
      request.willNotProvideSurface()
      return
    }
    request.provideSurface(surface, ContextCompat.getMainExecutor(context)) { result ->
      enc.onSurfaceReturned(result.surface)
    }
  }

  companion object {
    const val CAMERA_ID = "camCabin"
    const val CABIN_WIDTH = 1280
    const val CABIN_HEIGHT = 720
    const val CABIN_FPS = 24
    const val CABIN_BITRATE = 3_500_000
    private const val TAG = "CabinRecorder"
  }
}
