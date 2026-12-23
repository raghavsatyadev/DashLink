package io.github.raghavsatyadev.dashlink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import io.github.raghavsatyadev.dashlink.link.LinkException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Hosts the DashLink GATT service and turns the one connected central into a [BlePipe]. A second
 * central is refused while one is active.
 */
@SuppressLint("MissingPermission")
class GattPipeServer(
  context: Context,
  private val scope: CoroutineScope,
  private val onPipe: suspend (BlePipe) -> Unit,
) {
  private val app = context.applicationContext
  private val manager = app.getSystemService(BluetoothManager::class.java)
  private var server: BluetoothGattServer? = null
  private var current: ServerPipe? = null
  private lateinit var hsChar: BluetoothGattCharacteristic
  private lateinit var txChar: BluetoothGattCharacteristic

  fun start(): Boolean {
    if (server != null) return true
    if (!BlePermissions.granted(app)) return false
    val srv = manager?.openGattServer(app, callback) ?: return false
    val service = BluetoothGattService(BleUuids.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
    hsChar = notifyWrite(BleUuids.HS)
    txChar = notifyWrite(BleUuids.TX, write = false)
    service.addCharacteristic(hsChar)
    service.addCharacteristic(txChar)
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        BleUuids.RX,
        BluetoothGattCharacteristic.PROPERTY_WRITE,
        BluetoothGattCharacteristic.PERMISSION_WRITE,
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(BleUuids.VER, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ)
    )
    srv.addService(service)
    server = srv
    return true
  }

  fun stop() {
    val active = current
    current = null
    active?.let {
      runCatching { it.inbox.close() }
      runCatching { server?.cancelConnection(it.device) }
    }
    runCatching { server?.close() }
    server = null
  }

  private fun notifyWrite(uuid: java.util.UUID, write: Boolean = true): BluetoothGattCharacteristic {
    val props = BluetoothGattCharacteristic.PROPERTY_NOTIFY or (if (write) BluetoothGattCharacteristic.PROPERTY_WRITE else 0)
    val perms = if (write) BluetoothGattCharacteristic.PERMISSION_WRITE else 0
    return BluetoothGattCharacteristic(uuid, props, perms).apply {
      addDescriptor(
        BluetoothGattDescriptor(BleUuids.CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE)
      )
    }
  }

  private val callback =
    object : BluetoothGattServerCallback() {
      override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
        if (newState == BluetoothProfile.STATE_CONNECTED) {
          if (current != null) {
            server?.cancelConnection(device)
            return
          }
          current = ServerPipe(device)
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED && current?.device == device) {
          current?.inbox?.close()
          current = null
        }
      }

      override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
        if (current?.device == device) current?.mtu = mtu
      }

      override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, ch: BluetoothGattCharacteristic) {
        val value = BleUuids.VERSION.encodeToByteArray()
        val ok = ch.uuid == BleUuids.VER && offset <= value.size
        server?.sendResponse(
          device,
          requestId,
          if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
          offset,
          if (ok) value.copyOfRange(offset, value.size) else null,
        )
      }

      override fun onCharacteristicWriteRequest(
        device: BluetoothDevice,
        requestId: Int,
        ch: BluetoothGattCharacteristic,
        preparedWrite: Boolean,
        responseNeeded: Boolean,
        offset: Int,
        value: ByteArray?,
      ) {
        val pipe = current?.takeIf { it.device == device }
        val kind =
          when (ch.uuid) {
            BleUuids.HS -> BleKind.Handshake
            BleUuids.RX -> BleKind.Data
            else -> null
          }
        val ok = pipe != null && kind != null && value != null && !preparedWrite
        if (ok) pipe!!.inbox.offer(kind!!, value!!)
        if (responseNeeded) {
          server?.sendResponse(device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null)
        }
      }

      override fun onDescriptorWriteRequest(
        device: BluetoothDevice,
        requestId: Int,
        descriptor: BluetoothGattDescriptor,
        preparedWrite: Boolean,
        responseNeeded: Boolean,
        offset: Int,
        value: ByteArray?,
      ) {
        if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        // Hand the pipe out only once the central subscribed to both HS and TX, so nothing we
        // notify is lost before it listens.
        val pipe = current?.takeIf { it.device == device } ?: return
        if (descriptor.uuid == BleUuids.CCCD && value?.firstOrNull() == 1.toByte()) {
          pipe.subscribed.add(descriptor.characteristic.uuid)
          if (pipe.subscribed.size == 2 && !pipe.announced) {
            pipe.announced = true
            scope.launch { runCatching { onPipe(pipe) } }
          }
        }
      }

      override fun onNotificationSent(device: BluetoothDevice, status: Int) {
        current?.takeIf { it.device == device }?.sent?.trySend(status)
      }
    }

  private inner class ServerPipe(val device: BluetoothDevice) : BlePipe {
    override val peerAddress: String = device.address
    val inbox = PipeInbox()
    val sent = Channel<Int>(Channel.CONFLATED)
    var mtu = 23
    val subscribed = HashSet<java.util.UUID>()
    var announced = false
    private val lock = Mutex()

    override suspend fun send(kind: BleKind, message: ByteArray) =
      lock.withLock {
        val ch = if (kind == BleKind.Handshake) hsChar else txChar
        for (packet in Packetizer.split(message, mtu)) {
          val srv = server ?: throw LinkException("BLE stopped")
          val queued =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              srv.notifyCharacteristicChanged(device, ch, false, packet) == BluetoothStatusCodes.SUCCESS
            } else {
              @Suppress("DEPRECATION")
              ch.value = packet
              @Suppress("DEPRECATION")
              srv.notifyCharacteristicChanged(device, ch, false)
            }
          if (!queued) throw LinkException("BLE notify failed")
          if (withTimeout(STEP_MS) { sent.receive() } != BluetoothGatt.GATT_SUCCESS) throw LinkException("BLE notify failed")
        }
      }

    override suspend fun receive() = inbox.receive()

    override suspend fun close() {
      inbox.close()
      server?.cancelConnection(device)
    }
  }
}

/** Connects to a peer's DashLink GATT service as a central and returns the [BlePipe]. */
@SuppressLint("MissingPermission")
object GattPipeClient {
  suspend fun connect(context: Context, device: BluetoothDevice): BlePipe {
    val pipe = ClientPipe(device)
    val gatt =
      device.connectGatt(context.applicationContext, false, pipe.callback, BluetoothDevice.TRANSPORT_LE)
        ?: throw LinkException("BLE connect failed")
    pipe.gatt = gatt
    try {
      withTimeout(CONNECT_MS) { pipe.ready.await() }
      return pipe
    } catch (t: Throwable) {
      runCatching { gatt.close() }
      throw if (t is LinkException) t else LinkException("BLE connect failed")
    }
  }

  private class ClientPipe(device: BluetoothDevice) : BlePipe {
    override val peerAddress: String = device.address
    lateinit var gatt: BluetoothGatt
    val ready = CompletableDeferred<Unit>()
    val inbox = PipeInbox()
    private val step = Channel<Int>(Channel.CONFLATED)
    private val lock = Mutex()
    private var mtu = 23
    private var hs: BluetoothGattCharacteristic? = null
    private var rx: BluetoothGattCharacteristic? = null
    private val pendingCccd = ArrayDeque<BluetoothGattDescriptor>()

    val callback =
      object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
          if (newState == BluetoothProfile.STATE_CONNECTED) {
            g.requestMtu(DESIRED_MTU)
          } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            ready.completeExceptionally(LinkException("BLE disconnected"))
            inbox.close()
            runCatching { g.close() }
          }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
          if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
          g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
          val svc = g.getService(BleUuids.SERVICE) ?: return fail("No DashLink service")
          hs = svc.getCharacteristic(BleUuids.HS)
          rx = svc.getCharacteristic(BleUuids.RX)
          val tx = svc.getCharacteristic(BleUuids.TX)
          if (hs == null || rx == null || tx == null) return fail("Incomplete DashLink service")
          for (c in listOf(hs!!, tx)) {
            g.setCharacteristicNotification(c, true)
            c.getDescriptor(BleUuids.CCCD)?.let { pendingCccd.addLast(it) }
          }
          writeNextCccd(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
          writeNextCccd(g)
        }

        @Deprecated("Pre-33 callback")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
          @Suppress("DEPRECATION")
          onPacket(c, c.value ?: return)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
          onPacket(c, value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
          step.trySend(status)
        }
      }

    private fun onPacket(c: BluetoothGattCharacteristic, value: ByteArray) {
      when (c.uuid) {
        BleUuids.HS -> inbox.offer(BleKind.Handshake, value)
        BleUuids.TX -> inbox.offer(BleKind.Data, value)
      }
    }

    private fun writeNextCccd(g: BluetoothGatt) {
      val d = pendingCccd.removeFirstOrNull() ?: return run { ready.complete(Unit) }
      val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        g.writeDescriptor(d, on)
      } else {
        @Suppress("DEPRECATION")
        d.value = on
        @Suppress("DEPRECATION")
        g.writeDescriptor(d)
      }
    }

    private fun fail(why: String) {
      ready.completeExceptionally(LinkException(why))
    }

    override suspend fun send(kind: BleKind, message: ByteArray) =
      lock.withLock {
        val c = (if (kind == BleKind.Handshake) hs else rx) ?: throw LinkException("BLE not ready")
        for (packet in Packetizer.split(message, mtu)) {
          val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
          val queued =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              gatt.writeCharacteristic(c, packet, type) == BluetoothStatusCodes.SUCCESS
            } else {
              @Suppress("DEPRECATION")
              c.value = packet
              c.writeType = type
              @Suppress("DEPRECATION")
              gatt.writeCharacteristic(c)
            }
          if (!queued) throw LinkException("BLE write failed")
          if (withTimeout(STEP_MS) { step.receive() } != BluetoothGatt.GATT_SUCCESS) throw LinkException("BLE write failed")
        }
      }

    override suspend fun receive() = inbox.receive()

    override suspend fun close() {
      inbox.close()
      runCatching { gatt.disconnect() }
      runCatching { gatt.close() }
    }
  }

  private const val DESIRED_MTU = 247
  private const val CONNECT_MS = 10_000L
}

private const val STEP_MS = 5_000L
