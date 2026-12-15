package io.github.raghavsatyadev.dashlink.link

/**
 * Noise handshakes over P-256 / AES-256-GCM / SHA-256 (DH output is the 32-byte x coordinate).
 *
 * **Roles.** In KX the initiator's static key is the one known in advance. For pairing, the QR shows
 * the *Client's* `idDh`/`idSig`, so the **Client is the KXpsk2 initiator** even though the Dashcam
 * opens the TCP connection: the Client's listener sends msg1 `-> e` first, the Dashcam answers `<-
 * e, ee, se, s, es, psk`. For enrollment invites the roles flip (the invite carries the Dashcam's
 * keys, the Dashcam is the initiator). For reconnects the Client is the **KK** initiator.
 */
enum class NoisePattern(
  val protocolName: String,
  val psk: Boolean,
  val preInitiatorS: Boolean,
  val preResponderS: Boolean,
  val messages: List<List<Token>>,
) {
  KXpsk2(
    "Noise_KXpsk2_P256_AESGCM_SHA256",
    psk = true,
    preInitiatorS = true,
    preResponderS = false,
    messages =
      listOf(listOf(Token.E), listOf(Token.E, Token.EE, Token.SE, Token.S, Token.ES, Token.PSK)),
  ),
  KK(
    "Noise_KK_P256_AESGCM_SHA256",
    psk = false,
    preInitiatorS = true,
    preResponderS = true,
    messages = listOf(listOf(Token.E, Token.ES, Token.SS), listOf(Token.E, Token.EE, Token.SE)),
  );

  enum class Token {
    E,
    S,
    EE,
    ES,
    SE,
    SS,
    PSK,
  }
}

/** Keys and transcript hash produced by a finished handshake. */
class HandshakeResult(
  val sendKey: ByteArray,
  val receiveKey: ByteArray,
  /** Final handshake hash `h`; both sides hold the same value. Basis of the spoken SAS. */
  val handshakeHash: ByteArray,
  /** Secret for deriving per-file DL1 keys; equal on both sides, independent of the frame keys. */
  val exporterSecret: ByteArray,
  val remoteStatic: ByteArray,
  val initiator: Boolean,
) {
  /** 6-digit short authentication string, e.g. "482 913". */
  val sas: String
    get() = sasOf(handshakeHash)

  companion object {
    fun sasOf(h: ByteArray): String {
      val n = (LinkCrypto.sha256("dashlink-sas-v1".encodeToByteArray(), h).readIntBE() and 0x7FFFFFFF) % 1_000_000
      val digits = n.toString().padStart(6, '0')
      return digits.substring(0, 3) + " " + digits.substring(3)
    }
  }
}

/**
 * One handshake, either side. [rs] is the peer's static key when it is known in advance (the
 * pre-message); for KXpsk2's responder-static it is learnt from msg2.
 */
class NoiseHandshake(
  private val pattern: NoisePattern,
  val initiator: Boolean,
  private val s: DhKeyPair,
  rs: ByteArray?,
  private val psk: ByteArray?,
  prologue: ByteArray,
) {
  private val state = SymmetricState(pattern.protocolName)
  private var e: DhKeyPair? = null
  private var re: ByteArray? = null
  var remoteStatic: ByteArray? = rs
    private set

  private var step = 0

  init {
    require(!pattern.psk || psk?.size == LinkCrypto.KEY_LEN) { "psk must be 32 bytes" }
    state.mixHash(prologue)
    if (pattern.preInitiatorS) state.mixHash(if (initiator) s.publicKey else requireRs())
    if (pattern.preResponderS) state.mixHash(if (initiator) requireRs() else s.publicKey)
  }

  val isComplete: Boolean
    get() = step == pattern.messages.size

  private val myTurn: Boolean
    get() = (step % 2 == 0) == initiator

  fun writeMessage(payload: ByteArray = ByteArray(0)): ByteArray {
    if (isComplete || !myTurn) throw LinkException("Out of turn")
    val out = ArrayList<ByteArray>()
    for (token in pattern.messages[step]) {
      when (token) {
        NoisePattern.Token.E -> {
          val eph = LinkCrypto.newDhKey().also { e = it }
          out += eph.publicKey
          state.mixHash(eph.publicKey)
          if (pattern.psk) state.mixKey(eph.publicKey)
        }
        NoisePattern.Token.S -> out += state.encryptAndHash(s.publicKey)
        NoisePattern.Token.PSK -> state.mixKeyAndHash(psk!!)
        else -> state.mixKey(dhFor(token))
      }
    }
    out += state.encryptAndHash(payload)
    step++
    return concat(*out.toTypedArray())
  }

  fun readMessage(message: ByteArray): ByteArray {
    if (isComplete || myTurn) throw LinkException("Out of turn")
    var at = 0
    fun take(n: Int): ByteArray {
      if (at + n > message.size) throw LinkException("Short handshake message")
      return message.copyOfRange(at, at + n).also { at += n }
    }
    for (token in pattern.messages[step]) {
      when (token) {
        NoisePattern.Token.E -> {
          val peerE = take(LinkCrypto.EC_PUB_LEN).also { re = it }
          state.mixHash(peerE)
          if (pattern.psk) state.mixKey(peerE)
        }
        NoisePattern.Token.S -> {
          val len = LinkCrypto.EC_PUB_LEN + if (state.hasKey) LinkCrypto.TAG_LEN else 0
          remoteStatic = state.decryptAndHash(take(len))
        }
        NoisePattern.Token.PSK -> state.mixKeyAndHash(psk!!)
        else -> state.mixKey(dhFor(token))
      }
    }
    val payload = state.decryptAndHash(message.copyOfRange(at, message.size))
    step++
    return payload
  }

  fun result(): HandshakeResult {
    if (!isComplete) throw LinkException("Handshake not finished")
    val (k1, k2) = state.split()
    return HandshakeResult(
      sendKey = if (initiator) k1 else k2,
      receiveKey = if (initiator) k2 else k1,
      handshakeHash = state.h.copyOf(),
      exporterSecret = LinkCrypto.hkdf(state.ck, salt = null, info = "dashlink-exporter-v1".encodeToByteArray()),
      remoteStatic = requireRs(),
      initiator = initiator,
    )
  }

  private fun dhFor(token: NoisePattern.Token): ByteArray =
    when (token) {
      NoisePattern.Token.EE -> LinkCrypto.dh(requireE(), requireRe())
      NoisePattern.Token.ES ->
        if (initiator) LinkCrypto.dh(requireE(), requireRs()) else LinkCrypto.dh(s, requireRe())
      NoisePattern.Token.SE ->
        if (initiator) LinkCrypto.dh(s, requireRe()) else LinkCrypto.dh(requireE(), requireRs())
      NoisePattern.Token.SS -> LinkCrypto.dh(s, requireRs())
      else -> error("not a DH token")
    }

  private fun requireE() = e ?: throw LinkException("No ephemeral")

  private fun requireRe() = re ?: throw LinkException("No remote ephemeral")

  private fun requireRs() = remoteStatic ?: throw LinkException("No remote static")
}

/** Noise SymmetricState + CipherState (nonce = 4 zero bytes || 64-bit big-endian counter). */
internal class SymmetricState(protocolName: String) {
  var h: ByteArray
  var ck: ByteArray
  private var k: ByteArray? = null
  private var n = 0L

  init {
    val name = protocolName.encodeToByteArray()
    h = if (name.size <= LinkCrypto.HASH_LEN) name.copyOf(LinkCrypto.HASH_LEN) else LinkCrypto.sha256(name)
    ck = h.copyOf()
  }

  val hasKey: Boolean
    get() = k != null

  fun mixHash(data: ByteArray) {
    h = LinkCrypto.sha256(h, data)
  }

  fun mixKey(ikm: ByteArray) {
    val out = noiseHkdf(ck, ikm, 2)
    ck = out[0]
    k = out[1]
    n = 0
  }

  fun mixKeyAndHash(ikm: ByteArray) {
    val out = noiseHkdf(ck, ikm, 3)
    ck = out[0]
    mixHash(out[1])
    k = out[2]
    n = 0
  }

  fun encryptAndHash(plain: ByteArray): ByteArray {
    val key = k
    val out = if (key == null) plain else LinkCrypto.sealWithIv(key, nonce(n++), plain, h)
    mixHash(out)
    return out
  }

  fun decryptAndHash(data: ByteArray): ByteArray {
    val key = k
    val out =
      if (key == null) data
      else LinkCrypto.openWithIv(key, nonce(n++), data, h) ?: throw LinkException("Handshake authentication failed")
    mixHash(data)
    return out
  }

  fun split(): Pair<ByteArray, ByteArray> {
    val out = noiseHkdf(ck, ByteArray(0), 2)
    return out[0] to out[1]
  }

  private fun nonce(counter: Long): ByteArray = ByteArray(4) + counter.toBytesBE()

  private fun noiseHkdf(chainingKey: ByteArray, ikm: ByteArray, outputs: Int): List<ByteArray> {
    val temp = LinkCrypto.hmac(chainingKey, ikm)
    val result = ArrayList<ByteArray>(outputs)
    var prev = ByteArray(0)
    for (i in 1..outputs) {
      prev = LinkCrypto.hmac(temp, prev, byteArrayOf(i.toByte()))
      result += prev
    }
    return result
  }
}
