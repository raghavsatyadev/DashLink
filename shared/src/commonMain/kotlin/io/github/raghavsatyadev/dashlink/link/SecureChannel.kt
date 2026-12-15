package io.github.raghavsatyadev.dashlink.link

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * An authenticated, encrypted, ordered message pipe between two paired devices. Implementations
 * carry [FrameCipher] frames over a WebSocket or BLE GATT; the payload is CBOR.
 */
interface SecureChannel {
  /** Which transport carries this channel, for status UI. */
  val transport: LinkTransport

  /** The remote device id (hex) as authenticated by the handshake. */
  val peerId: String

  suspend fun send(message: ByteArray)

  /** Next decrypted message; throws [LinkException] on tamper/replay and when the channel closes. */
  suspend fun receive(): ByteArray

  suspend fun close()
}

enum class LinkTransport {
  Lan,
  Ble,
  Hotspot,
}

/**
 * Seals and opens transport frames.
 *
 * Wire frame: `epoch(4) || counter(8) || iv(12) || ciphertext || tag(16)`. The AAD binds magic,
 * direction, epoch and counter, so a frame can't be replayed, reordered, reflected or moved across
 * epochs. The counter is per direction, 64-bit, never reset, and the receiver accepts only a
 * strictly larger value than the last good one. Each direction re-keys (HKDF ratchet, old key
 * dropped) after [REKEY_FRAMES] frames or [REKEY_MS]; the epoch field tells the receiver to step.
 */
class FrameCipher(
  result: HandshakeResult,
  private val clock: () -> Long,
  private val rekeyFrames: Long = REKEY_FRAMES,
  private val rekeyMs: Long = REKEY_MS,
) {
  private val sendDir: Byte = if (result.initiator) DIR_I2R else DIR_R2I
  private val recvDir: Byte = if (result.initiator) DIR_R2I else DIR_I2R
  private val sendLock = Mutex()
  private val recvLock = Mutex()

  private var sendKey = result.sendKey
  private var sendEpoch = 0
  private var sendCounter = 0L
  private var sendInEpoch = 0L
  private var sendEpochStart = clock()

  private var recvKey = result.receiveKey
  private var recvEpoch = 0
  private var lastRecvCounter = -1L

  suspend fun seal(plain: ByteArray): ByteArray =
    sendLock.withLock {
      if (sendInEpoch >= rekeyFrames || clock() - sendEpochStart >= rekeyMs) {
        sendKey = ratchet(sendKey, sendEpoch + 1)
        sendEpoch++
        sendInEpoch = 0
        sendEpochStart = clock()
      }
      val counter = sendCounter++
      sendInEpoch++
      val header = sendEpoch.toBytesBE() + counter.toBytesBE()
      header + LinkCrypto.seal(sendKey, plain, aad(sendDir, header))
    }

  suspend fun open(frame: ByteArray): ByteArray =
    recvLock.withLock {
      if (frame.size < HEADER_LEN + LinkCrypto.IV_LEN + LinkCrypto.TAG_LEN) throw LinkException("Short frame")
      val epoch = frame.readIntBE(0)
      val counter = frame.readLongBE(4)
      if (counter <= lastRecvCounter) throw LinkException("Replayed or reordered frame")
      val key =
        when (epoch) {
          recvEpoch -> recvKey
          recvEpoch + 1 -> ratchet(recvKey, epoch)
          else -> throw LinkException("Bad epoch")
        }
      val header = frame.copyOfRange(0, HEADER_LEN)
      val plain =
        LinkCrypto.open(key, frame.copyOfRange(HEADER_LEN, frame.size), aad(recvDir, header))
          ?: throw LinkException("Frame authentication failed")
      // Only a frame that authenticated may move state forward.
      if (epoch != recvEpoch) {
        recvKey = key
        recvEpoch = epoch
      }
      lastRecvCounter = counter
      plain
    }

  private fun aad(dir: Byte, header: ByteArray) = MAGIC + byteArrayOf(dir) + header

  private fun ratchet(key: ByteArray, epoch: Int): ByteArray =
    LinkCrypto.hkdf(key, salt = null, info = "dashlink-rekey-v1".encodeToByteArray() + epoch.toBytesBE())

  companion object {
    const val REKEY_FRAMES = 1L shl 20
    const val REKEY_MS = 60L * 60 * 1000
    private const val HEADER_LEN = 12
    private const val DIR_I2R: Byte = 0x49
    private const val DIR_R2I: Byte = 0x52
    private val MAGIC = "DLF1".encodeToByteArray()
  }
}
