package io.github.raghavsatyadev.dashlink.recording

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Everything owned by one active camera+encoder run (road camera plus optional concurrent
 * [CabinRecorder]). Keeping teardown in one place guarantees camera unbind -> encoder EOS ->
 * bus flush -> cabin drain -> resource release always run in order.
 */
internal class ActivePipeline(
  val bus: SampleBus,
  val writer: SegmentWriter,
  val encoder: VideoAudioEncoder,
  val camera: CameraCaptureEngine,
  val overlay: TelemetryOverlay?,
  var cabin: CabinRecorder?,
  val choice: EncoderChoice,
  var plan: PipelinePlan,
) {
  /** What the encoder and effects were built with; [plan] moves on with live retunes. */
  private val built = plan

  /** The profile or overlay [next] wants can't be retuned live: rebuild at the next clip boundary. */
  fun needsBoundaryRebuild(next: PipelinePlan): Boolean = next.profile != built.profile || next.overlay != built.overlay

  /** Applies live bitrate, analysis FPS and night/thermal tuning; returns the active night ladder. */
  fun tuneLive(next: PipelinePlan, tier: ThermalTier, nightOn: Boolean, shutterCap: Boolean): NightLadder? {
    encoder.setBitrate(next.bitrate)
    camera.setAnalysisFps(analysisFpsFor(tier))
    val nightLadder = camera.resolveNightLadder(nightOn, shutterCap)
    camera.setTuning(CaptureTuning(fps = next.fps, night = nightLadder, warm = tier >= ThermalTier.T1))
    plan = next
    return nightLadder
  }

  /**
   * Graceful async stop: camera stops drawing, encoders drain to EOS, buses flush. Not cancellable,
   * so a Stop during a restart can't skip [release] and leak the camera.
   */
  suspend fun stop() =
    withContext(NonCancellable) {
      camera.unbind()
      withContext(Dispatchers.IO) {
        encoder.stop()
        bus.flush()
        cabin?.stop()
      }
      release()
    }

  /** Bounded synchronous teardown for `DashcamService.onDestroy()`. */
  fun stopImmediate() {
    runCatching { camera.unbind() }
    Thread(
        {
          runCatching { encoder.stop() }
          runCatching { bus.flush() }
          runCatching { cabin?.stop() }
        },
        "dashlink-teardown",
      )
      .apply {
        start()
        runCatching { join(2_500) }
      }
    release()
  }

  /** Releases camera, overlay and bus after encoders have stopped. */
  fun release() {
    camera.release()
    overlay?.close()
    bus.shutdown()
    cabin = null
  }

  /** Cleans up encoder, cabin and resources after a failed camera bind. */
  suspend fun abortBind() {
    withContext(Dispatchers.IO) {
      encoder.stop()
      cabin?.stop()
    }
    release()
  }

  companion object {
    private val GROUP_FORMAT = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun newSessionGroupId(epochMs: Long = System.currentTimeMillis()): String =
      synchronized(GROUP_FORMAT) { "grp_${GROUP_FORMAT.format(Date(epochMs))}" }

    /** Computes analysis FPS for [tier]: 10 at T0, 5 at T1, 0 (off) at T2+. */
    fun analysisFpsFor(tier: ThermalTier): Int =
      when (tier) {
        ThermalTier.T0 -> 10
        ThermalTier.T1 -> 5
        else -> 0
      }

    /** Parses a string event tag (`"impact"`, `"motion"`, `"manual"`, `"wake"`) into [EventReason]. */
    fun parseEventReason(reason: String): EventReason =
      EventReason.entries.firstOrNull {
        it.tag.equals(reason, ignoreCase = true) || it.name.equals(reason, ignoreCase = true)
      } ?: EventReason.MANUAL
  }
}
