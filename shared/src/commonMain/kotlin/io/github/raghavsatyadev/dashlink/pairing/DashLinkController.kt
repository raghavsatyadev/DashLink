package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.offload.OffloadLink
import io.github.raghavsatyadev.dashlink.offload.SessionOffloadLink
import io.github.raghavsatyadev.appkit.crypto.SecretStore
import io.github.raghavsatyadev.appkit.lan.LanDiscovery
import io.github.raghavsatyadev.dashlink.link.ClientLink
import io.github.raghavsatyadev.dashlink.link.ClientLinkManager
import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.DashcamCommandHandler
import io.github.raghavsatyadev.dashlink.link.DeviceIdentity
import io.github.raghavsatyadev.dashlink.link.EnrollPeerPayload
import io.github.raghavsatyadev.dashlink.link.IdentityStore
import io.github.raghavsatyadev.dashlink.link.LinkCrypto
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.link.LinkServerCore
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.ListSegmentsResult
import io.github.raghavsatyadev.dashlink.link.LockEventPayload
import io.github.raghavsatyadev.dashlink.link.PairingInvite
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.PeerRole
import io.github.raghavsatyadev.dashlink.link.PeerStore
import io.github.raghavsatyadev.dashlink.link.PreviewFrame
import io.github.raghavsatyadev.dashlink.link.PreviewFrameMsg
import io.github.raghavsatyadev.dashlink.link.RevokePeerPayload
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.link.SetConfigPayload
import io.github.raghavsatyadev.dashlink.link.SetParkedPayload
import io.github.raghavsatyadev.dashlink.link.StartPreviewPayload
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.link.TransportAttempt
import io.github.raghavsatyadev.dashlink.link.TransportCaps
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.localLanAddresses
import io.github.raghavsatyadev.dashlink.link.toCbor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The real [LinkController]. Keys and peers live only in [secrets] (Keystore / DPAPI backed); the
 * Dashcam's HTTP/WS server and BLE run in the platform app and reach the shared logic through
 * [serverCore], [identity] and [peerStore].
 */
class DashLinkController(
  secrets: SecretStore,
  private val scope: CoroutineScope,
  private val clock: () -> Long,
  private val deviceName: () -> String,
  discovery: LanDiscovery? = null,
  caps: () -> TransportCaps = { TransportCaps() },
  ble: TransportAttempt? = null,
  hotspot: TransportAttempt? = null,
  private val announcer: PairingAnnouncer = PairingAnnouncer.Silent,
) : LinkController {
  val identity: DeviceIdentity by lazy { IdentityStore(secrets).loadOrCreate() }
  val peerStore = PeerStore(secrets, clock)

  /** The Dashcam's own `host:port` list for `/v1/hs`; set by the server once it is listening. */
  var dashcamLan: () -> List<String> = { emptyList() }

  /** Starts the Dashcam server/mDNS/BLE if needed; set by the platform so `PairHello.lan` is filled during onboarding. */
  var ensureDashcamReady: (suspend () -> Unit)? = null

  private val clientLink by lazy { ClientLink(identity, peerStore, clock, deviceName) }
  private val manager by lazy { ClientLinkManager(clientLink, peerStore, discovery, caps, ble, hotspot) }
  private val listener by lazy { ClientPairingListener(identity, peerStore, clock, deviceName, ::localLanAddresses) }
  private val dashcamPairing by lazy { DashcamPairing(identity, peerStore, clock, deviceName) { dashcamLan() } }
  private var core: LinkServerCore? = null

  override val myDeviceId: String
    get() = identity.deviceIdHex

  override val peers: StateFlow<List<PeerRecord>> = peerStore.peers

  private val _client = MutableStateFlow<ClientPairStatus>(ClientPairStatus.Idle)
  override val clientPairing: StateFlow<ClientPairStatus> = _client.asStateFlow()

  private val _dash = MutableStateFlow<DashPairStatus>(DashPairStatus.Idle)
  override val dashPairing: StateFlow<DashPairStatus> = _dash.asStateFlow()

  private val _link = MutableStateFlow<LinkState>(LinkState.NotPaired)
  override val linkState: StateFlow<LinkState> = _link.asStateFlow()

  private val _status = MutableStateFlow<StatusResult?>(null)
  override val dashcamStatus: StateFlow<StatusResult?> = _status.asStateFlow()

  private var clientStarted = false
  private val clientJobs = mutableListOf<Job>()

  /** Shared Dashcam logic for the platform server; created once. */
  fun serverCore(status: () -> StatusResult, handler: DashcamCommandHandler): LinkServerCore =
    core ?: LinkServerCore(identity, peerStore, clock, deviceName, status, handler).also { core = it }

  /** Clears the server core when leaving Dashcam role so revokePeer routes to the remote Dashcam. */
  fun clearServerCore() {
    core = null
  }

  /** The connected Dashcam for "Download All & Clear", or null when it isn't reachable over Wi-Fi. */
  fun offloadLink(): OffloadLink? {
    val session = manager.session.value?.takeIf { it.hostPort != null } ?: return null
    return SessionOffloadLink(session, manager.dashcam()?.name ?: "Dashcam")
  }

  override fun startClient() {
    if (clientStarted) return
    clientStarted = true
    manager.start(scope)
    clientJobs += scope.launch { manager.state.collect { _link.value = it } }
    clientJobs += scope.launch {
      manager.session.collectLatest { s ->
        if (s == null) return@collectLatest
        _status.value =
          runCatching { s.command(CommandType.GetStatus, ByteArray(0), identity.sig, clock()).fromCbor<StatusResult>() }
            .getOrNull()
      }
    }
    clientJobs += scope.launch {
      listener.status.collect {
        _client.value = it
        // Only now has the Client been stored and the Dashcam acknowledged, so the dial can succeed.
        if (it is ClientPairStatus.Done) manager.reconnectNow()
      }
    }
  }

  /** Stops Client reconnect, discovery, and pairing listener when switching to Dashcam role. */
  fun stopClient() {
    if (!clientStarted) return
    clientStarted = false
    clientJobs.forEach { it.cancel() }
    clientJobs.clear()
    scope.launch {
      manager.stop()
      listener.stop()
    }
    _status.value = null
    _link.value = LinkState.NotPaired
  }

  override fun startClientPairing() {
    startClient()
    scope.launch { listener.start(scope) }
  }

  override fun confirmSas(accepted: Boolean) {
    listener.confirmSas(accepted)
  }

  override fun cancelClientPairing() {
    scope.launch { listener.stop() }
  }

  override fun redeemEnroll(uri: String) {
    startClient()
    scope.launch {
      _client.value = ClientPairStatus.Handshaking
      try {
        val invite = PairingInvite.parse(uri.trim(), clock())
        val (record, session) = clientLink.redeemEnroll(invite, scope)
        // The manager owns the long-lived connection; this one only proved the enrollment.
        session.close()
        manager.reconnectNow()
        _client.value = ClientPairStatus.Done(record)
      } catch (e: Throwable) {
        _client.value = ClientPairStatus.Failed((e as? LinkException)?.message ?: "Couldn't join the dashcam")
      }
    }
  }

  override fun pairFromQr(uri: String) {
    if (_dash.value is DashPairStatus.Connecting || _dash.value is DashPairStatus.ConfirmSas) return
    _dash.value = DashPairStatus.Connecting
    dashPairJob = scope.launch {
      try {
        val invite = PairingInvite.parse(uri.trim(), clock())
        // A failed server start must not block pairing; the Dashcam just advertises no LAN address.
        try {
          ensureDashcamReady?.invoke()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Throwable) {}
        val client =
          dashcamPairing.pair(invite, onSas = { sas, name ->
            _dash.value = DashPairStatus.ConfirmSas(sas, name)
            announcer.confirmTone()
            announcer.speakSas(sas)
          })
        _dash.value = DashPairStatus.Done(client)
        announcer.confirmTone()
        announcer.say("Paired with ${client.name}.")
      } catch (e: Throwable) {
        if (e is CancellationException) throw e
        val reason = (e as? LinkException)?.message ?: "Pairing failed. Show a new code on the other device."
        _dash.value = DashPairStatus.Failed(reason)
        announcer.errorTone()
        announcer.say("Pairing failed.")
      }
    }
  }

  override fun resetDashPairing() {
    // Closing the socket mid-handshake means the Dashcam never stores the Client.
    dashPairJob?.cancel()
    dashPairJob = null
    _dash.value = DashPairStatus.Idle
  }

  private var dashPairJob: Job? = null

  override suspend fun createEnrollInvite(name: String, role: PeerRole): String {
    val session = manager.session.value ?: throw LinkException("Connect to the dashcam first")
    val dash = manager.dashcam() ?: throw LinkException("No dashcam paired")
    val psk = LinkCrypto.random(32)
    val nonce = LinkCrypto.random(16)
    val exp = clock() + PairingInvite.TTL_MS
    try {
      session.command(CommandType.EnrollPeer, EnrollPeerPayload(psk, role, exp, nonce, name).toCbor(), identity.sig, clock())
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can add devices") else e
    }
    val lan = listOfNotNull(session.hostPort).ifEmpty { dash.lastLan }
    return PairingInvite(PairingInvite.Kind.Enroll, dash.id, dash.dhPub, dash.sigPub, psk, exp, nonce, lan).toUri()
  }

  override suspend fun revokePeer(peerId: String) {
    val local = peerStore.find(peerId)
    when {
      // Dashcam side, or a Client forgetting its Dashcam.
      core != null || local?.kind == PeerKind.Dashcam -> {
        core?.forget(peerId) ?: peerStore.revoke(peerId)
        if (local?.kind == PeerKind.Dashcam) _status.value = null
      }
      else -> {
        val session = manager.session.value ?: throw LinkException("Connect to the dashcam first")
        try {
          session.command(CommandType.RevokePeer, RevokePeerPayload(peerId).toCbor(), identity.sig, clock())
        } catch (e: LinkException) {
          throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can remove devices") else e
        }
        _status.value =
          runCatching { session.command(CommandType.GetStatus, ByteArray(0), identity.sig, clock()).fromCbor<StatusResult>() }
            .getOrNull()
      }
    }
  }

  override suspend fun pushConfig(entries: Map<String, String>) {
    val session = manager.session.value ?: throw LinkException("Connect to the dashcam first")
    try {
      session.command(CommandType.SetConfig, SetConfigPayload(entries).toCbor(), identity.sig, clock())
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can change its settings") else e
    }
    _status.value =
      runCatching { session.command(CommandType.GetStatus, ByteArray(0), identity.sig, clock()).fromCbor<StatusResult>() }
        .getOrNull() ?: _status.value
  }

  private val sharedPreview: Flow<PreviewFrame> by lazy {
    channelFlow {
        manager.session.collectLatest { session ->
          if (session == null) return@collectLatest
          val started =
            runCatching {
                session.command(
                  CommandType.StartPreview,
                  StartPreviewPayload(maxFps = 10, maxWidth = 640).toCbor(),
                  identity.sig,
                  clock(),
                )
              }
              .isSuccess
          if (!started) return@collectLatest
          try {
            session.peer.events.filterIsInstance<PreviewFrameMsg>().collect { msg ->
              trySend(PreviewFrame(msg.jpeg, msg.timestampMs))
            }
          } finally {
            withContext(NonCancellable) {
              withTimeoutOrNull(1_500L) {
                runCatching { session.command(CommandType.StopPreview, ByteArray(0), identity.sig, clock()) }
              }
            }
          }
        }
      }
      .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 500L), replay = 0)
  }

  override val previewFrames: Flow<PreviewFrame>
    get() = sharedPreview

  override suspend fun lockEvent(segmentId: String?) {
    val session = manager.session.value ?: throw LinkException("Connect to the dashcam first")
    session.command(CommandType.LockEvent, LockEventPayload(segmentId).toCbor(), identity.sig, clock())
  }

  override suspend fun setParked(parked: Boolean) {
    val session = manager.session.value ?: throw LinkException("Connect to the dashcam first")
    try {
      session.command(CommandType.SetParked, SetParkedPayload(parked).toCbor(), identity.sig, clock())
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can park it") else e
    }
    refreshStatus()
  }

  override suspend fun listSegments(): List<SegmentInfo> {
    val session = manager.session.value ?: return emptyList()
    return runCatching {
        session.command(CommandType.ListSegments, ByteArray(0), identity.sig, clock()).fromCbor<ListSegmentsResult>().segments
      }
      .getOrDefault(emptyList())
  }

  override suspend fun refreshStatus(): StatusResult? {
    val session = manager.session.value ?: return null
    val fresh =
      runCatching { session.command(CommandType.GetStatus, ByteArray(0), identity.sig, clock()).fromCbor<StatusResult>() }
        .getOrNull()
    if (fresh != null) _status.value = fresh
    return fresh
  }

  override suspend fun pushUpdate(
    versionCode: Long,
    sizeBytes: Long,
    sha256: ByteArray,
    readChunk: suspend (index: Long, size: Int) -> ByteArray,
    onProgress: (Float) -> Unit,
  ) {
    val session = manager.session.value ?: throw LinkException("Connect to the dashcam over Wi-Fi first")
    try {
      session.pushUpdate(versionCode, sizeBytes, sha256, readChunk, onProgress)
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can push updates") else e
    }
  }
}
