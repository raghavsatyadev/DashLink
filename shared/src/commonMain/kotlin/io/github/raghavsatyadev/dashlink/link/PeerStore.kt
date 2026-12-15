@file:OptIn(ExperimentalSerializationApi::class)

package io.github.raghavsatyadev.dashlink.link

import io.github.raghavsatyadev.appkit.crypto.SecretStore
import kotlin.io.encoding.Base64
import kotlin.jvm.Synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.ByteString

@Serializable
enum class PeerRole {
  /** May sign destructive commands (delete, enroll, revoke, update, reset, config). */
  Admin,
  /** Read-only: status, lists, downloads, preview. */
  Viewer,
}

@Serializable
enum class PeerKind {
  Dashcam,
  Client,
}

/** A paired device. Public keys only, plus the Dashcam's beacon key on Client devices. */
@Serializable
data class PeerRecord(
  val id: String,
  val name: String,
  val kind: PeerKind,
  val role: PeerRole,
  @ByteString val dhPub: ByteArray,
  @ByteString val sigPub: ByteArray,
  val addedAtMs: Long,
  /** Who enrolled this peer (device id), or null for the first, QR-paired owner. */
  val enrolledBy: String? = null,
  /** Last LAN addresses seen (host:port), a hint for reconnects. */
  val lastLan: List<String> = emptyList(),
  /** On a Client: the Dashcam's current BLE beacon key. Empty on the Dashcam's own records. */
  @ByteString val advKey: ByteArray = ByteArray(0),
) {
  override fun equals(other: Any?): Boolean = other is PeerRecord && other.id == id && other.lastLan == lastLan &&
    other.role == role && other.name == name && other.advKey.contentEquals(advKey)

  override fun hashCode(): Int = id.hashCode()
}

/** An enrollment the ADMIN approved but the new Client has not redeemed yet (Dashcam side). */
@Serializable
class PendingInvite(
  @ByteString val nonce: ByteArray,
  @ByteString val psk: ByteArray,
  val role: PeerRole,
  val name: String,
  val expiresAtMs: Long,
  val enrolledBy: String,
)

@Serializable
private class PeerFile(
  val peers: List<PeerRecord> = emptyList(),
  val invites: List<PendingInvite> = emptyList(),
)

/**
 * Paired peers, pending invites and (on the Dashcam) the BLE beacon key, all kept in the
 * [SecretStore], never Room or prefs. Revoking a peer rotates [advKey] so a revoked Client can no
 * longer recognise the beacon; remaining Clients learn the new key from [StatusResult].
 */
class PeerStore(private val secrets: SecretStore, private val clock: () -> Long) {
  private val _peers = MutableStateFlow(load().peers)
  val peers: StateFlow<List<PeerRecord>> = _peers.asStateFlow()

  private var invites: List<PendingInvite> = load().invites

  fun find(id: String): PeerRecord? = _peers.value.firstOrNull { it.id == id }

  fun findByDhPub(dhPub: ByteArray): PeerRecord? =
    _peers.value.firstOrNull { LinkCrypto.constantTimeEquals(it.dhPub, dhPub) }

  @Synchronized
  fun upsert(peer: PeerRecord) {
    _peers.value = _peers.value.filterNot { it.id == peer.id } + peer
    save()
  }

  @Synchronized
  fun revoke(id: String): Boolean {
    val before = _peers.value
    _peers.value = before.filterNot { it.id == id }
    if (before.size == _peers.value.size) return false
    rotateAdvKey()
    save()
    return true
  }

  @Synchronized
  fun addInvite(invite: PendingInvite) {
    val now = clock()
    invites = invites.filter { it.expiresAtMs > now } + invite
    save()
  }

  @Synchronized
  fun findInvite(nonce: ByteArray): PendingInvite? {
    val now = clock()
    return invites.firstOrNull { LinkCrypto.constantTimeEquals(it.nonce, nonce) && it.expiresAtMs > now }
  }

  /** Single-use: returns and removes the live invite with this nonce. */
  @Synchronized
  fun takeInvite(nonce: ByteArray): PendingInvite? {
    val now = clock()
    val hit = invites.firstOrNull { LinkCrypto.constantTimeEquals(it.nonce, nonce) && it.expiresAtMs > now }
    invites = invites.filter { it !== hit && it.expiresAtMs > now }
    save()
    return hit
  }

  /** The Dashcam's 32-byte beacon key, created on first use. */
  @Synchronized
  fun advKey(): ByteArray =
    secrets.get(ADV_KEY)?.let { runCatching { Base64.decode(it) }.getOrNull() }?.takeIf { it.size == 32 }
      ?: rotateAdvKey()

  @Synchronized
  fun rotateAdvKey(): ByteArray {
    val key = LinkCrypto.random(32)
    secrets.put(ADV_KEY, Base64.encode(key))
    return key
  }

  @Synchronized
  fun wipe() {
    _peers.value = emptyList()
    invites = emptyList()
    secrets.remove(PEERS)
    secrets.remove(ADV_KEY)
  }

  private fun load(): PeerFile =
    secrets.get(PEERS)?.let { runCatching { Base64.decode(it).fromCbor<PeerFile>() }.getOrNull() } ?: PeerFile()

  private fun save() {
    if (!secrets.available) return
    secrets.put(PEERS, Base64.encode(PeerFile(_peers.value, invites).toCbor()))
  }

  private companion object {
    const val PEERS = "link-peers"
    const val ADV_KEY = "link-adv-key"
  }
}

/** BLE beacon: `HMAC(advKey, floor(unixSeconds / 900))[:8]`, rotating every 15 minutes. */
object BeaconTag {
  const val WINDOW_S = 900L
  const val LEN = 8

  fun at(advKey: ByteArray, unixSeconds: Long): ByteArray =
    LinkCrypto.hmac(advKey, (unixSeconds / WINDOW_S).toBytesBE()).copyOf(LEN)

  /** Accepts the current window and its neighbours, for clock skew between the two phones. */
  fun matches(advKey: ByteArray, tag: ByteArray, unixSeconds: Long): Boolean =
    listOf(-WINDOW_S, 0L, WINDOW_S).any { LinkCrypto.constantTimeEquals(at(advKey, unixSeconds + it), tag) }
}
