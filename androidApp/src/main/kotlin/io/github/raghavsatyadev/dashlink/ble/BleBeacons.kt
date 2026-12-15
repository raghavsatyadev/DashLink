package io.github.raghavsatyadev.dashlink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import io.github.raghavsatyadev.dashlink.link.BeaconTag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

internal fun Context.bluetoothAdapter(): BluetoothAdapter? =
  getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }

/**
 * Connectable advertisement carrying only `role || BeaconTag` as service data: no device name, no
 * TX power, nothing stable. The tag rotates every [BeaconTag.WINDOW_S] seconds, so a passer-by
 * can't follow the car between windows; only holders of `advKey` can recognise it.
 */
@SuppressLint("MissingPermission")
class BleBeaconAdvertiser(
  context: Context,
  private val role: Byte,
  private val advKey: () -> ByteArray,
  private val mode: Int = AdvertiseSettings.ADVERTISE_MODE_BALANCED,
) {
  private val app = context.applicationContext

  /** False on phones whose controller can't advertise; [BleRoles] then reverses the roles. */
  fun supported(): Boolean = app.bluetoothAdapter()?.isMultipleAdvertisementSupported == true

  /** Advertises until cancelled, re-advertising at each window boundary with the new tag. */
  suspend fun run() {
    while (coroutineContext.isActive) {
      val adv = app.bluetoothAdapter()?.bluetoothLeAdvertiser
      if (adv == null || !BlePermissions.granted(app)) {
        delay(30_000)
        continue
      }
      val now = System.currentTimeMillis() / 1000
      val data =
        AdvertiseData.Builder()
          .setIncludeDeviceName(false)
          .setIncludeTxPowerLevel(false)
          .addServiceData(BleUuids.SERVICE_PARCEL, byteArrayOf(role) + BeaconTag.at(advKey(), now))
          .build()
      val settings =
        AdvertiseSettings.Builder()
          .setAdvertiseMode(mode)
          .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
          .setConnectable(true)
          .setTimeout(0)
          .build()
      val callback = object : AdvertiseCallback() {}
      try {
        adv.startAdvertising(settings, data, callback)
        delay((BeaconTag.WINDOW_S - now % BeaconTag.WINDOW_S) * 1000 + 500)
      } finally {
        runCatching { adv.stopAdvertising(callback) }
      }
    }
  }
}

/** Scans for a beacon of [role] whose tag [accept]s; null on timeout or when BLE is unavailable. */
@SuppressLint("MissingPermission")
object BleBeaconScanner {
  suspend fun find(
    context: Context,
    role: Byte,
    timeoutMs: Long,
    lowPower: Boolean = false,
    accept: (tag: ByteArray) -> Boolean,
  ): BluetoothDevice? {
    val app = context.applicationContext
    if (!BlePermissions.granted(app, advertise = false)) return null
    val scanner = app.bluetoothAdapter()?.bluetoothLeScanner ?: return null
    val hit = CompletableDeferred<BluetoothDevice>()
    val callback =
      object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
          val data = result.scanRecord?.getServiceData(BleUuids.SERVICE_PARCEL) ?: return
          if (data.size != 1 + BeaconTag.LEN || data[0] != role) return
          if (accept(data.copyOfRange(1, data.size))) hit.complete(result.device)
        }

        override fun onScanFailed(errorCode: Int) {
          hit.completeExceptionally(IllegalStateException("BLE scan failed: $errorCode"))
        }
      }
    val filter =
      ScanFilter.Builder()
        .setServiceData(BleUuids.SERVICE_PARCEL, byteArrayOf(role), byteArrayOf(-1))
        .build()
    val settings =
      ScanSettings.Builder()
        .setScanMode(if (lowPower) ScanSettings.SCAN_MODE_LOW_POWER else ScanSettings.SCAN_MODE_LOW_LATENCY)
        .build()
    return try {
      scanner.startScan(listOf(filter), settings, callback)
      withTimeoutOrNull(timeoutMs) { runCatching { hit.await() }.getOrNull() }
    } finally {
      runCatching { scanner.stopScan(callback) }
    }
  }

  fun matcher(advKey: ByteArray): (ByteArray) -> Boolean = { tag ->
    advKey.isNotEmpty() && BeaconTag.matches(advKey, tag, System.currentTimeMillis() / 1000)
  }
}
