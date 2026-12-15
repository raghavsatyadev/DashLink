package io.github.raghavsatyadev.dashlink.ble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import io.github.raghavsatyadev.dashlink.link.FrameCipher
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.link.LinkTransport
import io.github.raghavsatyadev.dashlink.link.SecureChannel
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.channels.Channel

/**
 * GATT layout of the DashLink service. A GATT client writes [HS] (handshake) and [RX] (frames);
 * the GATT server answers by notifying [HS] and [TX]; [VER] reads the protocol version. Which phone
 * is the GATT server is a transport detail: normally the Dashcam, reversed when the Dashcam can't
 * advertise (see [BleRoles]).
 */
object BleUuids {
  val SERVICE: UUID = UUID.fromString("6d2c0001-5a1e-4f5b-9d8a-64617368a11c")
  val HS: UUID = UUID.fromString("6d2c0002-5a1e-4f5b-9d8a-64617368a11c")
  val RX: UUID = UUID.fromString("6d2c0003-5a1e-4f5b-9d8a-64617368a11c")
  val TX: UUID = UUID.fromString("6d2c0004-5a1e-4f5b-9d8a-64617368a11c")
  val VER: UUID = UUID.fromString("6d2c0005-5a1e-4f5b-9d8a-64617368a11c")
  val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
  val SERVICE_PARCEL = ParcelUuid(SERVICE)
  const val VERSION = "DL1/1"

  /** Advertised service data: role byte + 8-byte rotating [io.github.raghavsatyadev.dashlink.link.BeaconTag]. */
  const val ROLE_DASHCAM: Byte = 0x44 // 'D'
  const val ROLE_CLIENT: Byte = 0x43 // 'C'
}

enum class BleKind {
  Handshake,
  Data,
}

/** A reliable, message-oriented byte pipe over one GATT connection. */
interface BlePipe {
  val peerAddress: String

  suspend fun send(kind: BleKind, message: ByteArray)

  suspend fun receive(): Pair<BleKind, ByteArray>

  suspend fun close()
}

/**
 * Splits messages into ATT-sized packets: 1 header byte (bit0 = last packet) + payload, and joins
 * them again. Messages are capped at [MAX_MESSAGE] so a peer can't make us buffer without bound.
 */
class Packetizer {
  private val buf = ByteArrayOutputStream()

  /** The whole message once its last packet arrived, else null. */
  fun accept(packet: ByteArray): ByteArray? {
    if (packet.isEmpty()) return null
    buf.write(packet, 1, packet.size - 1)
    if (buf.size() > MAX_MESSAGE) {
      buf.reset()
      throw LinkException("BLE message too large")
    }
    if (packet[0].toInt() and 1 == 0) return null
    return buf.toByteArray().also { buf.reset() }
  }

  companion object {
    const val MAX_MESSAGE = 64 * 1024

    fun split(message: ByteArray, mtu: Int): List<ByteArray> {
      val room = (mtu - 3 - 1).coerceAtLeast(19)
      if (message.isEmpty()) return listOf(byteArrayOf(1))
      return (message.indices step room).map { at ->
        val end = minOf(message.size, at + room)
        byteArrayOf(if (end == message.size) 1 else 0) + message.copyOfRange(at, end)
      }
    }
  }
}

/** Raw packets from binder callbacks, joined into messages on the reading coroutine. */
internal class PipeInbox {
  private val raw = Channel<Pair<BleKind, ByteArray>>(Channel.UNLIMITED)
  private val hs = Packetizer()
  private val data = Packetizer()

  fun offer(kind: BleKind, packet: ByteArray) {
    raw.trySend(kind to packet)
  }

  suspend fun receive(): Pair<BleKind, ByteArray> {
    while (true) {
      val (kind, packet) = raw.receiveCatching().getOrNull() ?: throw LinkException("BLE link closed")
      val msg = (if (kind == BleKind.Handshake) hs else data).accept(packet) ?: continue
      return kind to msg
    }
  }

  fun close() {
    raw.close()
  }
}

/** [SecureChannel] over a [BlePipe]'s data messages. */
class GattSecureChannel(
  private val pipe: BlePipe,
  private val cipher: FrameCipher,
  override val peerId: String,
) : SecureChannel {
  override val transport = LinkTransport.Ble

  override suspend fun send(message: ByteArray) = pipe.send(BleKind.Data, cipher.seal(message))

  override suspend fun receive(): ByteArray {
    while (true) {
      val (kind, bytes) = pipe.receive()
      if (kind == BleKind.Data) return cipher.open(bytes)
    }
  }

  override suspend fun close() = pipe.close()
}

/** Runtime BLE permission check (API 31+ split permissions). */
object BlePermissions {
  fun granted(context: Context, advertise: Boolean = true): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
      return has(context, Manifest.permission.ACCESS_FINE_LOCATION)
    }
    return has(context, Manifest.permission.BLUETOOTH_CONNECT) &&
      has(context, Manifest.permission.BLUETOOTH_SCAN) &&
      (!advertise || has(context, Manifest.permission.BLUETOOTH_ADVERTISE))
  }

  fun needed(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE)
    } else {
      arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

  private fun has(context: Context, p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
}
