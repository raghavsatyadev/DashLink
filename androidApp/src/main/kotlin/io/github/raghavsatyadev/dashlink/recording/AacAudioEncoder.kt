package io.github.raghavsatyadev.dashlink.recording

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/**
 * `AudioRecord` (mono PCM16) -> AAC-LC [bitrate] on its own thread. Timestamps count PCM frames
 * from an `elapsedRealtimeNanos` anchor, the same clock as the camera's REALTIME timestamps, so the
 * two tracks line up. While [muted] the PCM is zeroed: the track stays continuous and silent.
 */
class AacAudioEncoder(
  private val bus: SampleBus,
  private val bitrate: Int,
  private val muted: () -> Boolean,
  private val onError: (Throwable) -> Unit,
) {
  @Volatile private var running = false
  private var thread: Thread? = null

  /** False when the mic can't be opened (no permission, mic busy): record video-only. */
  @SuppressLint("MissingPermission")
  fun start(): Boolean {
    val record = openRecord() ?: return false
    val codec =
      try {
        MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
          configure(format(record.sampleRate), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
          start()
        }
      } catch (t: Throwable) {
        Log.e(TAG, "AAC encoder failed", t)
        record.release()
        return false
      }
    running = true
    thread = Thread({ loop(record, codec) }, "dashlink-audio").apply { start() }
    return true
  }

  fun stop() {
    running = false
    thread?.join(3_000)
    thread = null
  }

  @SuppressLint("MissingPermission")
  private fun openRecord(): AudioRecord? {
    for (source in listOf(MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.MIC)) {
      for (rate in listOf(48_000, 44_100)) {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) continue
        val record =
          runCatching {
              AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
            }
            .getOrNull() ?: continue
        if (record.state == AudioRecord.STATE_INITIALIZED) return record
        record.release()
      }
    }
    Log.w(TAG, "no usable AudioRecord")
    return null
  }

  private fun format(sampleRate: Int) =
    MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
      setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
      setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
      setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES * 2)
    }

  private fun loop(record: AudioRecord, codec: MediaCodec) {
    val rate = record.sampleRate
    val info = MediaCodec.BufferInfo()
    var anchorUs = -1L
    var frames = 0L
    try {
      record.startRecording()
      while (running) {
        val inIdx = codec.dequeueInputBuffer(10_000)
        if (inIdx >= 0) {
          val buf = codec.getInputBuffer(inIdx)!!
          buf.clear()
          val read = record.read(buf, minOf(buf.capacity(), CHUNK_BYTES))
          if (read > 0) {
            if (anchorUs < 0) anchorUs = SystemClock.elapsedRealtimeNanos() / 1000 - framesToUs(read / 2L, rate)
            if (muted()) {
              buf.position(0)
              repeat(read) { buf.put(0) }
            }
            codec.queueInputBuffer(inIdx, 0, read, anchorUs + framesToUs(frames, rate), 0)
            frames += read / 2
          } else if (read < 0) {
            codec.queueInputBuffer(inIdx, 0, 0, 0, 0)
            if (running) onError(IllegalStateException("AudioRecord.read failed ($read)"))
            break
          } else {
            codec.queueInputBuffer(inIdx, 0, 0, 0, 0)
          }
        }
        drain(codec, info, rate)
      }
      // End of stream: flush what the encoder still holds.
      val eosIdx = codec.dequeueInputBuffer(50_000)
      if (eosIdx >= 0) {
        codec.queueInputBuffer(eosIdx, 0, 0, anchorUs.coerceAtLeast(0) + framesToUs(frames, rate), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
      }
      val deadline = SystemClock.elapsedRealtime() + 1_000
      while (SystemClock.elapsedRealtime() < deadline && !drain(codec, info, rate)) Thread.sleep(5)
    } catch (t: Throwable) {
      if (running) onError(t)
      Log.e(TAG, "audio loop failed", t)
    } finally {
      runCatching { record.stop() }
      record.release()
      runCatching { codec.stop() }
      codec.release()
    }
  }

  /** Drains encoded output; true once end-of-stream has been seen. */
  @OptIn(UnstableApi::class)
  private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, rate: Int): Boolean {
    while (true) {
      val idx = codec.dequeueOutputBuffer(info, 0)
      when {
        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
          val csd = codec.outputFormat.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } }
          val format =
            Format.Builder()
              .setSampleMimeType(MimeTypes.AUDIO_AAC)
              .setSampleRate(rate)
              .setChannelCount(1)
              .setAverageBitrate(bitrate)
              .setInitializationData(listOfNotNull(csd))
              .build()
          bus.publishFormat(TrackKind.AUDIO, format)
        }
        idx >= 0 -> {
          val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
          if (!config && info.size > 0) {
            val buf = codec.getOutputBuffer(idx)!!
            val data = ByteArray(info.size)
            buf.position(info.offset)
            buf.get(data, 0, info.size)
            bus.publish(EncodedSample(TrackKind.AUDIO, data, info.presentationTimeUs, keyFrame = true))
          }
          val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
          codec.releaseOutputBuffer(idx, false)
          if (eos) return true
        }
      }
    }
  }

  private fun framesToUs(frames: Long, rate: Int): Long = frames * 1_000_000L / rate

  private companion object {
    const val TAG = "AacAudioEncoder"
    /** ~21 ms of 48 kHz mono PCM16 per input buffer (1024 AAC frames). */
    const val CHUNK_BYTES = 2048
  }
}
