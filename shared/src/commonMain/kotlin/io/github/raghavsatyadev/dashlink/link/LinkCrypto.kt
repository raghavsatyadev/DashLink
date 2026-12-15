package io.github.raghavsatyadev.dashlink.link

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.CryptographySystem
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.io.encoding.Base64

/**
 * The small set of primitives the DashLink link layer is built on: SHA-256, HMAC-SHA256, HKDF,
 * AES-256-GCM, P-256 ECDH and P-256 ECDSA (raw 64-byte signatures). Everything is blocking: callers
 * run on a background dispatcher.
 */
object LinkCrypto {
  const val HASH_LEN = 32
  const val KEY_LEN = 32
  const val IV_LEN = 12
  const val TAG_LEN = 16
  const val EC_PUB_LEN = 65
  const val SIG_LEN = 64

  private val provider = CryptographyProvider.Default
  private val hasher by lazy { provider.get(SHA256).hasher() }
  private val hmacKeys by lazy { provider.get(HMAC).keyDecoder(SHA256) }
  private val gcmKeys by lazy { provider.get(AES.GCM).keyDecoder() }
  private val ecdh by lazy { provider.get(ECDH) }
  private val ecdsa by lazy { provider.get(ECDSA) }
  private val hkdf by lazy { provider.get(HKDF) }

  fun random(size: Int): ByteArray = CryptographySystem.getDefaultRandom().nextBytes(size)

  fun sha256(vararg parts: ByteArray): ByteArray = hasher.hashBlocking(concat(*parts))

  fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray =
    hmacKeys
      .decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, key)
      .signatureGenerator()
      .generateSignatureBlocking(concat(*parts))

  fun hkdf(ikm: ByteArray, salt: ByteArray?, info: ByteArray?, size: Int = KEY_LEN): ByteArray =
    hkdf.secretDerivation(SHA256, size.bytes, salt, info).deriveSecretToByteArrayBlocking(ikm)

  /** AES-256-GCM with a fresh random 12-byte IV; returns `iv || ciphertext || tag`. */
  fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray?): ByteArray =
    gcmKeys.decodeFromByteArrayBlocking(AES.Key.Format.RAW, key).cipher().encryptBlocking(plain, aad)

  /** Opens [seal] output; null when the tag, key or AAD does not match. */
  fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray?): ByteArray? =
    if (sealed.size < IV_LEN + TAG_LEN) null
    else
      runCatching {
          gcmKeys
            .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
            .cipher()
            .decryptBlocking(sealed, aad)
        }
        .getOrNull()

  /** GCM with an explicit nonce; only for Noise handshake CipherState, whose nonce is a counter. */
  @OptIn(DelicateCryptographyApi::class)
  fun sealWithIv(key: ByteArray, iv: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray =
    gcmKeys
      .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
      .cipher()
      .encryptWithIvBlocking(iv, plain, aad)

  @OptIn(DelicateCryptographyApi::class)
  fun openWithIv(key: ByteArray, iv: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray? =
    runCatching {
        gcmKeys
          .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
          .cipher()
          .decryptWithIvBlocking(iv, sealed, aad)
      }
      .getOrNull()

  fun newDhKey(): DhKeyPair {
    val pair = ecdh.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
    return DhKeyPair(
      pair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW),
      pair.privateKey.encodeToByteArrayBlocking(EC.PrivateKey.Format.DER),
    )
  }

  fun newSigKey(): SigKeyPair {
    val pair = ecdsa.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
    return SigKeyPair(
      pair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW),
      pair.privateKey.encodeToByteArrayBlocking(EC.PrivateKey.Format.DER),
    )
  }

  /** P-256 ECDH; the 32-byte x coordinate. Throws [LinkException] on an invalid peer point. */
  fun dh(own: DhKeyPair, peerPublic: ByteArray): ByteArray {
    val peer =
      runCatching {
          ecdh.publicKeyDecoder(EC.Curve.P256).decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW, peerPublic)
        }
        .getOrElse { throw LinkException("Bad peer key") }
    return own.privateKey.sharedSecretGenerator().generateSharedSecretToByteArrayBlocking(peer)
  }

  fun sign(key: SigKeyPair, data: ByteArray): ByteArray =
    key.privateKey
      .signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW)
      .generateSignatureBlocking(data)

  fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
    signature.size == SIG_LEN &&
      runCatching {
          ecdsa
            .publicKeyDecoder(EC.Curve.P256)
            .decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW, publicKey)
            .signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW)
            .tryVerifySignatureBlocking(data, signature)
        }
        .getOrDefault(false)

  /** Compares in time that depends only on the lengths, never on where the first difference is. */
  fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
    var diff = a.size xor b.size
    val n = minOf(a.size, b.size)
    for (i in 0 until n) diff = diff or (a[i].toInt() xor b[i].toInt())
    return diff == 0
  }

  internal fun decodeDhPrivate(der: ByteArray): ECDH.PrivateKey =
    ecdh.privateKeyDecoder(EC.Curve.P256).decodeFromByteArrayBlocking(EC.PrivateKey.Format.DER, der)

  internal fun decodeSigPrivate(der: ByteArray): ECDSA.PrivateKey =
    ecdsa.privateKeyDecoder(EC.Curve.P256).decodeFromByteArrayBlocking(EC.PrivateKey.Format.DER, der)
}

/** A P-256 ECDH key pair: raw 65-byte public point and DER private key. */
class DhKeyPair(val publicKey: ByteArray, val privateDer: ByteArray) {
  internal val privateKey: ECDH.PrivateKey by lazy { LinkCrypto.decodeDhPrivate(privateDer) }
}

/** A P-256 ECDSA key pair: raw 65-byte public point and DER private key. */
class SigKeyPair(val publicKey: ByteArray, val privateDer: ByteArray) {
  internal val privateKey: ECDSA.PrivateKey by lazy { LinkCrypto.decodeSigPrivate(privateDer) }
}

/** Any authentication, framing or replay failure on the link. Messages never carry secrets. */
class LinkException(message: String) : Exception(message)

fun concat(vararg parts: ByteArray): ByteArray {
  val out = ByteArray(parts.sumOf { it.size })
  var at = 0
  for (p in parts) {
    p.copyInto(out, at)
    at += p.size
  }
  return out
}

fun Long.toBytesBE(): ByteArray = ByteArray(8) { i -> (this ushr (56 - 8 * i)).toByte() }

fun ByteArray.readLongBE(at: Int = 0): Long {
  var v = 0L
  for (i in 0 until 8) v = (v shl 8) or (this[at + i].toLong() and 0xFF)
  return v
}

fun Int.toBytesBE(): ByteArray = ByteArray(4) { i -> (this ushr (24 - 8 * i)).toByte() }

fun ByteArray.readIntBE(at: Int = 0): Int {
  var v = 0
  for (i in 0 until 4) v = (v shl 8) or (this[at + i].toInt() and 0xFF)
  return v
}

private val b64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

fun ByteArray.toB64Url(): String = b64Url.encode(this)

fun String.fromB64Url(): ByteArray =
  Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(this)

fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
