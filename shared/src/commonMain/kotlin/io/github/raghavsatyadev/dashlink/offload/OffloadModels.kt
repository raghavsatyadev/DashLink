package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.link.DeleteEntry
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsResult
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import kotlinx.coroutines.flow.StateFlow

/** What the offload engine needs from a live Dashcam link (Wi-Fi only; BLE can't carry files). */
interface OffloadLink {
  val dashcamId: String
  val dashcamName: String

  suspend fun listSegments(): List<SegmentInfo>

  /** Streams verified 64 KiB plaintext chunks from [fromChunk]. */
  suspend fun download(segment: SegmentInfo, fromChunk: Long, sink: suspend (index: Long, bytes: ByteArray) -> Unit)

  /** Downloads a telemetry sidecar (`srt` or `jsonl`) for [segmentId]. */
  suspend fun downloadSidecar(segmentId: String, kind: String, sizeBytes: Long): ByteArray =
    throw OffloadException("Sidecar download not supported")

  /** ECDSA-signed `DeleteSegments`; the Dashcam re-checks size + SHA-256 before deleting. */
  suspend fun deleteVerified(entries: List<DeleteEntry>, allowLocked: Boolean): DeleteSegmentsResult
}

/** Supplies the current [OffloadLink] for [dashcamId] (null when not reachable over Wi-Fi). */
fun interface OffloadLinkSource {
  fun current(dashcamId: String): OffloadLink?
}

/** Local clip library: `<library>/<dashcamName>/<yyyy-mm-dd>/<id>.mp4` + `<id>.mp4.sha256` sidecar. */
interface ClipLibrary {
  /** Root folder shown to the user. */
  val rootPath: String

  /** True when `<id>.mp4` exists and its sidecar holds [SegmentInfo.sha256Hex]. */
  fun isCommitted(dashcamName: String, segment: SegmentInfo): Boolean

  /** True when telemetry sidecar [kind] (`srt` or `jsonl`) is already stored with expected size. */
  fun hasSidecar(dashcamName: String, segment: SegmentInfo, kind: String): Boolean = true

  /** Atomically stores a telemetry sidecar (`srt` or `jsonl`) next to the committed clip. */
  fun saveSidecar(dashcamName: String, segment: SegmentInfo, kind: String, bytes: ByteArray) {}

  /** Opens (or resumes) `<id>.mp4.dlpart`, truncated to the last whole verified chunk. */
  fun openPart(dashcamName: String, segment: SegmentInfo): PartFile

  /** Every committed clip, newest first. */
  fun clips(): List<LocalClip>

  fun find(folder: String, segmentId: String): LocalClip?

  fun freeBytes(): Long
}

/** A resumable `.dlpart`. Not thread-safe; one downloader per part. */
interface PartFile {
  /** First chunk still missing (= verified bytes on disk / 64 KiB, or the chunk count when complete). */
  val resumeChunk: Long

  fun write(bytes: ByteArray)

  /**
   * fsyncs, checks the streamed SHA-256 against [expectedSha] (skipped when blank), atomically moves
   * to `<id>.mp4` and writes the sidecar. Returns the SHA-256 it computed. On mismatch the part is
   * discarded and [OffloadException] is thrown.
   */
  fun commit(expectedSha: String): String

  fun close()
}

class OffloadException(message: String) : Exception(message)

/** A clip on this device. [srtPath] is the sibling telemetry subtitle when it exists. */
data class LocalClip(
  val id: String,
  val dashcamName: String,
  val path: String,
  val startMs: Long,
  val sizeBytes: Long,
  val sha256Hex: String,
  val srtPath: String?,
  val edited: Boolean = false,
  /** The Dashcam's `LOOP` / `EVENT` / `PARKING` category, kept from the offload. */
  val category: String = "LOOP",
  val locked: Boolean = false,
)

enum class OffloadStatus {
  Queued,
  Downloading,
  Verified,
  Cleared,
  KeptOnDashcam,
  Failed,
}

data class OffloadEntry(val segment: SegmentInfo, val status: OffloadStatus, val progress: Float = 0f, val error: String? = null)

data class OffloadState(
  val dashcamId: String = "",
  val running: Boolean = false,
  val waiting: Boolean = false,
  val entries: List<OffloadEntry> = emptyList(),
  val freedBytes: Long = 0,
  /** Grows each time a delete batch freed space; drives `CelebrationOverlay`. */
  val celebrations: Int = 0,
  val message: String? = null,
) {
  val done: Int
    get() = entries.count { it.status in DONE }

  private companion object {
    val DONE = setOf(OffloadStatus.Verified, OffloadStatus.Cleared, OffloadStatus.KeptOnDashcam)
  }
}

/** UI-facing offload controls for one dashcam, also implemented by sample mode. */
interface OffloadController {
  val state: StateFlow<OffloadState>

  /** "Keep locked clips on dashcam" (true, default) vs "Also move & clear locked clips" (false). */
  val keepLocked: StateFlow<Boolean>

  fun setKeepLocked(keep: Boolean)

  fun startAll()

  fun pause()

  fun library(): ClipLibrary?
}

/** Hub managing one [OffloadController] per paired dashcam. */
interface OffloadHubController {
  val states: StateFlow<Map<String, OffloadState>>

  fun forDashcam(dashcamId: String): OffloadController

  fun startAll()

  fun library(): ClipLibrary?
}
