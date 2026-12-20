package io.github.raghavsatyadev.dashlink.recording

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.effects.OverlayEffect
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Generic ImageAnalysis frame consumer; the image is closed by the engine after the call. */
fun interface AnalysisSink {
  fun onFrame(image: ImageProxy)
}

/** Lightweight YUV Y-plane (luma) callback gated to <= 5 fps for motion detection (no extra stream). */
fun interface LumaSink {
  fun onLuma(yPlane: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int, rotationDegrees: Int)
}

/** Throttled Camera2 AE capture result callback feeding [NightModeController]. */
fun interface ExposureSink {
  fun onExposure(exposureNs: Long, iso: Int)
}

/**
 * Two CameraX streams and nothing else: `Preview` drawn straight into the [VideoAudioEncoder] input
 * surface (no CameraX `Recorder`, optionally through [OverlayEffect]), plus a 640x480 YUV
 * `ImageAnalysis` gated to <= 10 fps (and <= 5 fps for [LumaSink]). Must be driven from the main thread.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraCaptureEngine(
  private val context: Context,
  private val owner: LifecycleOwner,
  private val encoder: VideoAudioEncoder,
  /** Starts the encoder at the size CameraX picked; null when it can't (session falls back). */
  private val startEncoder: (Size) -> Surface?,
  private val onCameraError: (String) -> Unit,
) {
  private var provider: ProcessCameraProvider? = null
  private var camera: Camera? = null
  private var fpsRanges: List<Range<Int>> = emptyList()
  private var lowLightBoostSupported = false
  private var manualSensorSupported = false
  private var lastLlbEnabled: Boolean? = null
  private var lastEvIndex: Int? = null
  private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "dashlink-analysis") }

  @Volatile private var analysisIntervalNs = 0L
  @Volatile private var lastAnalysisNs = 0L
  @Volatile private var lastLumaNs = 0L
  @Volatile private var lastExposureNs = 0L

  @Volatile var analysisSink: AnalysisSink? = null
  @Volatile var lumaSink: LumaSink? = null
  @Volatile var exposureSink: ExposureSink? = null

  var cameraId: String = ""
    private set

  /** True when the concurrent cabin camera was successfully bound alongside the road camera. */
  var dualCameraActive: Boolean = false
    private set

  /**
   * Binds Preview + ImageAnalysis (and optional [overlay]) via [UseCaseGroup], optionally pairing
   * with [cabin] via CameraX [ConcurrentCamera] on API 30+ devices. Falls back cleanly to a single
   * camera when concurrent capture is unsupported or fails to bind.
   */
  suspend fun bind(
    profile: VideoProfile,
    fps: Int,
    analysisFps: Int,
    overlay: OverlayEffect? = null,
    cabin: CabinRecorder? = null,
  ): Boolean {
    val p = provider ?: ProcessCameraProvider.awaitInstance(context).also { provider = it }
    val concurrentSelectors = if (cabin != null) DualCamSupport.selectorsFor(context, p) else null
    val selector =
      concurrentSelectors?.first
        ?: listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).firstOrNull {
          runCatching { p.hasCamera(it) }.getOrDefault(false)
        }
        ?: return false
    p.unbindAll()
    dualCameraActive = false
    setAnalysisFps(analysisFps)
    // Read the AE fps ranges first so the build-time request only asks for one the camera has.
    val target = selector.filter(p.availableCameraInfos).firstOrNull() ?: return false
    fpsRanges =
      Camera2CameraInfo.from(target)
        .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        ?.map { Range(it.lower, it.upper) }
        .orEmpty()

    val previewBuilder =
      Preview.Builder()
        .setResolutionSelector(
          selectorFor(Size(profile.width, profile.height), AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
        )
        // Landscape dash mount: the buffer comes out upright for a landscape-held phone.
        .setTargetRotation(Surface.ROTATION_90)
    Camera2Interop.Extender(previewBuilder)
      .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, pickRange(fpsRanges, fps))
      .setSessionCaptureCallback(captureCallback)
    val preview = previewBuilder.build()
    preview.setSurfaceProvider(ContextCompat.getMainExecutor(context), ::onSurfaceRequest)

    val analysis =
      ImageAnalysis.Builder()
        .setResolutionSelector(
          selectorFor(Size(ANALYSIS_W, ANALYSIS_H), AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        )
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setTargetRotation(Surface.ROTATION_90)
        .build()
    analysis.setAnalyzer(analysisExecutor, ::analyze)

    val group =
      UseCaseGroup.Builder().addUseCase(preview).addUseCase(analysis).apply {
        if (overlay != null) addEffect(overlay)
      }.build()

    val cam = bindPrimaryOrConcurrent(p, selector, group, concurrentSelectors, cabin)
    camera = cam
    val info = Camera2CameraInfo.from(cam.cameraInfo)
    cameraId = info.cameraId
    lowLightBoostSupported =
      android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM &&
        runCatching { cam.cameraInfo.isLowLightBoostSupported }.getOrDefault(false)
    manualSensorSupported =
      info.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
    lastLlbEnabled = null
    lastEvIndex = null
    rebaseTimestamps(info)
    setFps(fps)
    cam.cameraInfo.cameraState.observe(owner) { state ->
      state.error?.let { err ->
        val msg = cameraErrorText(err.code)
        Log.w(TAG, "camera error ${err.code}: $msg")
        if (state.type == CameraState.Type.CLOSED || err.code != CameraState.ERROR_STREAM_CONFIG) onCameraError(msg)
      }
    }
    Log.i(
      TAG,
      "bound camera $cameraId ${profile.label} @ $fps fps, analysis $analysisFps fps, overlay=${overlay != null}, dual=$dualCameraActive, llb=$lowLightBoostSupported",
    )
    return true
  }

  private fun bindPrimaryOrConcurrent(
    provider: ProcessCameraProvider,
    primarySelector: CameraSelector,
    primaryGroup: UseCaseGroup,
    concurrentSelectors: Pair<CameraSelector, CameraSelector>?,
    cabin: CabinRecorder?,
  ): Camera {
    if (concurrentSelectors != null && cabin != null) {
      val cabinGroup = cabin.prepareUseCaseGroup()
      if (cabinGroup != null) {
        val concurrent =
          runCatching {
              val primaryCfg = ConcurrentCamera.SingleCameraConfig(concurrentSelectors.first, primaryGroup, owner)
              val cabinCfg = ConcurrentCamera.SingleCameraConfig(concurrentSelectors.second, cabinGroup, owner)
              provider.bindToLifecycle(listOf(primaryCfg, cabinCfg))
            }
            .onFailure { Log.w(TAG, "concurrent camera bind failed; falling back to single camera", it) }
            .getOrNull()
        val cameras = concurrent?.cameras.orEmpty()
        if (cameras.size >= 2) {
          val primary = cameras.firstOrNull { it.cameraInfo.lensFacing == CameraSelector.LENS_FACING_BACK } ?: cameras[0]
          val secondary = cameras.firstOrNull { it !== primary } ?: cameras[1]
          cabin.onCameraBound(secondary)
          dualCameraActive = true
          return primary
        }
        provider.unbindAll()
      }
    }
    dualCameraActive = false
    return provider.bindToLifecycle(owner, primarySelector, primaryGroup)
  }

  /** Resolves the active OS-gated night ladder rung for the currently bound camera. */
  fun resolveNightLadder(nightOn: Boolean, shutterCap: Boolean): NightLadder? =
    when {
      !nightOn -> null
      lowLightBoostSupported -> NightLadder.BOOST
      shutterCap && manualSensorSupported -> NightLadder.CAPPED
      else -> NightLadder.EXPOSURE
    }

  /** The single owner of request options: fps, night AE range, NR and edge mode (see [CaptureTuning]). */
  var tuning: CaptureTuning = CaptureTuning(fps = 30)
    private set

  /** Live retune (thermal fps, night rung, LLB, EV compensation) without rebinding. */
  fun setTuning(t: CaptureTuning) {
    tuning = t
    val cam = camera ?: return
    Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(captureOptions(t, fpsRanges))
    applyLowLightBoost(cam, t.night == NightLadder.BOOST)
    applyEvCompensation(cam, t.night == NightLadder.EXPOSURE || t.night == NightLadder.CAPPED)
  }

  /** Live AE fps change (thermal T2 -> 24 fps) without rebinding; keeps the night settings. */
  fun setFps(fps: Int) = setTuning(tuning.copy(fps = fps))

  /** 10 normally, 5 at T1, 0 (off) at T2+. */
  fun setAnalysisFps(fps: Int) {
    analysisIntervalNs = if (fps <= 0) -1 else 1_000_000_000L / fps
  }

  fun unbind() {
    camera?.cameraInfo?.cameraState?.removeObservers(owner)
    camera = null
    dualCameraActive = false
    lastLlbEnabled = null
    lastEvIndex = null
    runCatching { provider?.unbindAll() }
  }

  fun release() {
    unbind()
    analysisExecutor.shutdown()
  }

  private fun applyLowLightBoost(cam: Camera, enable: Boolean) {
    if (!lowLightBoostSupported || lastLlbEnabled == enable) return
    lastLlbEnabled = enable
    // Forget the request if it fails, so the next tuning pass tries again.
    val failed = { t: Throwable ->
      Log.w(TAG, "enableLowLightBoost($enable) failed", t)
      if (camera === cam && lastLlbEnabled == enable) lastLlbEnabled = null
    }
    runCatching {
        val done = cam.cameraControl.enableLowLightBoostAsync(enable)
        done.addListener({ runCatching { done.get() }.onFailure(failed) }, ContextCompat.getMainExecutor(context))
      }
      .onFailure(failed)
  }

  private fun applyEvCompensation(cam: Camera, boost: Boolean) {
    val state = cam.cameraInfo.exposureState
    if (!state.isExposureCompensationSupported) return
    val step = state.exposureCompensationStep.toDouble()
    val range = state.exposureCompensationRange
    val target =
      if (boost && step > 0.0) {
        (NIGHT_EV_BOOST / step).roundToInt().coerceIn(range.lower, range.upper)
      } else {
        0.coerceIn(range.lower, range.upper)
      }
    if (lastEvIndex == target) return
    lastEvIndex = target
    runCatching { cam.cameraControl.setExposureCompensationIndex(target) }
      .onFailure { Log.w(TAG, "setExposureCompensationIndex($target) failed", it) }
  }

  private val captureCallback =
    object : CameraCaptureSession.CaptureCallback() {
      override fun onCaptureCompleted(
        session: CameraCaptureSession,
        request: CaptureRequest,
        result: TotalCaptureResult,
      ) {
        val sink = exposureSink ?: return
        val now = SystemClock.elapsedRealtimeNanos()
        if (now - lastExposureNs < EXPOSURE_INTERVAL_NS) return
        lastExposureNs = now
        val expNs = result.get(TotalCaptureResult.SENSOR_EXPOSURE_TIME) ?: return
        val iso = result.get(TotalCaptureResult.SENSOR_SENSITIVITY) ?: 0
        sink.onExposure(expNs, iso)
      }
    }

  private fun onSurfaceRequest(request: SurfaceRequest) {
    request.setTransformationInfoListener(ContextCompat.getMainExecutor(context)) { info ->
      encoder.rotationDegrees = info.rotationDegrees
    }
    val surface = startEncoder(request.resolution)
    if (surface == null) {
      request.willNotProvideSurface()
      return
    }
    request.provideSurface(surface, ContextCompat.getMainExecutor(context)) { result ->
      encoder.onSurfaceReturned(result.surface)
    }
  }

  private fun analyze(image: ImageProxy) {
    try {
      val interval = analysisIntervalNs
      if (interval < 0) return
      val now = SystemClock.elapsedRealtimeNanos()
      val aSink = analysisSink
      val lSink = lumaSink
      if (aSink != null && now - lastAnalysisNs >= interval) {
        lastAnalysisNs = now
        aSink.onFrame(image)
      }
      if (lSink != null && now - lastLumaNs >= LUMA_INTERVAL_NS) {
        lastLumaNs = now
        val plane = image.planes[0]
        lSink.onLuma(
          yPlane = plane.buffer,
          width = image.width,
          height = image.height,
          rowStride = plane.rowStride,
          pixelStride = plane.pixelStride,
          rotationDegrees = image.imageInfo.rotationDegrees,
        )
      }
    } catch (t: Throwable) {
      Log.w(TAG, "analysis sink failed", t)
    } finally {
      image.close()
    }
  }

  /**
   * Sensor timestamps are already `elapsedRealtimeNanos` when the source is REALTIME (S0.3 found
   * that on all tested phones). UNKNOWN means `nanoTime`, so shift video onto the realtime clock to
   * line up with audio, GPS and the G-sensor.
   */
  private fun rebaseTimestamps(info: Camera2CameraInfo) {
    val source = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
    encoder.ptsOffsetUs =
      if (source == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) {
        0
      } else {
        (SystemClock.elapsedRealtimeNanos() - System.nanoTime()) / 1_000
      }
    Log.i(TAG, "timestamp source=$source offsetUs=${encoder.ptsOffsetUs}")
  }

  /** Without an aspect strategy CameraX defaults to 4:3 and picks 1440x1080/1280x960 for "1080p". */
  private fun selectorFor(size: Size, aspect: AspectRatioStrategy): ResolutionSelector =
    ResolutionSelector.Builder()
      .setAspectRatioStrategy(aspect)
      .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
      .build()

  private fun cameraErrorText(code: Int): String =
    when (code) {
      CameraState.ERROR_CAMERA_IN_USE,
      CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Camera is in use by another app"
      CameraState.ERROR_CAMERA_DISABLED -> "Camera is disabled by policy"
      CameraState.ERROR_CAMERA_FATAL_ERROR -> "Camera failed; restart the phone"
      CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "Camera blocked by Do Not Disturb"
      else -> "Camera error $code"
    }

  private companion object {
    const val TAG = "CameraCaptureEngine"
    const val ANALYSIS_W = 640
    const val ANALYSIS_H = 480
    const val LUMA_INTERVAL_NS = 200_000_000L // <= 5 fps for motion detection
    const val EXPOSURE_INTERVAL_NS = 500_000_000L // ~2 Hz AE telemetry
    const val NIGHT_EV_BOOST = 1.0 // +1 EV in EXPOSURE / CAPPED rungs
  }
}
