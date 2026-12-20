package io.github.raghavsatyadev.dashlink.recording

import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

/** One top-level ISO-BMFF box: 4-char [type], byte [offset], total [size] including header. */
data class Mp4Box(val type: String, val offset: Long, val size: Long) {
  val end: Long
    get() = offset + size
}

/**
 * Salvages `.mp4.part` files a crash or power cut left behind. The file is truncated right after
 * the last complete `moof`+`mdat` pair (S0.2: a dangling `moof` makes players warn "partial file"),
 * fsynced, hashed, renamed to `.mp4` and indexed with `recovered = true`. Parts without `ftyp`,
 * `moov` and at least one complete pair hold no playable video and are removed.
 */
class PartRecovery(private val dao: SegmentDao) {

  /** Recovers every `.part` under [dirs] and reconciles rows left open; returns recovered count. */
  suspend fun recoverAll(dirs: List<File>): Int {
    var recovered = 0
    for (dir in dirs) {
      Sidecars.deleteStaleTemps(dir)
      val parts = dir.listFiles { f -> f.isFile && f.name.endsWith(".mp4${OpenSegment.PART_SUFFIX}") }.orEmpty()
      for (part in parts) if (recover(part) != null) recovered++
    }
    reconcileOpenRows()
    return recovered
  }

  private suspend fun recover(part: File): SegmentRecord? {
    val row = dao.byPath(part.absolutePath)
    // Truncate + fsync bump the mtime to "now"; the last real write time has to be read first.
    val lastWriteMs = part.lastModified()
    val cut =
      try {
        RandomAccessFile(part, "r").use { lastCompleteFragmentEnd(walkBoxes(it)) }
      } catch (t: Throwable) {
        Log.w(TAG, "walk ${part.name} failed", t)
        null
      }
    if (cut == null) {
      Log.w(TAG, "${part.name}: no complete moof+mdat, discarding")
      part.delete()
      row?.let { dao.delete(it.id) }
      return null
    }
    RandomAccessFile(part, "rw").use { raf ->
      if (raf.length() > cut) raf.channel.truncate(cut)
      raf.fd.sync()
    }
    val finalFile = File(part.parentFile, part.name.removeSuffix(OpenSegment.PART_SUFFIX))
    if (!part.renameTo(finalFile)) {
      Log.e(TAG, "rename ${part.name} failed")
      return null
    }
    val id = row?.id ?: finalFile.name.removeSuffix(".mp4")
    val start = row?.startEpochMs ?: startFromName(finalFile.name) ?: lastWriteMs
    val record =
      SegmentRecord(
        id = id,
        path = finalFile.absolutePath,
        category = row?.toRecord()?.category ?: categoryOf(finalFile),
        startEpochMs = start,
        // No mfra after a crash; the last write time is a close-enough end.
        durationMs = (lastWriteMs - start).coerceAtLeast(0),
        sizeBytes = finalFile.length(),
        sha256Hex = sha256(finalFile),
        locked = row?.locked ?: (categoryOf(finalFile) == SegmentCategory.EVENT),
        cameraId = row?.cameraId ?: "",
        codec = row?.toRecord()?.codec ?: VideoCodec.H264,
        recovered = true,
        sessionGroupId = row?.sessionGroupId ?: "",
      )
    // The open row was keyed by the .part path; replace it with the final one.
    row?.let { dao.delete(it.id) }
    dao.upsert(SegmentEntity.from(record, closed = true))
    Log.i(TAG, "recovered ${finalFile.name}: $cut bytes, sha256=${record.sha256Hex}")
    return record
  }

  /** Rows still marked open whose `.part` is gone: closed if the `.mp4` exists, else dropped. */
  private suspend fun reconcileOpenRows() {
    for (row in dao.openSegments()) {
      val part = File(row.path)
      if (part.exists()) continue
      val finalFile = File(row.path.removeSuffix(OpenSegment.PART_SUFFIX))
      if (finalFile.exists()) {
        val closed =
          row.copy(
            path = finalFile.absolutePath,
            sizeBytes = finalFile.length(),
            sha256Hex = sha256(finalFile),
            durationMs = (finalFile.lastModified() - row.startEpochMs).coerceAtLeast(0),
            closed = true,
          )
        dao.upsert(closed)
      } else {
        dao.delete(row.id)
      }
    }
  }

  /** Segment ids start `yyyyMMdd_HHmmss_SSS` (local time), as written by SegmentWriter. */
  private fun startFromName(name: String): Long? =
    runCatching {
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).apply { isLenient = false }.parse(name.take(19))?.time
      }
      .getOrNull()

  private fun categoryOf(file: File): SegmentCategory =
    SegmentCategory.entries.find { it.dirName == file.parentFile?.name } ?: SegmentCategory.LOOP

  companion object {
    private const val TAG = "PartRecovery"

    /** Walks top-level boxes; stops at the first box that is truncated or malformed. */
    fun walkBoxes(raf: RandomAccessFile): List<Mp4Box> {
      val length = raf.length()
      val boxes = mutableListOf<Mp4Box>()
      val header = ByteArray(16)
      var pos = 0L
      while (pos + 8 <= length) {
        raf.seek(pos)
        raf.readFully(header, 0, 8)
        var size = readU32(header, 0)
        val type = String(header, 4, 4, Charsets.ISO_8859_1)
        var headerLen = 8
        if (size == 1L) {
          if (pos + 16 > length) break
          raf.readFully(header, 8, 8)
          size = readU64(header, 8)
          headerLen = 16
        }
        // size 0 = "runs to end of file": in a crashed file that end is not trustworthy.
        if (size == 0L || size < headerLen || size > length - pos) break
        boxes += Mp4Box(type, pos, size)
        pos += size
      }
      return boxes
    }

    /**
     * End offset of the last complete `mdat` directly preceded by a `moof`, or null if the file has
     * no `ftyp` + `moov` or no such pair.
     */
    fun lastCompleteFragmentEnd(boxes: List<Mp4Box>): Long? {
      if (boxes.none { it.type == "ftyp" } || boxes.none { it.type == "moov" }) return null
      var end: Long? = null
      for (i in 1 until boxes.size) {
        if (boxes[i].type == "mdat" && boxes[i - 1].type == "moof") end = boxes[i].end
      }
      return end
    }

    fun sha256(file: File): String {
      val md = MessageDigest.getInstance("SHA-256")
      FileInputStream(file).use { input ->
        val buf = ByteArray(256 * 1024)
        while (true) {
          val n = input.read(buf)
          if (n < 0) break
          md.update(buf, 0, n)
        }
      }
      return md.digest().toHex()
    }

    private fun readU32(b: ByteArray, at: Int): Long =
      ((b[at].toLong() and 0xff) shl 24) or
        ((b[at + 1].toLong() and 0xff) shl 16) or
        ((b[at + 2].toLong() and 0xff) shl 8) or
        (b[at + 3].toLong() and 0xff)

    private fun readU64(b: ByteArray, at: Int): Long = (readU32(b, at) shl 32) or readU32(b, at + 4)
  }
}
