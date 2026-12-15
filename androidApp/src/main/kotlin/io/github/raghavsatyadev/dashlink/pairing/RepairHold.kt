package io.github.raghavsatyadev.dashlink.pairing

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import io.github.raghavsatyadev.dashlink.ble.BlePermissions

/**
 * Blind re-pair for a mounted Dashcam: holding Volume Down for [HOLD_MS] speaks a prompt and calls
 * [onTrigger] once per press. Only active while [enabled] (the Dashcam role).
 */
class RepairHold(private val enabled: () -> Boolean, private val onTrigger: () -> Unit) {
  private var fired = false

  /** Returns true when the event was consumed (so the volume doesn't change on a Dashcam). */
  fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    if (keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !enabled()) return false
    if (event.repeatCount == 0) fired = false
    if (!fired && event.eventTime - event.downTime >= HOLD_MS) {
      fired = true
      onTrigger()
    }
    return true
  }

  fun onKeyUp(keyCode: Int): Boolean {
    if (keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !enabled()) return false
    fired = false
    return true
  }

  companion object {
    const val HOLD_MS = 10_000L
    const val PROMPT = "Re-pair mode active — show Client QR to dashcam camera"
  }
}

/** Runtime permissions the link needs: Bluetooth LE roles plus nearby Wi-Fi for LocalOnlyHotspot. */
class LinkPermissions(private val activity: ComponentActivity, private val onResult: () -> Unit) {
  private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onResult() }

  fun request() {
    val missing = needed().filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    if (missing.isEmpty()) onResult() else launcher.launch(missing.toTypedArray())
  }

  private fun needed(): List<String> {
    val wifi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
    return (BlePermissions.needed().toList() + wifi).distinct()
  }
}
