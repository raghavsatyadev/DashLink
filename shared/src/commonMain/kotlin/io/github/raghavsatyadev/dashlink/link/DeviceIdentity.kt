package io.github.raghavsatyadev.dashlink.link

import io.github.raghavsatyadev.appkit.crypto.SecretStore
import kotlin.io.encoding.Base64
import kotlin.jvm.Synchronized

/**
 * This device's long-term identity: `idDh` (P-256 ECDH, the Noise static key) and `idSig` (P-256
 * ECDSA, signs ADMIN commands). [deviceId] = SHA-256(idSig.pub || idDh.pub)[:16].
 */
class DeviceIdentity(val dh: DhKeyPair, val sig: SigKeyPair) {
  val deviceId: ByteArray = deviceIdOf(sig.publicKey, dh.publicKey)
  val deviceIdHex: String = deviceId.toHex()

  companion object {
    const val ID_LEN = 16

    fun deviceIdOf(sigPub: ByteArray, dhPub: ByteArray): ByteArray =
      LinkCrypto.sha256(sigPub, dhPub).copyOf(ID_LEN)

    fun generate(): DeviceIdentity = DeviceIdentity(LinkCrypto.newDhKey(), LinkCrypto.newSigKey())
  }
}

/**
 * Loads or creates the [DeviceIdentity] in a [SecretStore] (Android Keystore-wrapped on Android,
 * DPAPI/Keychain on Desktop). Nothing here touches Room or prefs.
 */
class IdentityStore(private val secrets: SecretStore) {
  private var cached: DeviceIdentity? = null

  @Synchronized
  fun loadOrCreate(): DeviceIdentity {
    cached?.let {
      return it
    }
    val loaded = load()
    if (loaded != null) {
      cached = loaded
      return loaded
    }
    val fresh = DeviceIdentity.generate()
    save(fresh)
    cached = fresh
    return fresh
  }

  private fun load(): DeviceIdentity? =
    runCatching {
        val dhPub = read(DH_PUB) ?: return null
        val dhPriv = read(DH_PRIV) ?: return null
        val sigPub = read(SIG_PUB) ?: return null
        val sigPriv = read(SIG_PRIV) ?: return null
        DeviceIdentity(DhKeyPair(dhPub, dhPriv), SigKeyPair(sigPub, sigPriv))
      }
      .getOrNull()

  private fun save(id: DeviceIdentity) {
    secrets.put(DH_PUB, Base64.encode(id.dh.publicKey))
    secrets.put(DH_PRIV, Base64.encode(id.dh.privateDer))
    secrets.put(SIG_PUB, Base64.encode(id.sig.publicKey))
    secrets.put(SIG_PRIV, Base64.encode(id.sig.privateDer))
  }

  private fun read(name: String): ByteArray? = secrets.get(name)?.let { Base64.decode(it.trim()) }

  /** Forget this identity (factory reset). A new one is made on next use. */
  @Synchronized
  fun wipe() {
    listOf(DH_PUB, DH_PRIV, SIG_PUB, SIG_PRIV).forEach(secrets::remove)
    cached = null
  }

  private companion object {
    const val DH_PUB = "link-id-dh-pub"
    const val DH_PRIV = "link-id-dh-priv"
    const val SIG_PUB = "link-id-sig-pub"
    const val SIG_PRIV = "link-id-sig-priv"
  }
}
