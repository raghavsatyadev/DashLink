@file:OptIn(ExperimentalSerializationApi::class)

package io.github.raghavsatyadev.dashlink.link

import io.github.raghavsatyadev.appkit.crypto.SecretStore
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.dashlink.offload.LibraryNames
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
  /** Stable clip library folder name latched at first use, so renaming the dashcam keeps clips visible. */
  val folderName: String? = null,
) {
  override fun equals(other: Any?): Boolean = other is PeerRecord && other.id == id && other.lastLan == lastLan &&
    other.role == role && other.name == name && other.advKey.contentEquals(advKey) && other.folderName == folderName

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
  private val _storeWarning = MutableStateFlow<String?>(null)
  val storeWarning: StateFlow<String?> = _storeWarning.asStateFlow()

  private val initial = load()
  private val _peers = MutableStateFlow(initial.peers)
  val peers: StateFlow<List<PeerRecord>> = _peers.asStateFlow()

  private val folderOwners: MutableMap<String, String> = loadFolderOwners(initial.peers)

  private val _activeDashcamId = MutableStateFlow(secrets.get(ACTIVE_DASHCAM))
  val activeDashcamId: StateFlow<String?> = _activeDashcamId.asStateFlow()

  private var invites: List<PendingInvite> = initial.invites

  fun find(id: String): PeerRecord? = _peers.value.firstOrNull { it.id == id }

  /** The Dashcam's stable clip folder name, set when it was paired (see [upsert]). */
  fun folderNameFor(id: String): String? = find(id)?.let { it.folderName ?: it.name }

  fun findByDhPub(dhPub: ByteArray): PeerRecord? =
    _peers.value.firstOrNull { LinkCrypto.constantTimeEquals(it.dhPub, dhPub) }

  @Synchronized
  fun setActiveDashcam(id: String?) {
    if (_activeDashcamId.value == id) return
    _activeDashcamId.value = id
    if (!secrets.available) return
    if (id == null) secrets.remove(ACTIVE_DASHCAM) else secrets.put(ACTIVE_DASHCAM, id)
  }

  /** Adds or replaces a peer. A Dashcam keeps its clip folder when paired again under a new name. */
  @Synchronized
  fun upsert(peer: PeerRecord) {
    val current = _peers.value
    val idx = current.indexOfFirst { it.id == peer.id }
    val folder = peer.folderName ?: current.getOrNull(idx)?.folderName ?: newFolderName(peer, current)
    val stored = peer.copy(folderName = folder)
    _peers.value =
      if (idx >= 0) current.toMutableList().apply { set(idx, stored) }
      else current + stored
    if (stored.kind == PeerKind.Dashcam && !stored.folderName.isNullOrBlank()) {
      if (folderOwners[stored.folderName] != stored.id) {
        folderOwners[stored.folderName] = stored.id
        saveFolderOwners()
      }
    }
    save()
  }

  /** Changes a peer only if it is still paired, so a late handshake can't bring back a forgotten one. */
  @Synchronized
  fun update(id: String, change: (PeerRecord) -> PeerRecord) {
    find(id)?.let { upsert(change(it)) }
  }

  /** The Dashcam's name, with a short id when another Dashcam already owns or uses that folder. */
  private fun newFolderName(peer: PeerRecord, others: List<PeerRecord>): String? {
    if (peer.kind != PeerKind.Dashcam) return null
    folderOwners.entries.firstOrNull { it.value == peer.id }?.key?.let { return it }
    val name = peer.name.ifBlank { "Dashcam" }
    val safeName = LibraryNames.safe(name)
    val takenByActive = others.any {
      it.id != peer.id && it.folderName?.let(LibraryNames::safe).equals(safeName, ignoreCase = true)
    }
    val takenByOwner = folderOwners.entries.any { (folder, ownerId) ->
      ownerId != peer.id && LibraryNames.safe(folder).equals(safeName, ignoreCase = true)
    }
    return if (takenByActive || takenByOwner) "${name.take(50)} (${peer.id.take(6)})" else name
  }

  @Synchronized
  fun revoke(id: String): Boolean {
    val before = _peers.value
    _peers.value = before.filterNot { it.id == id }
    if (before.size == _peers.value.size) return false
    if (_activeDashcamId.value == id) {
      setActiveDashcam(_peers.value.firstOrNull { it.kind == PeerKind.Dashcam }?.id)
    }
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
    _activeDashcamId.value = null
    invites = emptyList()
    folderOwners.clear()
    secrets.remove(PEERS)
    secrets.remove(PEERS_BACKUP)
    secrets.remove(ADV_KEY)
    secrets.remove(ACTIVE_DASHCAM)
    secrets.remove(FOLDER_OWNERS)
  }

  private fun load(): PeerFile {
    if (!secrets.available) {
      _storeWarning.value = "Secure storage is unavailable. Pairings won't survive a restart."
      return PeerFile()
    }
    val raw = secrets.get(PEERS) ?: return PeerFile()
    return runCatching { withFolders(Base64.decode(raw).fromCbor<PeerFile>()) }
      .getOrElse { err ->
        runCatching { secrets.put(PEERS_BACKUP, raw) }
        DiagnosticsManager.log(
          LogLevel.WARN,
          "PeerStore",
          "Pairing store could not be decoded; backed up raw blob",
          err,
        )
        _storeWarning.value = "Pairings couldn't be read. Pair again."
        PeerFile()
      }
  }

  /** Pairings saved before folders were latched keep the folder they used so far: the name. */
  private fun withFolders(file: PeerFile) =
    PeerFile(
      file.peers.map {
        if (it.kind == PeerKind.Dashcam && it.folderName == null) it.copy(folderName = it.name.ifBlank { "Dashcam" }) else it
      },
      file.invites,
    )

  private fun save() {
    if (!secrets.available) {
      _storeWarning.value = "Secure storage is unavailable. Pairings won't survive a restart."
      return
    }
    secrets.put(PEERS, Base64.encode(PeerFile(_peers.value, invites).toCbor()))
    if (_peers.value.isNotEmpty() && _storeWarning.value == "Pairings couldn't be read. Pair again.") {
      _storeWarning.value = null
    }
  }

  private fun loadFolderOwners(peers: List<PeerRecord>): MutableMap<String, String> {
    val loaded =
      if (!secrets.available) mutableMapOf()
      else {
        val raw = secrets.get(FOLDER_OWNERS)
        if (raw == null) mutableMapOf()
        else runCatching { Base64.decode(raw).fromCbor<Map<String, String>>().toMutableMap() }.getOrElse { mutableMapOf() }
      }
    var changed = false
    for (peer in peers) {
      if (peer.kind != PeerKind.Dashcam) continue
      val folder = peer.folderName?.takeIf { it.isNotBlank() } ?: continue
      val safeFolder = LibraryNames.safe(folder)
      val exists = loaded.keys.any { LibraryNames.safe(it).equals(safeFolder, ignoreCase = true) }
      if (!exists) {
        loaded[folder] = peer.id
        changed = true
      }
    }
    if (changed && secrets.available) {
      secrets.put(FOLDER_OWNERS, Base64.encode(loaded.toMap().toCbor()))
    }
    return loaded
  }

  private fun saveFolderOwners() {
    if (!secrets.available) return
    secrets.put(FOLDER_OWNERS, Base64.encode(folderOwners.toMap().toCbor()))
  }

  private companion object {
    const val PEERS = "link-peers"
    const val PEERS_BACKUP = "link-peers-corrupt-backup"
    const val ADV_KEY = "link-adv-key"
    const val ACTIVE_DASHCAM = "link-active-dashcam"
    const val FOLDER_OWNERS = "link-folder-owners"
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
