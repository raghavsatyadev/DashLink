package io.github.raghavsatyadev.dashlink.recording

import android.util.Log
import androidx.media3.common.Format
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the segment writer needs from the session (all called on the bus thread). */
interface SegmentHost {
  /** Folder for a new segment of [category]; null if no storage is usable. */
  fun directoryFor(category: SegmentCategory): File?

  /** Category for the next segment (LOOP while driving, PARKING while parked). */
  fun currentCategory(): SegmentCategory

  fun cameraId(): String

  fun codec(): VideoCodec

  /** Shared across sibling front + cabin clips recorded together; blank for single-cam. */
  fun sessionGroupId(): String = ""

  /** Ask the encoder for an IDR now so the boundary lands close to the target. */
  fun requestSyncFrame()

  fun onSegmentOpened(segment: OpenSegment)

  fun onSegmentClosed(record: SegmentRecord)

  fun onWriterError(error: Throwable)
}

/** What the loop writer keeps: everything, one keyframe a second (time-lapse), or nothing (RAM only). */
enum class WriteMode {
  ALL,
  KEYFRAMES,
  NONE,
}

/**
 * Cuts the encoded streams into fMP4 segments of [segmentMs]. A segment starts on a video keyframe;
 * a sync frame is requested [SYNC_LEAD_MS] before the boundary and the cut happens on the first
 * keyframe at or after it (S0.2: encoders honor the request late, so expect up to ~1 s overshoot).
 * After a cut, audio older than the new segment's first keyframe still goes to the old segment, so
 * the boundary has no audio gap; the old one is finalized when audio catches up.
 */
class SegmentWriter(
  private val host: SegmentHost,
  private val segmentMs: Long,
  private val fragmentMs: Long,
  /** Whether an audio track is expected; segments wait for its format before opening. */
  expectAudio: Boolean,
  /** Parking modes: [WriteMode.KEYFRAMES] keeps ~1 fps video only, [WriteMode.NONE] writes no files. */
  private val mode: WriteMode = WriteMode.ALL,
) : SampleSink {
  /** Cleared (on the bus thread) when the mic fails to start, so segments open video-only. */
  @Volatile var expectAudio: Boolean = expectAudio
  private var videoFormat: Format? = null
  private var audioFormat: Format? = null
  private var current: OpenSegment? = null
  private var draining: OpenSegment? = null
  private var syncRequested = false

  override fun onFormat(track: TrackKind, format: Format) {
    when (track) {
      TrackKind.VIDEO -> videoFormat = format
      TrackKind.AUDIO -> audioFormat = format
    }
  }

  override fun onSample(sample: EncodedSample) {
    if (mode == WriteMode.NONE) return
    if (mode == WriteMode.KEYFRAMES && !(sample.track == TrackKind.VIDEO && sample.keyFrame)) return
    when (sample.track) {
      TrackKind.VIDEO -> onVideo(sample)
      TrackKind.AUDIO -> onAudio(sample)
    }
  }

  private fun onVideo(sample: EncodedSample) {
    val seg = current
    if (seg == null) {
      if (sample.keyFrame && formatsReady()) current = open(sample)?.also { it.writeVideo(sample) }
      return
    }
    val elapsedMs = (sample.ptsUs - seg.basePtsUs) / 1000
    if (!syncRequested && elapsedMs >= segmentMs - SYNC_LEAD_MS) {
      syncRequested = true
      host.requestSyncFrame()
    }
    if (sample.keyFrame && elapsedMs >= segmentMs) {
      // A previous segment still draining audio is done now: its audio window has closed.
      draining?.let(::close)
      draining = if (seg.hasAudio) seg else null
      if (!seg.hasAudio) close(seg)
      current = open(sample)
      current?.writeVideo(sample)
      return
    }
    seg.writeVideo(sample)
  }

  private fun onAudio(sample: EncodedSample) {
    draining?.let { old ->
      val cur = current
      if (cur == null || sample.ptsUs < cur.basePtsUs) {
        old.writeAudio(sample)
        return
      }
      close(old)
      draining = null
    }
    current?.writeAudio(sample)
  }

  override fun onFlush() {
    draining?.let(::close)
    draining = null
    current?.let(::close)
    current = null
    syncRequested = false
    videoFormat = null
    audioFormat = null
  }

  private fun formatsReady(): Boolean = videoFormat != null && (!audioTrackWanted() || audioFormat != null)

  private fun audioTrackWanted(): Boolean = expectAudio && mode == WriteMode.ALL

  private fun open(first: EncodedSample): OpenSegment? {
    syncRequested = false
    val category = host.currentCategory()
    val dir = host.directoryFor(category)
    if (dir == null) {
      host.onWriterError(IOException("Storage directory unavailable for $category"))
      return null
    }
    val now = System.currentTimeMillis()
    val camera = host.cameraId()
    val id = if (camera.startsWith("cam")) "${stamp(now)}_$camera" else "${stamp(now)}_cam$camera"
    return try {
      OpenSegment(
          id = id,
          partFile = File(dir, "$id.mp4${OpenSegment.PART_SUFFIX}"),
          category = category,
          startEpochMs = now,
          basePtsUs = first.ptsUs,
          cameraId = camera,
          codec = host.codec(),
          videoFormat = videoFormat!!,
          audioFormat = if (audioTrackWanted()) audioFormat else null,
          fragmentMs = fragmentMs,
          sessionGroupId = host.sessionGroupId(),
        )
        .also(host::onSegmentOpened)
    } catch (t: Throwable) {
      Log.e(TAG, "open segment failed", t)
      host.onWriterError(t)
      null
    }
  }

  private fun close(seg: OpenSegment) {
    if (seg.videoSamples == 0) {
      seg.abort()
      return
    }
    try {
      host.onSegmentClosed(seg.finish())
    } catch (t: Throwable) {
      // The .part stays on disk; boot recovery will salvage its complete fragments.
      Log.e(TAG, "finalize ${seg.id} failed", t)
      host.onWriterError(t)
    }
  }

  private fun stamp(epochMs: Long): String = synchronized(FORMAT) { FORMAT.format(Date(epochMs)) }

  private companion object {
    const val TAG = "SegmentWriter"
    const val SYNC_LEAD_MS = 300L
    val FORMAT = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
  }
}
