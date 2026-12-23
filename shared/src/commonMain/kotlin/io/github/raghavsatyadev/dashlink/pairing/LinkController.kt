package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.LinkTransport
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
 * Everything the screens need from the secure link: pairing on both sides, per-dashcam live
 * connections, enrollment and revocation. [FakeLinkController] backs previews and tests.
 */
interface LinkController {
  /** This device's id (hex), to mark "this device" in peer lists. */
  val myDeviceId: String

  /** Locally stored peers: the Dashcams on a Client, the Clients on a Dashcam. */
  val peers: StateFlow<List<PeerRecord>>

  /** The currently shown Dashcam's id on Home, persisted across restarts. */
  val activeDashcamId: StateFlow<String?>

  val clientPairing: StateFlow<ClientPairStatus>

  val dashPairing: StateFlow<DashPairStatus>

  /** Connection state for [dashcamId]; never returns another dashcam's state. */
  fun linkState(dashcamId: String): StateFlow<LinkState>

  /** Last known status for [dashcamId]; null when unknown. */
  fun status(dashcamId: String): StateFlow<StatusResult?>

  /** Epoch millis when [dashcamId] last reported status, or null if never seen this session. */
  fun lastSeenMs(dashcamId: String): StateFlow<Long?> = MutableStateFlow(null)

  /** Live JPEG preview stream for [dashcamId]. */
  fun previewFrames(dashcamId: String): Flow<PreviewFrame> = emptyFlow()

  /** Lists segments stored on [dashcamId] (empty when offline). */
  suspend fun listSegments(dashcamId: String): List<SegmentInfo> = emptyList()

  /** Refreshes status for [dashcamId] (null when offline). */
  suspend fun refreshStatus(dashcamId: String): StatusResult? = status(dashcamId).value

  /** Pushes a verified APK update over Wi-Fi to [dashcamId]. */
  suspend fun pushUpdate(
    dashcamId: String,
    versionCode: Long,
    sizeBytes: Long,
    sha256: ByteArray,
    readChunk: suspend (index: Long, size: Int) -> ByteArray,
    onProgress: (Float) -> Unit = {},
  ) {}

  /** Non-null when the pairing store could not be read or secure storage is unavailable. */
  val pairingStoreWarning: StateFlow<String?>
    get() = MutableStateFlow(null)

  /** Client: begin keeping connections to paired Dashcams (no-op until one is paired). */
  fun startClient()

  /** Client: selects which paired dashcam is shown and kicks its reconnect. */
  fun selectDashcam(dashcamId: String) {}

  /** Client: stable clip library folder name for [dashcamId], latched at first use. */
  fun clipFolderName(dashcamId: String): String? = null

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
  suspend fun createEnrollInvite(name: String, role: PeerRole = PeerRole.Viewer, dashcamId: String? = null): String

  /**
   * Removes a peer. On a Client: a Dashcam id forgets that Dashcam locally, any other id asks the
   * Dashcam (signed RevokePeer) to drop that Client. On a Dashcam: drops the Client and rotates the
   * beacon key. [dashcamId] is the Dashcam to ask; throws `LinkException` when it isn't connected.
   */
  suspend fun revokePeer(peerId: String, dashcamId: String? = null)

  /**
   * Client: sends recording-setting edits (`ConfigCodec` entries) to [dashcamId] as a signed
   * `SetConfig`, then refreshes its status. Throws `LinkException` when not connected.
   */
  suspend fun pushConfig(entries: Map<String, String>, dashcamId: String? = null) {}

  /** Client: triggers/locks an event on [dashcamId]. */
  suspend fun lockEvent(segmentId: String? = null, dashcamId: String? = null) {}

  /** Client (owner only): parks [dashcamId] or resumes full recording, then refreshes its status. */
  suspend fun setParked(parked: Boolean, dashcamId: String? = null) {}
}

/** In-memory stand-in with three dashcams (connected, connecting, offline) for previews and tests. */
class FakeLinkController(
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : LinkController {
  override val myDeviceId = "0123456789abcdef0123456789abcdef"

  private val front =
    PeerRecord("dc-front", "Front windshield", PeerKind.Dashcam, PeerRole.Admin, ByteArray(65), ByteArray(65), 0, folderName = "Front windshield")
  private val rear =
    PeerRecord("dc-rear", "Rear window", PeerKind.Dashcam, PeerRole.Admin, ByteArray(65), ByteArray(65), 0, folderName = "Rear window")
  private val trunk =
    PeerRecord("dc-trunk", "Trunk cam", PeerKind.Dashcam, PeerRole.Admin, ByteArray(65), ByteArray(65), 0, folderName = "Trunk cam")

  private val _peers = MutableStateFlow(listOf(front, rear, trunk))
  override val peers = _peers.asStateFlow()

  private val _activeId = MutableStateFlow<String?>(front.id)
  override val activeDashcamId = _activeId.asStateFlow()

  private val _client = MutableStateFlow<ClientPairStatus>(ClientPairStatus.Idle)
  override val clientPairing = _client.asStateFlow()
  private val _dash = MutableStateFlow<DashPairStatus>(DashPairStatus.Idle)
  override val dashPairing = _dash.asStateFlow()

  private val states =
    mutableMapOf(
      front.id to MutableStateFlow<LinkState>(LinkState.Connected(LinkTransport.Lan, front.name, front.id)),
      rear.id to MutableStateFlow<LinkState>(LinkState.Searching(LinkTransport.Lan)),
      trunk.id to MutableStateFlow<LinkState>(LinkState.Waiting(15_000L)),
    )

  private val statuses =
    mutableMapOf(
      front.id to
        MutableStateFlow<StatusResult?>(
          StatusResult(
            name = front.name,
            recording = true,
            freeBytes = 25L shl 30,
            batteryPct = 92,
            peers = listOf(PeerSummary(myDeviceId, "This device", PeerKind.Client, PeerRole.Admin, 0)),
            stateLabel = "Recording",
            parked = false,
          )
        ),
      rear.id to MutableStateFlow<StatusResult?>(null),
      trunk.id to MutableStateFlow<StatusResult?>(null),
    )

  private val seenMs =
    mutableMapOf(
      front.id to MutableStateFlow<Long?>(kotlin.time.Clock.System.now().toEpochMilliseconds()),
      rear.id to MutableStateFlow<Long?>(null),
      trunk.id to MutableStateFlow<Long?>(null),
    )

  private val offlineState = MutableStateFlow<LinkState>(LinkState.NotPaired)
  private val nullStatus = MutableStateFlow<StatusResult?>(null)
  private val nullSeen = MutableStateFlow<Long?>(null)

  override fun linkState(dashcamId: String): StateFlow<LinkState> = states[dashcamId]?.asStateFlow() ?: offlineState

  override fun status(dashcamId: String): StateFlow<StatusResult?> = statuses[dashcamId]?.asStateFlow() ?: nullStatus

  override fun lastSeenMs(dashcamId: String): StateFlow<Long?> = seenMs[dashcamId]?.asStateFlow() ?: nullSeen

  override fun startClient() {}

  override fun selectDashcam(dashcamId: String) {
    if (_peers.value.any { it.id == dashcamId }) _activeId.value = dashcamId
  }

  override fun clipFolderName(dashcamId: String): String? =
    _peers.value.firstOrNull { it.id == dashcamId }?.let { it.folderName ?: it.name }

  override fun startClientPairing() {
    val exp = kotlin.time.Clock.System.now().toEpochMilliseconds() + PairingInvite.TTL_MS
    _client.value = ClientPairStatus.ShowingCode(SAMPLE_URI, exp)
    scope.launch {
      delay(4_000)
      if (_client.value is ClientPairStatus.ShowingCode) _client.value = ClientPairStatus.ConfirmSas("482 913", "Front windshield")
    }
  }

  override fun confirmSas(accepted: Boolean) {
    _client.value = if (accepted) ClientPairStatus.Done(front) else ClientPairStatus.Failed("Pairing cancelled.")
  }

  override fun cancelClientPairing() {
    _client.value = ClientPairStatus.Idle
  }

  override fun redeemEnroll(uri: String) {
    _client.value = ClientPairStatus.Done(front)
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

  override suspend fun createEnrollInvite(name: String, role: PeerRole, dashcamId: String?): String =
    SAMPLE_URI.replace("pair", "enroll")

  override suspend fun revokePeer(peerId: String, dashcamId: String?) {
    _peers.value = _peers.value.filterNot { it.id == peerId }
    if (_activeId.value == peerId) _activeId.value = _peers.value.firstOrNull { it.kind == PeerKind.Dashcam }?.id
    val target = dashcamId ?: _activeId.value ?: return
    statuses[target]?.let { flow ->
      flow.value?.let { s ->
        flow.value = StatusResult(s.name, s.recording, s.freeBytes, s.batteryPct, s.advKey, s.lan, s.peers.filterNot { it.id == peerId }, s.config)
      }
    }
  }

  override suspend fun pushConfig(entries: Map<String, String>, dashcamId: String?) {
    val target = dashcamId ?: _activeId.value ?: return
    statuses[target]?.let { flow ->
      flow.value?.let { s ->
        flow.value = StatusResult(s.name, s.recording, s.freeBytes, s.batteryPct, s.advKey, s.lan, s.peers, s.config + entries)
      }
    }
  }

  companion object {
    const val SAMPLE_URI = "dashlink://pair?v=1&cid=sample&dh=AAAA&sig=AAAA&psk=AAAA&exp=0&n=AAAA&lan=192.168.1.20:41234"
  }
}
