package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.appkit.crypto.SecretStore
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.appkit.lan.LanDiscovery
import io.github.raghavsatyadev.dashlink.link.ClientLink
import io.github.raghavsatyadev.dashlink.link.ClientLinkManager
import io.github.raghavsatyadev.dashlink.link.ClientSession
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
import io.github.raghavsatyadev.dashlink.link.RevokePeerPayload
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.link.SetConfigPayload
import io.github.raghavsatyadev.dashlink.link.SetParkedPayload
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.link.TransportAttempt
import io.github.raghavsatyadev.dashlink.link.TransportCaps
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.localLanAddresses
import io.github.raghavsatyadev.dashlink.link.toCbor
import io.github.raghavsatyadev.dashlink.offload.OffloadLink
import io.github.raghavsatyadev.dashlink.offload.SessionOffloadLink
import kotlin.jvm.Synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
  internal val manager by lazy { ClientLinkManager(clientLink, peerStore, discovery, caps, ble, hotspot) }
  private val listener by lazy { ClientPairingListener(identity, peerStore, clock, deviceName, ::localLanAddresses) }
  private val dashcamPairing by lazy { DashcamPairing(identity, peerStore, clock, deviceName) { dashcamLan() } }
  private var core: LinkServerCore? = null

  private val runtimes = mutableMapOf<String, DashcamRuntime>()

  override val myDeviceId: String
    get() = identity.deviceIdHex

  override val peers: StateFlow<List<PeerRecord>> = peerStore.peers

  override val activeDashcamId: StateFlow<String?> = peerStore.activeDashcamId

  private val _client = MutableStateFlow<ClientPairStatus>(ClientPairStatus.Idle)
  override val clientPairing: StateFlow<ClientPairStatus> = _client.asStateFlow()

  private val _dash = MutableStateFlow<DashPairStatus>(DashPairStatus.Idle)
  override val dashPairing: StateFlow<DashPairStatus> = _dash.asStateFlow()

  override val pairingStoreWarning: StateFlow<String?> = peerStore.storeWarning

  private var clientStarted = false
  private val clientJobs = mutableListOf<Job>()
  private var dashPairJob: Job? = null

  private val emptyLinkState = MutableStateFlow<LinkState>(LinkState.NotPaired)
  private val emptyStatus = MutableStateFlow<StatusResult?>(null)
  private val emptySeen = MutableStateFlow<Long?>(null)

  /** Shared Dashcam logic for the platform server; created once. */
  fun serverCore(status: () -> StatusResult, handler: DashcamCommandHandler): LinkServerCore =
    core ?: LinkServerCore(identity, peerStore, clock, deviceName, status, handler).also { core = it }

  /** Clears the server core when leaving Dashcam role so revokePeer routes to the remote Dashcam. */
  fun clearServerCore() {
    core = null
  }

  override fun linkState(dashcamId: String): StateFlow<LinkState> =
    if (dashcamId.isBlank()) emptyLinkState else manager.state(dashcamId)

  override fun status(dashcamId: String): StateFlow<StatusResult?> =
    if (dashcamId.isBlank()) emptyStatus else runtimeFor(dashcamId).status

  override fun lastSeenMs(dashcamId: String): StateFlow<Long?> =
    if (dashcamId.isBlank()) emptySeen else runtimeFor(dashcamId).lastSeenMs

  override fun previewFrames(dashcamId: String): Flow<PreviewFrame> =
    if (dashcamId.isBlank()) emptyFlow() else runtimeFor(dashcamId).previewStream()

  /** The connected Dashcam for "Download All & Clear", or null when it isn't reachable over Wi-Fi. */
  fun offloadLink(dashcamId: String? = null): OffloadLink? {
    val targetId = dashcamId ?: manager.dashcam()?.id ?: return null
    val session = manager.session(targetId).value?.takeIf { it.hostPort != null } ?: return null
    if (session.peer.channel.peerId != targetId) return null
    val peer = peerStore.find(targetId) ?: return null
    val folder = peerStore.folderNameFor(peer.id) ?: peer.name
    return SessionOffloadLink(session, peer.id, folder)
  }

  override fun selectDashcam(dashcamId: String) {
    manager.selectDashcam(dashcamId)
  }

  fun setForeground(inForeground: Boolean) {
    manager.setForeground(inForeground)
  }

  fun hold(dashcamId: String) {
    manager.hold(dashcamId)
  }

  fun release(dashcamId: String) {
    manager.release(dashcamId)
  }

  override fun clipFolderName(dashcamId: String): String? = peerStore.folderNameFor(dashcamId)

  private fun requireSession(dashcamId: String?): ClientSession {
    val targetId = dashcamId ?: manager.dashcam()?.id ?: throw LinkException("Connect to the dashcam first")
    val name = peerStore.find(targetId)?.name ?: "this dashcam"
    val session = manager.session(targetId).value
    if (session == null || session.peer.channel.peerId != targetId) {
      throw LinkException("Not connected to $name")
    }
    return session
  }

  override fun startClient() {
    if (clientStarted) return
    clientStarted = true
    manager.start(scope)
    clientJobs += scope.launch {
      peerStore.peers
        .map { list -> list.filter { it.kind == PeerKind.Dashcam }.map { it.id }.toSet() }
        .distinctUntilChanged()
        .collect { ids -> reconcileRuntimes(ids) }
    }
    clientJobs += scope.launch {
      listener.status.collect {
        _client.value = it
        if (it is ClientPairStatus.Done) manager.kick(it.dashcam.id)
      }
    }
  }

  /** Stops Client reconnect, discovery, and pairing listener when switching to Dashcam role. */
  fun stopClient() {
    if (!clientStarted) return
    clientStarted = false
    clientJobs.forEach { it.cancel() }
    clientJobs.clear()
    stopAllRuntimes()
    scope.launch {
      manager.stop()
      listener.stop()
    }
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
        session.close()
        manager.kick(record.id)
        _client.value = ClientPairStatus.Done(record)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        DiagnosticsManager.log(LogLevel.WARN, "DashLink", "Enroll invite redeem failed", e)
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
        try {
          ensureDashcamReady?.invoke()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          DiagnosticsManager.log(LogLevel.WARN, "DashLink", "Dashcam link pre-start failed before QR pairing", e)
        }
        val client =
          dashcamPairing.pair(invite, onSas = { sas, name ->
            _dash.value = DashPairStatus.ConfirmSas(sas, name)
            announcer.confirmTone()
            announcer.speakSas(sas)
          })
        _dash.value = DashPairStatus.Done(client)
        announcer.confirmTone()
        announcer.say("Paired with ${client.name}.")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val reason = (e as? LinkException)?.message ?: "Pairing failed. Show a new code on the other device."
        _dash.value = DashPairStatus.Failed(reason)
        announcer.errorTone()
        announcer.say("Pairing failed.")
      }
    }
  }

  override fun resetDashPairing() {
    dashPairJob?.cancel()
    dashPairJob = null
    _dash.value = DashPairStatus.Idle
  }

  override suspend fun createEnrollInvite(name: String, role: PeerRole, dashcamId: String?): String {
    val session = requireSession(dashcamId)
    val dash = peerStore.find(session.peer.channel.peerId) ?: throw LinkException("No dashcam paired")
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

  override suspend fun revokePeer(peerId: String, dashcamId: String?) {
    val local = peerStore.find(peerId)
    when {
      core != null || local?.kind == PeerKind.Dashcam -> {
        core?.forget(peerId) ?: peerStore.revoke(peerId)
        if (local?.kind == PeerKind.Dashcam) {
          removeRuntime(peerId)
          manager.dropSession(peerId)
        }
      }
      else -> {
        val targetId = dashcamId ?: manager.dashcam()?.id ?: throw LinkException("Connect to the dashcam first")
        val session = requireSession(targetId)
        try {
          session.command(CommandType.RevokePeer, RevokePeerPayload(peerId).toCbor(), identity.sig, clock())
        } catch (e: LinkException) {
          throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can remove devices") else e
        }
        runtimeFor(targetId).refreshStatus()
      }
    }
  }

  override suspend fun pushConfig(entries: Map<String, String>, dashcamId: String?) {
    val targetId = dashcamId ?: manager.dashcam()?.id ?: throw LinkException("Connect to the dashcam first")
    val session = requireSession(targetId)
    try {
      session.command(CommandType.SetConfig, SetConfigPayload(entries).toCbor(), identity.sig, clock())
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can change its settings") else e
    }
    runtimeFor(targetId).refreshStatus()
  }

  override suspend fun lockEvent(segmentId: String?, dashcamId: String?) {
    val targetId = dashcamId ?: manager.dashcam()?.id ?: throw LinkException("Connect to the dashcam first")
    val session = requireSession(targetId)
    session.command(CommandType.LockEvent, LockEventPayload(segmentId).toCbor(), identity.sig, clock())
    runtimeFor(targetId).refreshStatus()
  }

  override suspend fun setParked(parked: Boolean, dashcamId: String?) {
    val targetId = dashcamId ?: manager.dashcam()?.id ?: throw LinkException("Connect to the dashcam first")
    val session = requireSession(targetId)
    try {
      session.command(CommandType.SetParked, SetParkedPayload(parked).toCbor(), identity.sig, clock())
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can park it") else e
    }
    refreshStatus(targetId)
  }

  override suspend fun listSegments(dashcamId: String): List<SegmentInfo> {
    val session = manager.session(dashcamId).value ?: return emptyList()
    return runCatching {
        session.command(CommandType.ListSegments, ByteArray(0), identity.sig, clock()).fromCbor<ListSegmentsResult>().segments
      }
      .getOrDefault(emptyList())
  }

  override suspend fun refreshStatus(dashcamId: String): StatusResult? = runtimeFor(dashcamId).refreshStatus()

  override suspend fun pushUpdate(
    dashcamId: String,
    versionCode: Long,
    sizeBytes: Long,
    sha256: ByteArray,
    readChunk: suspend (index: Long, size: Int) -> ByteArray,
    onProgress: (Float) -> Unit,
  ) {
    val session = requireSession(dashcamId)
    try {
      session.pushUpdate(versionCode, sizeBytes, sha256, readChunk, onProgress)
    } catch (e: LinkException) {
      throw if (e.message == "forbidden") LinkException("Only the dashcam's owner can push updates") else e
    }
  }

  @Synchronized
  private fun runtimeFor(dashcamId: String): DashcamRuntime =
    runtimes.getOrPut(dashcamId) {
      DashcamRuntime(dashcamId, manager.session(dashcamId), { identity }, clock, scope).also {
        if (clientStarted) it.start()
      }
    }

  @Synchronized
  private fun reconcileRuntimes(ids: Set<String>) {
    val removed = runtimes.keys - ids
    for (id in removed) runtimes.remove(id)?.clear()
    for (id in ids) runtimeFor(id).start()
  }

  @Synchronized
  private fun removeRuntime(dashcamId: String) {
    runtimes.remove(dashcamId)?.clear()
  }

  @Synchronized
  private fun stopAllRuntimes() {
    runtimes.values.forEach { it.stop() }
  }
}
