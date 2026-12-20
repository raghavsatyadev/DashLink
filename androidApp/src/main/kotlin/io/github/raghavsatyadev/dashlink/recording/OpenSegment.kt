package io.github.raghavsatyadev.dashlink.recording

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.FragmentedMp4Muxer
import io.github.raghavsatyadev.dashlink.server.OffloadThrottle
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.DigestOutputStream
import java.security.MessageDigest

/**
 * One segment being written: `FragmentedMp4Muxer -> DigestOutputStream(SHA-256) -> buffer ->
 * FileOutputStream(<id>.mp4.part)`. The hash is built as bytes are written, so closing never
 * re-reads the file. [finish] closes the muxer, fsyncs, and atomically renames to `.mp4`.
 */
@OptIn(UnstableApi::class)
class OpenSegment(
  val id: String,
  val partFile: File,
  val category: SegmentCategory,
  val startEpochMs: Long,
  /** First video keyframe PTS; every sample is written relative to it. */
  val basePtsUs: Long,
  val cameraId: String,
  val codec: VideoCodec,
  videoFormat: Format,
  audioFormat: Format?,
  fragmentMs: Long,
  val sessionGroupId: String = "",
) {
  private val fileOut = FileOutputStream(partFile)
  private val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
  private val buffered = BufferedOutputStream(fileOut, 64 * 1024)
  private val out = DigestOutputStream(buffered, digest)
  // The muxer closes its stream on close(); keep the fd open so finish() can fsync before closing.
  private val muxerOut =
    object : FilterOutputStream(out) {
      override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

      override fun close() = flush()
    }
  private val muxer = FragmentedMp4Muxer.Builder(muxerOut).setFragmentDurationMs(fragmentMs).build()
  private val videoTrack = muxer.addTrack(videoFormat)
  private val audioTrack = audioFormat?.let { muxer.addTrack(it) }
  private var lastVideoPtsUs = basePtsUs
  private var lastAudioPtsUs = Long.MIN_VALUE
  private var lastSyncMs = System.currentTimeMillis()
  var videoSamples = 0
    private set

  val hasAudio: Boolean
    get() = audioTrack != null

  fun writeVideo(sample: EncodedSample) {
    val rel = sample.ptsUs - basePtsUs
    if (rel < 0) return
    val t0 = System.nanoTime()
    muxer.writeSampleData(videoTrack, ByteBuffer.wrap(sample.data), info(rel, sample))
    lastVideoPtsUs = maxOf(lastVideoPtsUs, sample.ptsUs)
    videoSamples++
    // Each keyframe starts a new fragment, so the previous one is on disk (in page cache): fsync it.
    if (sample.keyFrame) syncIfDue()
    OffloadThrottle.recorderWrites.record(System.nanoTime() - t0)
  }

  fun writeAudio(sample: EncodedSample) {
    val track = audioTrack ?: return
    val rel = sample.ptsUs - basePtsUs
    // Muxer needs strictly increasing timestamps per track.
    if (rel < 0 || sample.ptsUs <= lastAudioPtsUs) return
    val t0 = System.nanoTime()
    muxer.writeSampleData(track, ByteBuffer.wrap(sample.data), info(rel, sample))
    OffloadThrottle.recorderWrites.record(System.nanoTime() - t0)
    lastAudioPtsUs = sample.ptsUs
  }

  private fun info(relUs: Long, sample: EncodedSample) =
    BufferInfo(relUs, sample.data.size, if (sample.keyFrame) C.BUFFER_FLAG_KEY_FRAME else 0)

  private fun syncIfDue() {
    val now = System.currentTimeMillis()
    if (now - lastSyncMs < SYNC_INTERVAL_MS) return
    lastSyncMs = now
    out.flush()
    fileOut.fd.sync()
  }

  /** Writes the tail fragment + `mfra`, fsyncs, renames `.mp4.part` -> `.mp4`. */
  fun finish(): SegmentRecord {
    try {
      muxer.close()
    } finally {
      out.flush()
      fileOut.fd.sync()
      out.close()
    }
    val finalFile = File(partFile.parentFile, partFile.name.removeSuffix(PART_SUFFIX))
    if (!partFile.renameTo(finalFile)) throw IOException("rename failed: ${partFile.name}")
    return SegmentRecord(
      id = id,
      path = finalFile.absolutePath,
      category = category,
      startEpochMs = startEpochMs,
      durationMs = (lastVideoPtsUs - basePtsUs) / 1000,
      sizeBytes = finalFile.length(),
      sha256Hex = digest.digest().toHex(),
      locked = category == SegmentCategory.EVENT,
      cameraId = cameraId,
      codec = codec,
      recovered = false,
      sessionGroupId = sessionGroupId,
    )
  }

  /** Abandons the segment (encoder died before a single sample); the `.part` is removed. */
  fun abort() {
    runCatching { out.close() }
    partFile.delete()
  }

  /**
   * Closes a segment whose write failed but that already holds video. Whatever reached the disk is
   * fsynced and the `.part` stays, so [PartRecovery] can salvage it on the next start.
   */
  fun closeKeepPart() {
    runCatching { out.flush() }
    runCatching { fileOut.fd.sync() }
    runCatching { out.close() }
    runCatching { fileOut.close() }
  }

  /** The row indexed while this segment is still open (closed = false). */
  fun openRecord(): SegmentRecord =
    SegmentRecord(id, partFile.absolutePath, category, startEpochMs, 0, 0, "", false, cameraId, codec, false, sessionGroupId)

  companion object {
    const val PART_SUFFIX = ".part"
    const val SYNC_INTERVAL_MS = 2_000L
  }
}

internal fun ByteArray.toHex(): String {
  val chars = CharArray(size * 2)
  forEachIndexed { i, b ->
    val v = b.toInt() and 0xff
    chars[i * 2] = HEX[v ushr 4]
    chars[i * 2 + 1] = HEX[v and 0x0f]
  }
  return String(chars)
}

private val HEX = "0123456789abcdef".toCharArray()
