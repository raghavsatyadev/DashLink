package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.PeerRole
import io.github.raghavsatyadev.dashlink.link.PeerSummary
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.nav.CameraLens
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.DashcamLinkState
import io.github.raghavsatyadev.dashlink.sample.LinkTransport
import io.github.raghavsatyadev.dashlink.sample.PairedPeer
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import kotlin.time.Clock
import io.github.raghavsatyadev.dashlink.link.LinkTransport as WireTransport

/** Maps the real link state onto the UI models the Client screens already draw. */
object LinkUiMapping {
  private const val GB = 1_000_000_000f

  fun dashcam(
    peer: PeerRecord,
    state: LinkState,
    status: StatusResult?,
    lastSeenMs: Long? = null,
  ): Dashcam {
    val isThisConnected = state is LinkState.Connected && state.peerId == peer.id
    val link =
      when {
        isThisConnected -> DashcamLinkState.Connected
        state is LinkState.Searching -> DashcamLinkState.Connecting
        else -> DashcamLinkState.Offline
      }
    val transport =
      if (isThisConnected) {
        when (state.transport) {
          WireTransport.Lan -> LinkTransport.Lan
          WireTransport.Ble -> LinkTransport.Ble
          WireTransport.Hotspot -> LinkTransport.Hotspot
        }
      } else {
        LinkTransport.Offline
      }
    val freeGb = status?.freeBytes?.takeIf { it >= 0 }?.let { it / GB }
    val recordingState =
      status?.let {
        when {
          // A thermal or battery pause while parked is still parked to the owner.
          it.parked == true -> RecordingState.Parked
          it.recording -> RecordingState.Recording
          else -> RecordingState.Paused
        }
      }
    return Dashcam(
      id = peer.id,
      name = status?.name?.takeIf { it.isNotBlank() } ?: peer.name,
      model = "Paired dashcam",
      state = recordingState,
      transport = transport,
      batteryPercent = status?.batteryPct?.takeIf { it >= 0 },
      temperatureC = null,
      // Only free space travels in StatusResult; leave null when never reported.
      storageUsedGb = if (freeGb != null) 0f else null,
      storageTotalGb = freeGb,
      lenses = listOf(CameraLens.Front),
      lastSeen =
        when {
          isThisConnected -> "Now"
          lastSeenMs != null -> formatLastSeen(lastSeenMs)
          else -> null
        },
      link = link,
      parked = status?.parked.takeIf { isThisConnected },
      stateLabel = status?.stateLabel.orEmpty(),
      folderName = peer.folderName ?: peer.name,
    )
  }

  fun peer(summary: PeerSummary, myId: String): PairedPeer =
    PairedPeer(
      name = if (summary.id == myId) "${summary.name} (this device)" else summary.name,
      kind = if (summary.kind == PeerKind.Dashcam) "Dashcam" else "Client",
      addedOn = addedAgo(summary.addedAtMs),
      owner = summary.role == PeerRole.Admin,
      id = summary.id,
    )

  private fun formatLastSeen(ms: Long): String {
    val diffSec = ((Clock.System.now().toEpochMilliseconds() - ms) / 1_000L).coerceAtLeast(0L)
    return when {
      diffSec < 60L -> "Just now"
      diffSec < 3_600L -> "${diffSec / 60L} min ago"
      diffSec < 86_400L -> "${diffSec / 3_600L}h ago"
      else -> "${diffSec / 86_400L}d ago"
    }
  }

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
