package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.PairingInvite
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.PeerRole
import io.github.raghavsatyadev.dashlink.link.PeerSummary
import io.github.raghavsatyadev.dashlink.link.PreviewFrame
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.link.StatusResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/** Where the Dashcam's "scan the Client's QR" flow is. */
sealed interface DashPairStatus {
  data object Idle : DashPairStatus

  data object Connecting : DashPairStatus

  class ConfirmSas(val sas: String, val clientName: String) : DashPairStatus

  class Done(val client: PeerRecord) : DashPairStatus

  class Failed(val reason: String) : DashPairStatus
}

/** Voice and sound for a Dashcam whose screen may be out of sight (TTS + tones on Android). */
interface PairingAnnouncer {
  fun say(text: String) {}

  fun speakSas(sas: String) = say("Pairing code ${sas.filter { it.isDigit() }.toList().joinToString(" ")}")

  fun confirmTone() {}

  fun errorTone() {}

  object Silent : PairingAnnouncer
}

/**
 * Everything the screens need from the secure link: pairing on both sides, the Client's live
 * connection, enrollment and revocation. [FakeLinkController] backs previews and tests.
 */
interface LinkController {
  /** This device's id (hex), to mark "this device" in peer lists. */
  val myDeviceId: String

  /** Locally stored peers: the Dashcam on a Client, the Clients on a Dashcam. */
  val peers: StateFlow<List<PeerRecord>>

  val clientPairing: StateFlow<ClientPairStatus>

  val dashPairing: StateFlow<DashPairStatus>

  /** The Client's connection to its Dashcam. */
  val linkState: StateFlow<LinkState>

  /** Last status from the connected Dashcam, including who else is paired with it. */
  val dashcamStatus: StateFlow<StatusResult?>

  /** Client: begin keeping a connection to the paired Dashcam (no-op until one is paired). */
  fun startClient()

  /** Client: show a fresh pairing QR and listen for the Dashcam. */
  fun startClientPairing()

  fun confirmSas(accepted: Boolean)

  fun cancelClientPairing()

  /** Client: redeem a `dashlink://enroll` invite from the Dashcam's owner. Reports via [clientPairing]. */
  fun redeemEnroll(uri: String)

  /** Dashcam: run pairing for a scanned `dashlink://pair` QR. Reports via [dashPairing]. */
  fun pairFromQr(uri: String)

  fun resetDashPairing()

  /** Client (owner only): sign an EnrollPeer and return the invite URI for another Client. */
  suspend fun createEnrollInvite(name: String, role: PeerRole = PeerRole.Viewer): String

  /**
   * Removes a peer. On a Client: a Dashcam id forgets that Dashcam locally, any other id asks the
   * Dashcam (signed RevokePeer) to drop that Client. On a Dashcam: drops the Client and rotates the
   * beacon key.
   */
  suspend fun revokePeer(peerId: String)

  /**
   * Client: sends recording-setting edits (`ConfigCodec` entries) to the connected Dashcam as a
   * signed `SetConfig`, then refreshes [dashcamStatus]. Throws `LinkException` when not connected.
   */
  suspend fun pushConfig(entries: Map<String, String>) {}

  /**
   * Client: live JPEG preview stream from the connected Dashcam. Sends `StartPreview` on first
   * collector and `StopPreview` when the last collector leaves.
   */
  val previewFrames: Flow<PreviewFrame>
    get() = emptyFlow()

  /** Client: triggers/locks an event on the connected Dashcam. */
  suspend fun lockEvent(segmentId: String? = null) {}

  /**
   * Client (owner only): parks the connected Dashcam or resumes full recording, then refreshes
   * [dashcamStatus]. Throws `LinkException` when it can't.
   */
  suspend fun setParked(parked: Boolean) {}

  /** Client: lists segments stored on the connected Dashcam (empty when offline). */
  suspend fun listSegments(): List<SegmentInfo> = emptyList()

  /** Client: refreshes [dashcamStatus] from the connected Dashcam (null when offline). */
  suspend fun refreshStatus(): StatusResult? = dashcamStatus.value

  /** Client (owner only): pushes a verified APK update over Wi-Fi to the connected Dashcam. */
  suspend fun pushUpdate(
    versionCode: Long,
    sizeBytes: Long,
    sha256: ByteArray,
    readChunk: suspend (index: Long, size: Int) -> ByteArray,
    onProgress: (Float) -> Unit = {},
  ) {}
}

/** In-memory stand-in with realistic timing; pairing completes by itself after a few seconds. */
class FakeLinkController(
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : LinkController {
  override val myDeviceId = "0123456789abcdef0123456789abcdef"
  private val _peers = MutableStateFlow<List<PeerRecord>>(emptyList())
  override val peers = _peers.asStateFlow()
  private val _client = MutableStateFlow<ClientPairStatus>(ClientPairStatus.Idle)
  override val clientPairing = _client.asStateFlow()
  private val _dash = MutableStateFlow<DashPairStatus>(DashPairStatus.Idle)
  override val dashPairing = _dash.asStateFlow()
  override val linkState: StateFlow<LinkState> = MutableStateFlow(LinkState.NotPaired)
  private val _status = MutableStateFlow<StatusResult?>(null)
  override val dashcamStatus = _status.asStateFlow()

  override fun startClient() {}

  override fun startClientPairing() {
    val exp = kotlin.time.Clock.System.now().toEpochMilliseconds() + PairingInvite.TTL_MS
    _client.value = ClientPairStatus.ShowingCode(SAMPLE_URI, exp)
    scope.launch {
      delay(4_000)
      if (_client.value is ClientPairStatus.ShowingCode) _client.value = ClientPairStatus.ConfirmSas("482 913", "Front windshield")
    }
  }

  override fun confirmSas(accepted: Boolean) {
    _client.value = if (accepted) ClientPairStatus.Done(sampleDashcam()) else ClientPairStatus.Failed("Pairing cancelled.")
    if (accepted) {
      _status.value =
        StatusResult(
          "Front windshield",
          true,
          peers = listOf(PeerSummary(myDeviceId, "This device", PeerKind.Client, PeerRole.Admin, 0)),
        )
    }
  }

  override fun cancelClientPairing() {
    _client.value = ClientPairStatus.Idle
  }

  override fun redeemEnroll(uri: String) {
    _client.value = ClientPairStatus.Done(sampleDashcam())
  }

  override fun pairFromQr(uri: String) {
    _dash.value = DashPairStatus.Connecting
    scope.launch {
      delay(1_500)
      _dash.value = DashPairStatus.ConfirmSas("482 913", "Pixel 9 Pro XL")
      delay(5_000)
      if (_dash.value is DashPairStatus.ConfirmSas) {
        _dash.value = DashPairStatus.Done(PeerRecord("cl-sample", "Pixel 9 Pro XL", PeerKind.Client, PeerRole.Admin, ByteArray(65), ByteArray(65), 0))
      }
    }
  }

  override fun resetDashPairing() {
    _dash.value = DashPairStatus.Idle
  }

  override suspend fun createEnrollInvite(name: String, role: PeerRole): String = SAMPLE_URI.replace("pair", "enroll")

  override suspend fun revokePeer(peerId: String) {
    _peers.value = _peers.value.filterNot { it.id == peerId }
    _status.value?.let { s ->
      _status.value = StatusResult(s.name, s.recording, s.freeBytes, s.batteryPct, s.advKey, s.lan, s.peers.filterNot { it.id == peerId }, s.config)
    }
  }

  override suspend fun pushConfig(entries: Map<String, String>) {
    _status.value?.let { s ->
      _status.value = StatusResult(s.name, s.recording, s.freeBytes, s.batteryPct, s.advKey, s.lan, s.peers, s.config + entries)
    }
  }

  private fun sampleDashcam() =
    PeerRecord("dc-sample", "Front windshield", PeerKind.Dashcam, PeerRole.Admin, ByteArray(65), ByteArray(65), 0)

  companion object {
    const val SAMPLE_URI = "dashlink://pair?v=1&cid=sample&dh=AAAA&sig=AAAA&psk=AAAA&exp=0&n=AAAA&lan=192.168.1.20:41234"
  }
}
