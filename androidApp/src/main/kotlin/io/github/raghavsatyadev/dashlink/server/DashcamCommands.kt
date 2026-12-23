package io.github.raghavsatyadev.dashlink.server

import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.DashcamCommandHandler
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsPayload
import io.github.raghavsatyadev.dashlink.link.FactoryResetPayload
import io.github.raghavsatyadev.dashlink.link.HotspotResult
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.link.ListSegmentsPayload
import io.github.raghavsatyadev.dashlink.link.ListSegmentsResult
import io.github.raghavsatyadev.dashlink.link.LockEventPayload
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.PushUpdatePayload
import io.github.raghavsatyadev.dashlink.link.RequestHotspotPayload
import io.github.raghavsatyadev.dashlink.link.SetConfigPayload
import io.github.raghavsatyadev.dashlink.link.SetParkedPayload
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.toCbor
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.recording.DashcamController

/**
 * Runs authorized commands on the Dashcam. Authorization (role, ADMIN signature, freshness,
 * replay) already happened in `LinkServerCore`; this only does the work.
 */
class DashcamCommands(
  private val segments: SegmentSource,
  private val dashcam: () -> DashcamController,
  /** Starts a LocalOnlyHotspot for a Client that can't reach us otherwise; null when unsupported. */
  private val hotspot: (suspend (RequestHotspotPayload) -> HotspotResult)?,
  /** Forgets every paired Client (keeps recordings). Receives the calling peer's id. */
  private val wipePairings: (callerPeerId: String) -> Unit,
  /** Triggers a live buffered pre+post event clip when the dashcam is actively recording. */
  private val triggerLiveEvent: () -> Boolean = { false },
  /** Parks or resumes the running session; throws [LinkException] when it can't. */
  private val setParked: suspend (Boolean) -> Unit = { throw LinkException("unsupported") },
  /** Authorizes the next `POST /v1/update` from an ADMIN peer (Dev/Git only; throws in Prod). */
  private val authorizeUpdate: (peerId: String, payload: PushUpdatePayload) -> Unit = { _, _ ->
    throw LinkException("Self-update is not enabled in this build")
  },
) : DashcamCommandHandler {
  override suspend fun handle(peer: PeerRecord, type: CommandType, payload: ByteArray): ByteArray =
    when (type) {
      CommandType.ListSegments -> {
        val req = if (payload.isEmpty()) null else runCatching { payload.fromCbor<ListSegmentsPayload>() }.getOrNull()
        val list = if (req != null) segments.list(limit = req.limit, offset = req.offset) else segments.list()
        ListSegmentsResult(list).toCbor()
      }
      CommandType.LockEvent -> {
        val reqId = payload.fromCbor<LockEventPayload>().segmentId
        if (reqId == null && triggerLiveEvent()) {
          ByteArray(0)
        } else {
          val id = reqId ?: segments.newestId() ?: throw LinkException("No clips yet")
          if (!segments.setLocked(id, true)) throw LinkException("Unknown clip")
          ByteArray(0)
        }
      }
      CommandType.DeleteSegments -> {
        val req = payload.fromCbor<DeleteSegmentsPayload>()
        if (req.entries.size > DeleteSegmentsPayload.MAX) throw LinkException("Too many clips in one batch")
        segments.deleteVerified(req.entries, req.allowLocked).toCbor()
      }
      CommandType.SetConfig -> {
        applyConfig(payload.fromCbor<SetConfigPayload>().entries)
        ByteArray(0)
      }
      CommandType.SetParked -> {
        setParked(payload.fromCbor<SetParkedPayload>().parked)
        ByteArray(0)
      }
      CommandType.RequestHotspot -> {
        val start = hotspot ?: throw LinkException("Hotspot not supported on this dashcam")
        start(payload.fromCbor()).toCbor()
      }
      CommandType.FactoryReset -> {
        if (payload.fromCbor<FactoryResetPayload>().confirm != "FACTORY-RESET") throw LinkException("Not confirmed")
        wipePairings(peer.id)
        ByteArray(0)
      }
      // Preview is started/stopped by the socket that asked (see DashcamLinkServer).
      CommandType.StartPreview, CommandType.StopPreview -> ByteArray(0)
      CommandType.PushUpdate -> {
        authorizeUpdate(peer.id, payload.fromCbor())
        ByteArray(0)
      }
      else -> throw LinkException("unsupported")
    }

  private fun applyConfig(entries: Map<String, String>) {
    val known = entries.filterKeys { it in ConfigCodec.KEYS }
    if (known.isEmpty()) throw LinkException("No supported settings")
    dashcam().updateConfig { ConfigCodec.apply(it, known) }
  }
}
