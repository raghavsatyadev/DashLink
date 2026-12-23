package io.github.raghavsatyadev.dashlink.server

import io.github.raghavsatyadev.dashlink.recording.Sidecars
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import io.github.raghavsatyadev.dashlink.link.DeleteEntry
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsResult
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.recording.SegmentEntity
import io.github.raghavsatyadev.dashlink.recording.SegmentIndexDb
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Read-mostly view of the recorder's segment index for the link: list, lock, delete and
 * thumbnails. Only closed `.mp4` files are ever served; a segment still being written is invisible.
 */
class SegmentSource(context: Context) {
  private val app = context.applicationContext
  private val dao by lazy { SegmentIndexDb.get(app).segments() }
  private val thumbDir by lazy { File(app.cacheDir, "link-thumbs").apply { mkdirs() } }

  /** Offload order: locked events first, then everything else oldest -> newest. */
  suspend fun list(limit: Int = 500, offset: Int = 0): List<SegmentInfo> =
    withContext(Dispatchers.IO) {
      val safeOffset = offset.coerceAtLeast(0)
      val safeLimit = limit.coerceIn(1, 500)
      dao
        .closedSegments()
        .first()
        .sortedWith(compareByDescending<SegmentEntity> { it.locked }.thenBy { it.startEpochMs })
        .asSequence()
        .mapNotNull { it.info() }
        .drop(safeOffset)
        .take(safeLimit)
        .toList()
    }

  /** The closed file for [id], or null when unknown, still open or gone from disk. */
  suspend fun file(id: String): File? =
    withContext(Dispatchers.IO) {
      val row = dao.byId(id)?.takeIf { it.closed && !it.path.endsWith(PART_SUFFIX) } ?: return@withContext null
      File(row.path).takeIf { it.isFile && it.length() > 0 }
    }

  /** Telemetry sidecar (`srt` or `jsonl`) for closed segment [id], resolved only from [Sidecars]. */
  suspend fun sidecar(id: String, kind: String): File? =
    withContext(Dispatchers.IO) {
      val mp4 = file(id) ?: return@withContext null
      val sc =
        when (kind) {
          "srt" -> Sidecars.srt(mp4)
          "jsonl" -> Sidecars.jsonl(mp4)
          else -> return@withContext null
        }
      sc.takeIf { it.isFile && it.length() > 0 }
    }

  suspend fun setLocked(id: String, locked: Boolean): Boolean =
    withContext(Dispatchers.IO) {
      if (dao.byId(id) == null) return@withContext false
      dao.setLocked(id, locked)
      true
    }

  /** Newest closed segment, for "lock what just happened" from a Client. */
  suspend fun newestId(): String? = withContext(Dispatchers.IO) { dao.closedSegments().first().firstOrNull()?.id }

  /**
   * Verify-then-delete: removes each closed segment only when the Client's size and SHA-256 match the
   * hash recorded when it closed (no rehash while recording). The open segment is never touched;
   * locked clips need [allowLocked].
   */
  suspend fun deleteVerified(entries: List<DeleteEntry>, allowLocked: Boolean): DeleteSegmentsResult =
    withContext(Dispatchers.IO) {
      val deleted = mutableListOf<String>()
      var freed = 0L
      for (e in entries) {
        val row = dao.byId(e.id) ?: continue
        if (!row.closed || row.path.endsWith(PART_SUFFIX)) continue
        if (row.locked && !allowLocked) continue
        val f = File(row.path)
        val size = if (f.isFile) f.length() else row.sizeBytes
        if (row.sha256Hex.isEmpty() || !row.sha256Hex.equals(e.sha256Hex, ignoreCase = true)) continue
        if (size != e.sizeBytes) continue
        if (!f.exists() || f.delete()) {
          dao.delete(e.id)
          File(thumbDir, "${e.id}.jpg").delete()
          Sidecars.delete(f)
          deleted += e.id
          freed += size
        }
      }
      DeleteSegmentsResult(deleted, freed)
    }

  /** A small JPEG of the segment's first second, cached; null when the file can't be decoded. */
  suspend fun thumbnail(id: String): ByteArray? =
    withContext(Dispatchers.IO) {
      if (id.isBlank() || id.contains('/') || id.contains('\\') || id.contains("..")) return@withContext null
      // Validate against Room closed-segments DB BEFORE touching thumbDir to prevent path traversal.
      val file = file(id) ?: return@withContext null
      val cached = File(thumbDir, "$id.jpg")
      if (cached.canonicalFile.parentFile != thumbDir.canonicalFile) return@withContext null
      if (cached.isFile) return@withContext cached.readBytes()
      val mmr = MediaMetadataRetriever()
      try {
        mmr.setDataSource(file.absolutePath)
        val frame = mmr.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@withContext null
        val w = THUMB_WIDTH
        val h = (frame.height * w / frame.width.coerceAtLeast(1)).coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(frame, w, h, true)
        val bytes = ByteArrayOutputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 75, out); out.toByteArray() }
        if (scaled !== frame) scaled.recycle()
        frame.recycle()
        cached.writeBytes(bytes)
        bytes
      } catch (_: Exception) {
        null
      } finally {
        runCatching { mmr.release() }
      }
    }

  private fun SegmentEntity.info(): SegmentInfo? {
    val f = File(path)
    if (!closed || !f.isFile) return null
    if (path.endsWith(PART_SUFFIX)) return null
    val sc = buildMap {
      Sidecars.srt(f).takeIf { it.isFile && it.length() > 0 }?.let { put("srt", it.length()) }
      Sidecars.jsonl(f).takeIf { it.isFile && it.length() > 0 }?.let { put("jsonl", it.length()) }
    }
    return SegmentInfo(id, startEpochMs, durationMs, f.length(), locked, hasThumb = true, sha256Hex = sha256Hex, category = category, sidecars = sc)
  }

  private companion object {
    const val THUMB_WIDTH = 320
    const val PART_SUFFIX = ".part"
  }
}
