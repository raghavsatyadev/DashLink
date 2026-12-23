package io.github.raghavsatyadev.dashlink.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import io.github.raghavsatyadev.dashlink.survival.GovernorState
import io.github.raghavsatyadev.dashlink.telemetry.TelemetrySample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One recording run, owned by `DashcamService`: recovery, then camera -> encoder -> bus ->
 * [SegmentWriter] + [EncodedRing] (plus optional concurrent [CabinRecorder]), with [PipelinePlan]
 * driving driving/parking/night/thermal/dual-cam settings. Public methods run on the main thread;
 * [SegmentHost] callbacks arrive on the bus thread.
 */
class RecordingSession(
  private val context: Context,
  private val owner: LifecycleOwner,
  private val scope: CoroutineScope,
  private val config: StateFlow<RecordingConfig>,
  private val status: MutableStateFlow<RecordingStatus>,
) {
  private val dao = SegmentIndexDb.get(context).segments()
  private val quota = StorageQuotaManager(context, dao) { config.value }
  private val recovery = PartRecovery(dao)

  /** All DB writes in order (open row before closed row) without blocking the bus thread. */
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  private val dbDispatcher = Dispatchers.IO.limitedParallelism(1)

  /** Own scope so the final segment's row survives the service scope being cancelled on stop. */
  private val dbScope = CoroutineScope(SupervisorJob() + dbDispatcher)
  private val pipelineLock = Mutex()
  private val restarts = RestartGuard(scope)
  private val watchdog =
    VideoSampleWatchdog(scope, { status.value.state }) {
      Log.w(TAG, "no encoded video samples arriving; marking camera unavailable")
      status.update { it.copy(state = DashcamState.IDLE, dualCameraActive = false, message = "Not recording: camera unavailable") }
      scheduleRestart("camera unavailable")
    }

  private val ledger =
    SegmentLedger(
      dao = dao,
      quota = quota,
      db = dbScope,
      status = status,
      config = { config.value },
      camera = { pipeline?.camera?.cameraId.orEmpty() },
      codec = { pipeline?.choice?.codec ?: VideoCodec.H264 },
      nextSegmentBytes = { (pipeline?.encoder?.bitrate ?: 0).toLong() / 8 * config.value.segmentSeconds },
    )
  private val ring = EncodedRing(ledger) { RingSlab.sizeFor(context, config.value.profile) }
  private val segmentHost =
    SessionSegmentHost(
      quota = quota,
      ledger = ledger,
      currentState = { pipeline?.plan?.state ?: status.value.state },
      cameraIdProvider = { pipeline?.camera?.cameraId.orEmpty() },
      codecProvider = { pipeline?.choice?.codec ?: VideoCodec.H264 },
      sessionGroupIdProvider = { sessionGroupId },
      onSyncFrame = ::handleSyncFrameRequest,
      onError = ::onPipelineError,
    )

  private var pipeline: ActivePipeline? = null
  private var sessionGroupId: String = ""
  private var activeCodecConfig: VideoCodec? = null
  private var activeSegmentSeconds: Int = 0
  private var activeAudioEnabled: Boolean = false
  private var governor = GovernorState()
  private var parked = false
  private var nightOn = false

  /** Set when the next boundary should restart at a different profile (thermal T2 <-> normal). */
  @Volatile private var profileChangePending = false
  private var forcedProfile: VideoProfile? = null
  private var running = false
  @Volatile var isGivenUp = false
    private set

  /** Extra sinks attached to every pipeline this session builds (in addition to [EncodedRing]). */
  val extraSinks = mutableListOf<SampleSink>()

  /** Telemetry sidecar sink written when any loop, parking, or event clip closes. */
  var sidecars: SidecarSink?
    get() = ledger.sidecars
    set(value) {
      ledger.sidecars = value
    }

  @Volatile
  var analysisSink: AnalysisSink? = null
    set(value) { field = value; pipeline?.camera?.analysisSink = value }

  @Volatile
  var lumaSink: LumaSink? = null
    set(value) { field = value; pipeline?.camera?.lumaSink = value }

  @Volatile
  var exposureSink: ExposureSink? = null
    set(value) { field = value; pipeline?.camera?.exposureSink = value }

  @Volatile var telemetrySample: (() -> TelemetrySample)? = null

  suspend fun start() {
    val recovered =
      withContext(Dispatchers.IO) {
        quota.refreshRoot()
        val n = recovery.recoverAll(quota.allDirs())
        n to quota.ensureSpace(0)
      }
    val now = System.currentTimeMillis()
    sessionGroupId = ActivePipeline.newSessionGroupId(now)
    status.update {
      it.copy(
        sessionStartEpochMs = now,
        recoveredSegments = recovered.first,
        storage = recovered.second,
        micMuted = config.value.micMuted,
        segmentsWritten = 0,
        eventsSaved = 0,
        eventRecording = false,
        dualCameraActive = false,
      )
    }
    running = true
    applyState(force = true)
  }

  suspend fun stop() {
    running = false
    isGivenUp = false
    watchdog.stop()
    restarts.cancel()
    stopPipeline()
    dbScope.coroutineContext.job.children.toList().joinAll()
    dbScope.cancel()
    markIdle()
  }

  fun stopImmediate() {
    running = false
    isGivenUp = false
    watchdog.stop()
    restarts.cancel()
    val p = pipeline
    pipeline = null
    profileChangePending = false
    p?.stopImmediate()
    ledger.drainBlocking(DB_DRAIN_MS)
    dbScope.cancel()
    markIdle()
  }

  private fun markIdle() {
    status.update {
      it.copy(
        state = DashcamState.IDLE,
        sessionStartEpochMs = 0,
        activeProfile = null,
        videoSize = "",
        night = null,
        eventRecording = false,
        dualCameraActive = false,
      )
    }
  }

  /** Called on SD card eject/unmount so the next pipeline start switches back to mounted storage. */
  fun onStorageChanged() {
    if (running) scheduleRestart("storage unmounted")
  }

  /** Called by the service whenever the governor state changes. */
  suspend fun onGovernor(state: GovernorState) {
    val previous = governor
    governor = state
    status.update {
      it.copy(
        tier = state.tier,
        batteryPercent = state.batteryPercent,
        batteryTempC = state.batteryTempC,
        charging = state.charging,
      )
    }
    if (running) applyState(force = state.tier != previous.tier || state.batteryLow != previous.batteryLow)
  }

  /** Switches between driving and parked modes without counting toward `MAX_RESTARTS`. */
  suspend fun setParked(parked: Boolean) {
    if (this.parked == parked) return
    this.parked = parked
    status.update { it.copy(parked = parked) }
    Log.i(TAG, "parked=$parked")
    if (running) applyState(force = true, immediateShapeChange = true)
  }

  /** Switches night mode on/off; live-retunes bitrate and camera tuning without rebinding. */
  suspend fun setNight(night: Boolean) {
    if (this.nightOn == night) return
    this.nightOn = night
    Log.i(TAG, "night=$night")
    if (running) applyState(force = true)
  }

  /** Reacts to remote or local [RecordingConfig] edits while a session is active. */
  suspend fun onConfigChanged() {
    if (!running) return
    val cfg = config.value
    val structural =
      pipeline != null &&
        (cfg.codec != activeCodecConfig ||
          cfg.segmentSeconds != activeSegmentSeconds ||
          cfg.audioEnabled != activeAudioEnabled)
    if (structural) {
      rebuild("config changed")
    } else {
      applyState(force = true, immediateShapeChange = true)
    }
  }

  /** Saves a locked pre+post event clip around now. Safe from any thread. */
  fun triggerEvent(reason: EventReason) {
    if (!running) return
    ring.triggerEvent(reason)
  }

  /** String-tag overload (`"impact"`, `"motion"`, `"manual"`, `"wake"`). Safe from any thread. */
  fun triggerEvent(reason: String) = triggerEvent(ActivePipeline.parseEventReason(reason))

  /** Cleanly rebuilds the pipeline for mode/config/profile changes without tripping `MAX_RESTARTS`. */
  suspend fun rebuild(reason: String) {
    Log.i(TAG, "rebuilding pipeline: $reason")
    stopPipeline()
    withContext(Dispatchers.IO) { quota.refreshRoot() }
    if (running) applyState(force = true)
  }

  private suspend fun applyState(force: Boolean = false, immediateShapeChange: Boolean = false) {
    val g = governor
    val pause =
      when {
        g.tier == ThermalTier.T3 -> DashcamState.PAUSED_THERMAL
        g.batteryLow -> DashcamState.PAUSED_BATTERY
        else -> null
      }
    if (pause != null) {
      if (pipeline != null) Log.w(TAG, "pausing: $pause")
      stopPipeline()
      status.update { it.copy(state = pause, activeProfile = null, videoSize = "", night = null, dualCameraActive = false) }
      return
    }
    val plan = PipelinePlan.of(config.value, parked, g.tier, nightOn, forcedProfile)
    if (plan == null) {
      if (pipeline != null) Log.i(TAG, "parked mode OFF: releasing camera")
      stopPipeline()
      status.update {
        it.copy(
          state = DashcamState.PARKED_OFF,
          activeProfile = null,
          videoSize = "",
          night = null,
          dualCameraActive = false,
          message = "",
        )
      }
      return
    }
    val active = pipeline
    if (active == null) {
      startPipeline(plan)
      return
    }
    val current = active.plan
    if (current.shape() != plan.shape()) {
      // Thermal profile/overlay steps wait for the next clip so they never cut one short.
      val canWait =
        current.state == plan.state && current.writeMode == plan.writeMode && current.dualCamera == plan.dualCamera
      if (canWait && !immediateShapeChange) {
        tuneLive(active, plan)
      } else {
        rebuild("plan change ${current.state} -> ${plan.state}")
      }
      return
    }
    if (force || current != plan) tuneLive(active, plan)
  }

  private fun tuneLive(active: ActivePipeline, plan: PipelinePlan) {
    val tier = governor.tier
    val nightLadder = active.tuneLive(plan, tier, nightOn, config.value.nightShutterCap)
    profileChangePending = active.needsBoundaryRebuild(plan)
    status.update { it.copy(state = plan.state, tier = tier, night = nightLadder) }
  }

  private suspend fun startPipeline(plan: PipelinePlan) =
    pipelineLock.withLock {
      if (pipeline != null) return@withLock
      val cfg = config.value
      val selected = EncoderSelector.select(cfg.codec, plan.profile)
      if (selected == null) {
        status.update { it.copy(state = DashcamState.IDLE, message = "No usable video encoder on this phone") }
        return@withLock
      }
      activeCodecConfig = cfg.codec
      activeSegmentSeconds = cfg.segmentSeconds
      activeAudioEnabled = cfg.audioEnabled
      val newBus = SampleBus(::onPipelineError)
      val audioWanted = cfg.audioEnabled && plan.writeMode != WriteMode.KEYFRAMES && granted(Manifest.permission.RECORD_AUDIO)
      val newWriter = SegmentWriter(segmentHost, cfg.segmentSeconds * 1000L, cfg.fragmentMs, audioWanted, plan.writeMode)
      newBus.addSink(newWriter)
      newBus.addSink(ring.newSink())
      newBus.addSink(watchdog)
      extraSinks.forEach(newBus::addSink)
      val enc = VideoAudioEncoder(newBus, ::onPipelineError)
      if (audioWanted && !enc.startAudio(cfg.audioBitrate) { config.value.micMuted }) {
        newBus.post { newWriter.expectAudio = false }
      }
      val cam = CameraCaptureEngine(context, owner, enc, { size -> startEncoder(enc, selected, plan, size) }, ::onCameraError)
      cam.analysisSink = analysisSink
      cam.lumaSink = lumaSink
      cam.exposureSink = exposureSink
      val activeOverlay =
        if (plan.overlay) telemetrySample?.let { provider -> TelemetryOverlay(provider) { config.value } } else null
      val cabin =
        if (plan.dualCamera && DualCamSupport.isSupported(context)) {
          CabinRecorder(context, quota, ledger, cfg.codec, cfg.segmentSeconds, cfg.fragmentMs, sessionGroupId)
        } else {
          null
        }
      val active = ActivePipeline(newBus, newWriter, enc, cam, activeOverlay, cabin, selected, plan)
      pipeline = active
      val tier = governor.tier
      val bound =
        runCatching { cam.bind(selected.profile, plan.fps, ActivePipeline.analysisFpsFor(tier), activeOverlay?.effect, cabin) }
          .onFailure { Log.e(TAG, "bind", it) }
      if (bound.getOrDefault(false) != true) {
        val msg = if (bound.isFailure) "Camera failed to start" else "No camera on this phone"
        withContext(NonCancellable) {
          pipeline = null
          profileChangePending = false
          active.abortBind()
        }
        (bound.exceptionOrNull() as? CancellationException)?.let { throw it }
        status.update { it.copy(state = DashcamState.IDLE, dualCameraActive = false, message = msg) }
        scheduleRestart(msg)
        return@withLock
      }
      if (!cam.dualCameraActive && cabin != null) {
        withContext(Dispatchers.IO) { cabin.stop() }
        active.cabin = null
      }
      val nightLadder = cam.resolveNightLadder(nightOn, cfg.nightShutterCap)
      cam.setTuning(CaptureTuning(fps = plan.fps, night = nightLadder, warm = tier >= ThermalTier.T1))
      watchdog.start()
      val fallback = selected.codec != cfg.codec || selected.profile != plan.profile
      status.update {
        it.copy(
          state = plan.state,
          activeProfile = selected.profile,
          activeCodec = selected.codec,
          encoderName = selected.codecName,
          cameraId = cam.cameraId,
          micMuted = cfg.micMuted,
          night = nightLadder,
          dualCameraActive = cam.dualCameraActive,
          message = if (fallback) "Using ${selected.codec.label} ${selected.profile.label} on this phone" else "",
        )
      }
    }

  /** Runs on the main thread from CameraX; null makes the session retry one profile lower. */
  private fun startEncoder(enc: VideoAudioEncoder, selected: EncoderChoice, plan: PipelinePlan, size: Size): Surface? {
    if (enc.size != null) {
      Log.w(TAG, "second surface request at $size; restarting pipeline")
      scheduleRestart("surface re-request")
      return null
    }
    return try {
      if (!EncoderSelector.supports(selected, size.width, size.height, plan.fps)) error("encoder can't do $size")
      enc.startVideo(selected, size.width, size.height, plan.fps, plan.bitrate).also {
        status.update { st -> st.copy(videoSize = "${size.width}x${size.height}") }
      }
    } catch (t: Throwable) {
      Log.e(TAG, "encoder start at $size failed", t)
      if (selected.profile == VideoProfile.FHD) {
        forcedProfile = VideoProfile.HD
        scheduleRestart("FHD encoder failed")
      } else {
        status.update { it.copy(state = DashcamState.IDLE, dualCameraActive = false, message = "Video encoder failed to start") }
        scheduleRestart("HD encoder failed")
      }
      null
    }
  }

  private suspend fun stopPipeline() =
    pipelineLock.withLock {
      watchdog.stop()
      val active = pipeline ?: return@withLock
      pipeline = null
      profileChangePending = false
      active.stop()
    }

  private suspend fun restartPipeline() {
    stopPipeline()
    withContext(Dispatchers.IO) { quota.refreshRoot() }
    if (running) applyState(force = true)
  }

  /** Resumes immediately after a restart give-up (explicit user start or slow retry). */
  suspend fun resumeAfterGiveUp() {
    if (!isGivenUp) return
    restarts.reset()
    isGivenUp = false
    running = true
    status.update { it.copy(sessionStartEpochMs = System.currentTimeMillis(), message = "") }
    restartPipeline()
  }

  private fun scheduleRestart(reason: String) {
    restarts.schedule(
      reason = reason,
      onGiveUp = { count, why ->
        Log.e(TAG, "giving up after $count restarts ($why)")
        running = false
        isGivenUp = true
        stopPipeline()
        status.update {
          it.copy(
            state = DashcamState.IDLE,
            sessionStartEpochMs = 0,
            dualCameraActive = false,
            message = "Recorder keeps failing ($why). Retrying shortly…",
          )
        }
      },
      onRestart = { why ->
        Log.w(TAG, "restarting pipeline: $why")
        restartPipeline()
      },
      onSlowRetry = { why ->
        if (isGivenUp) {
          Log.w(TAG, "slow retry after give-up: $why")
          resumeAfterGiveUp()
        }
      },
    )
  }

  private fun onPipelineError(t: Throwable) {
    Log.e(TAG, "pipeline error", t)
    val reason = t.message ?: t.javaClass.simpleName
    status.update { it.copy(message = "Recorder error: $reason") }
    scheduleRestart(reason)
  }

  private fun onCameraError(message: String) {
    status.update { it.copy(message = message) }
  }

  private fun granted(permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

  private fun handleSyncFrameRequest() {
    if (profileChangePending) {
      profileChangePending = false
      scope.launch { rebuild("thermal profile change") }
    } else {
      pipeline?.encoder?.requestSyncFrame()
    }
  }

  private companion object {
    const val TAG = "RecordingSession"
    /** onDestroy runs on the main thread, so the wait for the last index rows stays short. */
    const val DB_DRAIN_MS = 1_500L
  }
}
