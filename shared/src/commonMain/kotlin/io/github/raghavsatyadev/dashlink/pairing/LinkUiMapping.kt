package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.PeerRole
import io.github.raghavsatyadev.dashlink.link.PeerSummary
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.nav.CameraLens
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.LinkTransport
import io.github.raghavsatyadev.dashlink.sample.PairedPeer
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import kotlin.time.Clock
import io.github.raghavsatyadev.dashlink.link.LinkTransport as WireTransport

/** Maps the real link state onto the UI models the Client screens already draw. */
object LinkUiMapping {
  private const val GB = 1_000_000_000f

  fun dashcam(peer: PeerRecord, state: LinkState, status: StatusResult?): Dashcam {
    val transport =
      when (state) {
        is LinkState.Connected ->
          when (state.transport) {
            WireTransport.Lan -> LinkTransport.Lan
            WireTransport.Ble -> LinkTransport.Ble
            WireTransport.Hotspot -> LinkTransport.Hotspot
          }
        else -> LinkTransport.Offline
      }
    val free = status?.freeBytes?.takeIf { it >= 0 }?.let { it / GB } ?: 0f
    return Dashcam(
      id = peer.id,
      name = status?.name ?: peer.name,
      model = "Paired dashcam",
      state =
        when {
          // A thermal or battery pause while parked is still parked to the owner.
          status?.parked == true -> RecordingState.Parked
          status?.recording == true -> RecordingState.Recording
          else -> RecordingState.Paused
        },
      transport = transport,
      batteryPercent = status?.batteryPct?.coerceAtLeast(0) ?: 0,
      temperatureC = 0,
      // Only free space travels in StatusResult; show it as "free of free" until Phase 4 adds totals.
      storageUsedGb = 0f,
      storageTotalGb = free,
      lenses = listOf(CameraLens.Front),
      lastSeen = if (transport == LinkTransport.Offline) "Searching" else "Now",
      parked = status?.parked.takeIf { transport != LinkTransport.Offline },
      stateLabel = status?.stateLabel.orEmpty(),
    )
  }

  fun dashcams(peers: List<PeerRecord>, state: LinkState, status: StatusResult?): List<Dashcam> =
    peers.filter { it.kind == PeerKind.Dashcam }.map { dashcam(it, state, status) }

  fun peer(summary: PeerSummary, myId: String): PairedPeer =
    PairedPeer(
      name = if (summary.id == myId) "${summary.name} (this device)" else summary.name,
      kind = if (summary.kind == PeerKind.Dashcam) "Dashcam" else "Client",
      addedOn = addedAgo(summary.addedAtMs),
      owner = summary.role == PeerRole.Admin,
      id = summary.id,
    )

  private fun addedAgo(ms: Long): String {
    if (ms <= 0) return "earlier"
    val days = (Clock.System.now().toEpochMilliseconds() - ms) / 86_400_000L
    return when {
      days <= 0 -> "today"
      days == 1L -> "yesterday"
      else -> "$days days ago"
    }
  }
}
