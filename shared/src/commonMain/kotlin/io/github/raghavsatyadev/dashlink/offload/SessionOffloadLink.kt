package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.link.ClientSession
import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.DeleteEntry
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsPayload
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsResult
import io.github.raghavsatyadev.dashlink.link.ListSegmentsResult
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.toCbor

/** [OffloadLink] over a connected Wi-Fi [ClientSession]. */
class SessionOffloadLink(private val session: ClientSession, override val dashcamName: String) : OffloadLink {
  override suspend fun listSegments(): List<SegmentInfo> =
    session.command(CommandType.ListSegments, ByteArray(0)).fromCbor<ListSegmentsResult>().segments

  override suspend fun download(segment: SegmentInfo, fromChunk: Long, sink: suspend (index: Long, bytes: ByteArray) -> Unit) =
    session.download(segment, fromChunk, sink)

  override suspend fun deleteVerified(entries: List<DeleteEntry>, allowLocked: Boolean): DeleteSegmentsResult {
    require(entries.size <= DeleteSegmentsPayload.MAX) { "At most ${DeleteSegmentsPayload.MAX} clips per batch" }
    val res = session.command(CommandType.DeleteSegments, DeleteSegmentsPayload(entries, allowLocked).toCbor())
    return res.fromCbor()
  }
}
