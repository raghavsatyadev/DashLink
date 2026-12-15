package io.github.raghavsatyadev.dashlink.recording

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The single long-lived hardware video encoder (surface input from CameraX) plus the optional AAC
 * track. One instance runs for a whole recording run: segments are cut by [SegmentWriter] on
 * keyframes, never by restarting the codec. Output goes to the [SampleBus] as copied samples.
 */
class VideoAudioEncoder(private val bus: SampleBus, private val onError: (Throwable) -> Unit) {
  private var thread: HandlerThread? = null
  private var codec: MediaCodec? = null
  private var inputSurface: Surface? = null
  private var eos = CountDownLatch(1)
  private var audio: AacAudioEncoder? = null
  private var choice: EncoderChoice? = null
  private var fps = 30
  private var surfaceReturned = false

  /** Clockwise rotation written into the track header (from CameraX transformation info). */
  @Volatile var rotationDegrees: Int = 0

  /** Size the encoder runs at while started (CameraX may re-request the same surface). */
  var size: Pair<Int, Int>? = null
    private set

  val surface: Surface?
    get() = inputSurface

  /** Added to every video PTS so it lands on the `elapsedRealtime` clock (see camera engine). */
  @Volatile var ptsOffsetUs: Long = 0
  private var ptsCalibrated = false

  @Volatile var bitrate: Int = 0
    private set

  val encoderName: String
    get() = choice?.codecName.orEmpty()

  /**
   * Configures and starts the video encoder at the size CameraX granted; returns its input
   * surface. `KEY_I_FRAME_INTERVAL = 1` keeps fragments ~1 s so a crash loses at most ~1-2 s.
   */
  @Synchronized
  fun startVideo(choice: EncoderChoice, width: Int, height: Int, fps: Int, bitrate: Int): Surface {
    releaseSurface()
    surfaceReturned = false
    ptsCalibrated = false
    this.choice = choice
    this.fps = fps
    this.bitrate = bitrate
    eos = CountDownLatch(1)
    val format =
      MediaFormat.createVideoFormat(choice.mime, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        // Surface input with no new frame (static scene, dropped frames) still yields ~1 fps output.
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L)
      }
    val ht = HandlerThread("dashlink-venc").apply { start() }
    var mc: MediaCodec? = null
    var surface: Surface? = null
    try {
      mc = MediaCodec.createByCodecName(choice.codecName)
      mc.setCallback(callback, Handler(ht.looper))
      mc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
      surface = mc.createInputSurface()
      mc.start()
      thread = ht
      codec = mc
      inputSurface = surface
      size = width to height
      Log.i(TAG, "video ${choice.codecName} ${width}x$height@$fps ${bitrate / 1000} kbps")
      return surface
    } catch (t: Throwable) {
      runCatching { surface?.release() }
      runCatching { mc?.release() }
      ht.quitSafely()
      thread = null
      throw t
    }
  }

  /** Starts AAC capture; false if the mic is unavailable (the run continues video-only). */
  fun startAudio(bitrate: Int, muted: () -> Boolean): Boolean {
    val enc = AacAudioEncoder(bus, bitrate, muted, onError)
    if (!enc.start()) return false
    audio = enc
    return true
  }

  /** Asks for an IDR now (segment boundary coming up); S0.2 shows encoders honor this late. */
  fun requestSyncFrame() {
    runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
  }

  /** Live bitrate change (thermal T1 step-down); takes effect within a few frames. */
  fun setBitrate(bps: Int) {
    if (bps == bitrate) return
    bitrate = bps
    runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) }) }
  }

  /** Stops audio, ends the video stream and waits for the last samples to reach the bus. */
  @Synchronized
  fun stop() {
    audio?.stop()
    audio = null
    val mc = codec ?: return
    runCatching { mc.signalEndOfInputStream() }
    if (!eos.await(2, TimeUnit.SECONDS)) Log.w(TAG, "video EOS timeout")
    runCatching { mc.stop() }
    mc.release()
    codec = null
    size = null
    thread?.quitSafely()
    thread = null
    // The camera may still be drawing into the surface; release it once CameraX hands it back.
    if (surfaceReturned) releaseSurface()
  }

  /** CameraX is done with the input surface (provideSurface result). */
  @Synchronized
  fun onSurfaceReturned(returned: Surface) {
    if (returned !== inputSurface) {
      returned.release()
      return
    }
    surfaceReturned = true
    if (codec == null) releaseSurface()
  }

  private fun releaseSurface() {
    inputSurface?.release()
    inputSurface = null
  }

  private val callback =
    object : MediaCodec.Callback() {
      override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

      override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        try {
          val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
          if (!config && info.size > 0) {
            if (!ptsCalibrated) {
              ptsCalibrated = true
              val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
              val shifted = info.presentationTimeUs + ptsOffsetUs
              if (kotlin.math.abs(shifted - nowUs) > 500_000L) {
                // OEM HAL reported REALTIME but delivered CLOCK_MONOTONIC / offset surface PTS.
                ptsOffsetUs = nowUs - info.presentationTimeUs
                Log.i(TAG, "rebased video PTS by ${ptsOffsetUs / 1000L} ms onto elapsedRealtime")
              }
            }
            val buf = codec.getOutputBuffer(index)!!
            val data = ByteArray(info.size)
            buf.position(info.offset)
            buf.get(data, 0, info.size)
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            bus.publish(EncodedSample(TrackKind.VIDEO, data, info.presentationTimeUs + ptsOffsetUs, key))
          }
          codec.releaseOutputBuffer(index, false)
        } catch (t: IllegalStateException) {
          Log.w(TAG, "output after stop", t)
        }
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos.countDown()
      }

      override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
        Log.e(TAG, "codec error", e)
        eos.countDown()
        this@VideoAudioEncoder.onError(e)
      }

      override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
        bus.publishFormat(TrackKind.VIDEO, toMedia3(format))
      }
    }

  @OptIn(UnstableApi::class)
  private fun toMedia3(format: MediaFormat): Format {
    val csd =
      listOfNotNull(format.getByteBuffer("csd-0"), format.getByteBuffer("csd-1")).map { b ->
        ByteArray(b.remaining()).also { b.duplicate().get(it) }
      }
    val mime = if (choice?.codec == VideoCodec.H265) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
    return Format.Builder()
      .setSampleMimeType(mime)
      .setWidth(format.getInteger(MediaFormat.KEY_WIDTH))
      .setHeight(format.getInteger(MediaFormat.KEY_HEIGHT))
      .setFrameRate(fps.toFloat())
      .setRotationDegrees(rotationDegrees)
      .setAverageBitrate(bitrate)
      .setInitializationData(csd)
      .build()
  }

  private companion object {
    const val TAG = "VideoAudioEncoder"
  }
}
