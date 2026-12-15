package io.github.raghavsatyadev.dashlink.link

/**
 * What a pairing / enrollment QR carries:
 * `dashlink://pair?v=1&cid=..&dh=..&sig=..&psk=..&exp=..&n=..&lan=host:port,host:port`.
 *
 * `cid` must equal SHA-256(sig||dh)[:16], so a QR can't mix one device's keys with another's id.
 * `psk` is a one-time 32-byte secret: whoever sees the QR can pair, so it lives for [TTL_MS] only
 * and is shown on screen, never sent over the network. `kind=enroll` invites carry the Dashcam's
 * keys instead of the Client's.
 */
class PairingInvite(
  val kind: Kind,
  val deviceId: String,
  val dhPub: ByteArray,
  val sigPub: ByteArray,
  val psk: ByteArray,
  val expiresAtMs: Long,
  val nonce: ByteArray,
  val lan: List<String>,
) {
  enum class Kind(val host: String) {
    /** Shown by a Client, scanned by a Dashcam (Client = KXpsk2 initiator). */
    Pair("pair"),
    /** Made by an ADMIN Client for a new Client (Dashcam = KXpsk2 initiator). */
    Enroll("enroll"),
  }

  fun toUri(): String = buildString {
    append(SCHEME).append(kind.host).append("?v=1")
    append("&cid=").append(deviceId)
    append("&dh=").append(dhPub.toB64Url())
    append("&sig=").append(sigPub.toB64Url())
    append("&psk=").append(psk.toB64Url())
    append("&exp=").append(expiresAtMs)
    append("&n=").append(nonce.toB64Url())
    if (lan.isNotEmpty()) append("&lan=").append(lan.joinToString(","))
  }

  /** Bound into the Noise prologue so the handshake commits to this exact invite. */
  fun prologue(): ByteArray =
    concat("dashlink-${kind.host}-v1".encodeToByteArray(), nonce, expiresAtMs.toBytesBE())

  companion object {
    const val SCHEME = "dashlink://"
    const val TTL_MS = 10 * 60 * 1000L
    private const val SKEW_MS = 60 * 1000L

    fun create(kind: Kind, identity: DeviceIdentity, lan: List<String>, nowMs: Long): PairingInvite =
      PairingInvite(
        kind,
        identity.deviceIdHex,
        identity.dh.publicKey,
        identity.sig.publicKey,
        LinkCrypto.random(32),
        nowMs + TTL_MS,
        LinkCrypto.random(16),
        lan,
      )

    /** Parses and validates a scanned URI; throws [LinkException] when it is malformed or expired. */
    fun parse(uri: String, nowMs: Long): PairingInvite {
      if (!uri.startsWith(SCHEME)) throw LinkException("Not a DashLink code")
      val rest = uri.removePrefix(SCHEME)
      val host = rest.substringBefore('?')
      val kind = Kind.entries.firstOrNull { it.host == host } ?: throw LinkException("Unknown code type")
      val q =
        rest.substringAfter('?', "").split('&').filter { '=' in it }.associate {
          it.substringBefore('=') to it.substringAfter('=')
        }
      fun need(k: String) = q[k] ?: throw LinkException("Code is missing $k")
      fun bytes(k: String, size: Int) =
        runCatching { need(k).fromB64Url() }.getOrNull()?.takeIf { it.size == size }
          ?: throw LinkException("Code has a bad $k")
      if (q["v"] != "1") throw LinkException("Unsupported code version")
      val dh = bytes("dh", LinkCrypto.EC_PUB_LEN)
      val sig = bytes("sig", LinkCrypto.EC_PUB_LEN)
      val cid = need("cid").lowercase()
      if (!LinkCrypto.constantTimeEquals(cid.encodeToByteArray(), DeviceIdentity.deviceIdOf(sig, dh).toHex().encodeToByteArray())) {
        throw LinkException("Code id does not match its keys")
      }
      val exp = need("exp").toLongOrNull() ?: throw LinkException("Code has a bad exp")
      if (exp < nowMs) throw LinkException("Code expired")
      if (exp - nowMs > TTL_MS + SKEW_MS) throw LinkException("Code lifetime too long")
      val lan = q["lan"]?.split(',')?.map { it.trim() }?.filter { isHostPort(it) }.orEmpty()
      return PairingInvite(kind, cid, dh, sig, bytes("psk", 32), exp, bytes("n", 16), lan)
    }

    private fun isHostPort(s: String): Boolean {
      val port = s.substringAfterLast(':', "").toIntOrNull() ?: return false
      val host = s.substringBeforeLast(':')
      return port in 1..65535 && host.isNotEmpty() && host.all { it.isLetterOrDigit() || it in ".-:[]%" }
    }
  }
}

/** Non-secret mDNS TXT `id`: a short hash of the device id so a stranger can't link it to keys. */
object MdnsTag {
  fun of(deviceIdHex: String): String =
    LinkCrypto.sha256("dashlink-mdns-v1".encodeToByteArray(), deviceIdHex.encodeToByteArray()).copyOf(6).toHex()
}

/** Pairing messages exchanged inside the KXpsk2 payloads and the first channel frames. */
@kotlinx.serialization.Serializable
class PairHello(
  val name: String,
  val kind: PeerKind,
  @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
  @kotlinx.serialization.cbor.ByteString
  val sigPub: ByteArray,
  val lan: List<String> = emptyList(),
  @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
  @kotlinx.serialization.cbor.ByteString
  val advKey: ByteArray = ByteArray(0),
)

/** Sent by the Client after the user compares the SAS: true = codes match, store the peer. */
@kotlinx.serialization.Serializable class PairConfirm(val accepted: Boolean)
