package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.link.ClientSession
import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.DeleteEntry
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsPayload
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsResult
import io.github.raghavsatyadev.dashlink.link.ListSegmentsPayload
import io.github.raghavsatyadev.dashlink.link.ListSegmentsResult
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.toCbor

/** [OffloadLink] over a connected Wi-Fi [ClientSession]. */
class SessionOffloadLink(
  private val session: ClientSession,
  override val dashcamId: String,
  override val dashcamName: String,
) : OffloadLink {
  override suspend fun listSegments(): List<SegmentInfo> {
    val all = mutableListOf<SegmentInfo>()
    val seen = HashSet<String>()
    var offset = 0
    while (true) {
      val page =
        session
          .command(CommandType.ListSegments, ListSegmentsPayload(offset, ListSegmentsPayload.DEFAULT_LIMIT).toCbor())
          .fromCbor<ListSegmentsResult>()
          .segments
      if (page.isEmpty()) break
      val added = page.filter { seen.add(it.id) }
      if (added.isEmpty()) break // Older Dashcams ignore offset and return the same first page.
      all += added
      if (page.size < ListSegmentsPayload.DEFAULT_LIMIT) break
      offset += page.size
    }
    return all
  }

  override suspend fun download(segment: SegmentInfo, fromChunk: Long, sink: suspend (index: Long, bytes: ByteArray) -> Unit) =
    session.download(segment, fromChunk, sink)

  override suspend fun downloadSidecar(segmentId: String, kind: String, sizeBytes: Long): ByteArray =
    session.downloadSidecar(segmentId, kind, sizeBytes)

  override suspend fun deleteVerified(entries: List<DeleteEntry>, allowLocked: Boolean): DeleteSegmentsResult {
    require(entries.size <= DeleteSegmentsPayload.MAX) { "At most ${DeleteSegmentsPayload.MAX} clips per batch" }
    val res = session.command(CommandType.DeleteSegments, DeleteSegmentsPayload(entries, allowLocked).toCbor())
    return res.fromCbor()
  }
}
