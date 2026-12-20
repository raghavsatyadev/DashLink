package io.github.raghavsatyadev.dashlink.triggers

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig

/** Decides whether a Bluetooth device is the car, for parking automation and the status flag. */
object CarBluetooth {
  /**
   * The address picked in settings wins. Without one, only car audio and hands-free units count:
   * earbuds, headsets and speakers share the AUDIO_VIDEO major class but say nothing about a car.
   */
  @SuppressLint("MissingPermission")
  fun matches(context: Context, config: RecordingConfig, device: BluetoothDevice?): Boolean {
    if (device == null) return false
    val configured = config.carBluetoothAddress.trim()
    if (configured.isNotEmpty()) {
      return runCatching { device.address.equals(configured, ignoreCase = true) }.getOrDefault(false)
    }
    // Without BLUETOOTH_CONNECT the device class can't be read.
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
    ) {
      return false
    }
    // DashLink's own Companion phone is a pure BLE peer; its reconnects must not wake a parked dashcam.
    if (runCatching { device.type }.getOrNull() == BluetoothDevice.DEVICE_TYPE_LE) return false
    val deviceClass = runCatching { device.bluetoothClass?.deviceClass }.getOrNull()
    return deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
      deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
  }
}
