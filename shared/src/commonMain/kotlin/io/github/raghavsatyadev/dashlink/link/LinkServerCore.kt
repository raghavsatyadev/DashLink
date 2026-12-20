package io.github.raghavsatyadev.dashlink.link

import kotlin.jvm.Synchronized

/** What the Dashcam does for each command once [CommandAuthorizer] let it through. */
fun interface DashcamCommandHandler {
  /** Returns the CBOR result payload; throw [LinkException] for a user-visible failure. */
  suspend fun handle(peer: PeerRecord, type: CommandType, payload: ByteArray): ByteArray
}

/**
 * The Dashcam's transport-independent link logic behind `/v1/hs` and `/v1/ws`: KK reconnects,
 * enrollment redemption, sessions, per-IP failure limits and command authorization.
 *
 * `/v1/hs` body, first byte:
 * - `0x01 || clientId(16) || KK msg1` → `sessionId(16) || KK msg2` (msg2 payload: [StatusResult]).
 * - `0x02 || inviteNonce(16)` → `hsId(16) || KXpsk2 msg1` (Dashcam = initiator, see [NoiseHandshake]).
 * - `0x03 || hsId(16) || KXpsk2 msg2` → `sessionId(16)`; the new Client is stored with the invite's role.
 *
 * Every failure looks the same to the caller ([HsOutcome.NotFound]) and costs the same DH work.
 */
class LinkServerCore(
  private val identity: DeviceIdentity,
  private val peers: PeerStore,
  private val clock: () -> Long,
  private val name: () -> String,
  private val status: () -> StatusResult,
  private val handler: DashcamCommandHandler,
) {
  class Session(val id: String, val peerId: String, val result: HandshakeResult, val createdAtMs: Long) {
    internal var claimed = false
  }

  sealed interface HsOutcome {
    class Ok(val body: ByteArray) : HsOutcome

    data object NotFound : HsOutcome
  }

  private class PendingEnroll(val hs: NoiseHandshake, val nonce: ByteArray, val startedAtMs: Long)

  private val sessions = LinkedHashMap<String, Session>()
  private val enrolls = LinkedHashMap<String, PendingEnroll>()
  private val limiter = FailureLimiter(clock)
  private val authorizer = CommandAuthorizer(clock)
  private val decoy by lazy { LinkCrypto.newDhKey() }

  /** Called when a peer is revoked so its open sockets can be closed. */
  var onRevoked: (String) -> Unit = {}

  fun handshake(ip: String, body: ByteArray): HsOutcome {
    if (limiter.blocked(ip) || body.isEmpty()) return fail(ip)
    return runCatching {
        when (body[0]) {
          KK -> kk(body)
          ENROLL_START -> enrollStart(body)
          ENROLL_FINISH -> enrollFinish(body)
          else -> null
        }
      }
      .getOrNull()
      ?.let { HsOutcome.Ok(it) } ?: fail(ip)
  }

  private fun fail(ip: String): HsOutcome {
    limiter.recordFailure(ip)
    // Equalise work with the success path so timing doesn't reveal which ids are paired.
    runCatching { LinkCrypto.dh(decoy, identity.dh.publicKey) }
    return HsOutcome.NotFound
  }

  private fun kk(body: ByteArray): ByteArray? {
    if (body.size < 1 + DeviceIdentity.ID_LEN + LinkCrypto.EC_PUB_LEN) return null
    val idBytes = body.copyOfRange(1, 1 + DeviceIdentity.ID_LEN)
    val peer = peers.find(idBytes.toHex())
    val hs =
      NoiseHandshake(
        NoisePattern.KK,
        initiator = false,
        s = identity.dh,
        rs = peer?.dhPub ?: decoy.publicKey,
        psk = null,
        prologue = kkPrologue(idBytes),
      )
    hs.readMessage(body.copyOfRange(1 + DeviceIdentity.ID_LEN, body.size))
    if (peer == null) return null
    val msg2 = hs.writeMessage(status().copyWithAdv().toCbor())
    return newSession(peer.id, hs.result()) + msg2
  }

  private fun enrollStart(body: ByteArray): ByteArray? {
    if (body.size != 1 + 16) return null
    val nonce = body.copyOfRange(1, 17)
    val invite = peers.findInvite(nonce) ?: return null
    val prologue = concat("dashlink-enroll-v1".encodeToByteArray(), nonce, invite.expiresAtMs.toBytesBE())
    val hs = NoiseHandshake(NoisePattern.KXpsk2, true, identity.dh, null, invite.psk, prologue)
    // msg1 is only protected by the ephemeral key, so it carries nothing secret.
    val msg1 = hs.writeMessage(PairHello(name(), PeerKind.Dashcam, identity.sig.publicKey).toCbor())
    val hsId = LinkCrypto.random(16)
    putEnroll(hsId.toHex(), PendingEnroll(hs, nonce, clock()))
    return hsId + msg1
  }

  private fun enrollFinish(body: ByteArray): ByteArray? {
    if (body.size < 1 + 16 + LinkCrypto.EC_PUB_LEN) return null
    val pending = takeEnroll(body.copyOfRange(1, 17).toHex()) ?: return null
    if (clock() - pending.startedAtMs > HS_TTL_MS) return null
    val hello = pending.hs.readMessage(body.copyOfRange(17, body.size)).fromCbor<PairHello>()
    val result = pending.hs.result()
    val invite = peers.takeInvite(pending.nonce) ?: return null
    val id = DeviceIdentity.deviceIdOf(hello.sigPub, result.remoteStatic).toHex()
    peers.upsert(
      PeerRecord(
        id = id,
        name = hello.name.ifBlank { invite.name }.take(64),
        kind = PeerKind.Client,
        role = invite.role,
        dhPub = result.remoteStatic,
        sigPub = hello.sigPub,
        addedAtMs = clock(),
        enrolledBy = invite.enrolledBy,
      )
    )
    return newSession(id, result)
  }

  @Synchronized
  private fun putEnroll(id: String, pending: PendingEnroll) {
    val now = clock()
    enrolls.entries.removeAll { now - it.value.startedAtMs > HS_TTL_MS }
    while (enrolls.size >= MAX_SESSIONS) enrolls.remove(enrolls.keys.first())
    enrolls[id] = pending
  }

  @Synchronized private fun takeEnroll(id: String): PendingEnroll? = enrolls.remove(id)

  @Synchronized
  private fun dropSessions(peerId: String) {
    sessions.entries.removeAll { it.value.peerId == peerId }
  }

  @Synchronized
  private fun newSession(peerId: String, result: HandshakeResult): ByteArray {
    val id = LinkCrypto.random(16)
    val now = clock()
    sessions.entries.removeAll { now - it.value.createdAtMs > SESSION_TTL_MS }
    while (sessions.size >= MAX_SESSIONS) sessions.remove(sessions.keys.first())
    sessions[id.toHex()] = Session(id.toHex(), peerId, result, now)
    return id
  }

  /** The live session for an id, or null. Used by the file endpoints for DL1 keys. */
  @Synchronized
  fun session(id: String?): Session? {
    val s = sessions[id ?: return null] ?: return null
    if (clock() - s.createdAtMs > SESSION_TTL_MS || peers.find(s.peerId) == null) return null
    return s
  }

  /** A session's frame counters start at zero, so only one WebSocket may ever use it. */
  @Synchronized
  fun claimForSocket(id: String?): Session? = session(id)?.takeIf { !it.claimed }?.also { it.claimed = true }

  suspend fun onCommand(session: Session, msg: CommandMsg): ResponseMsg {
    val peer = peers.find(session.peerId) ?: return ResponseMsg(msg.reqId, false, "revoked")
    authorizer.authorize(peer, msg.env)?.let {
      return ResponseMsg(msg.reqId, false, it)
    }
    val env = msg.env
    return try {
      val out =
        when (env.type) {
          CommandType.GetStatus -> status().copyWithAdv().toCbor()
          CommandType.EnrollPeer -> enroll(peer, env.payload.fromCbor())
          CommandType.RevokePeer -> revoke(env.payload.fromCbor())
          else -> handler.handle(peer, env.type, env.payload)
        }
      ResponseMsg(msg.reqId, true, payload = out)
    } catch (e: LinkException) {
      ResponseMsg(msg.reqId, false, e.message)
    } catch (e: Exception) {
      ResponseMsg(msg.reqId, false, "failed")
    }
  }

  private fun enroll(admin: PeerRecord, p: EnrollPeerPayload): ByteArray {
    if (p.psk.size != 32 || p.nonce.size != 16) throw LinkException("bad invite")
    val maxExp = clock() + PairingInvite.TTL_MS + 60_000
    peers.addInvite(PendingInvite(p.nonce, p.psk, p.role, p.name.take(64), minOf(p.expiresAtMs, maxExp), admin.id))
    return ByteArray(0)
  }

  private fun revoke(p: RevokePeerPayload): ByteArray {
    if (!forget(p.peerId)) throw LinkException("unknown peer")
    return ByteArray(0)
  }

  /** Removes a peer (rotating the beacon key) and ends its sessions; also used by the Dashcam's own UI. */
  fun forget(peerId: String): Boolean {
    if (!peers.revoke(peerId)) return false
    dropSessions(peerId)
    onRevoked(peerId)
    return true
  }

  private fun StatusResult.copyWithAdv() =
    StatusResult(
      name = name,
      recording = recording,
      freeBytes = freeBytes,
      batteryPct = batteryPct,
      advKey = this@LinkServerCore.peers.advKey(),
      lan = lan,
      peers = this@LinkServerCore.peers.peers.value.map { PeerSummary(it.id, it.name, it.kind, it.role, it.addedAtMs) },
      config = config,
      stateLabel = stateLabel,
      thermalLabel = thermalLabel,
      speedMps = speedMps,
      gpsFix = gpsFix,
      eventsCount = eventsCount,
      micMuted = micMuted,
      charging = charging,
      parked = parked,
    )

  companion object {
    const val KK: Byte = 1
    const val ENROLL_START: Byte = 2
    const val ENROLL_FINISH: Byte = 3
    const val SESSION_TTL_MS = 12 * 60 * 60 * 1000L
    private const val HS_TTL_MS = 30_000L
    private const val MAX_SESSIONS = 16

    fun kkPrologue(clientId: ByteArray): ByteArray = concat("dashlink-kk-v1".encodeToByteArray(), clientId)
  }
}

/** Blocks an address after [max] failed handshakes in [windowMs]. */
class FailureLimiter(private val clock: () -> Long, private val max: Int = 10, private val windowMs: Long = 60_000) {
  private val failures = LinkedHashMap<String, ArrayDeque<Long>>()

  @Synchronized
  fun blocked(ip: String): Boolean {
    val q = failures[ip] ?: return false
    val now = clock()
    while (q.isNotEmpty() && now - q.first() > windowMs) q.removeFirst()
    return q.size >= max
  }

  @Synchronized
  fun recordFailure(ip: String) {
    val q = failures.getOrPut(ip) { ArrayDeque() }
    q.addLast(clock())
    if (q.size > max) q.removeFirst()
    if (failures.size > 256) failures.remove(failures.keys.first())
  }
}
