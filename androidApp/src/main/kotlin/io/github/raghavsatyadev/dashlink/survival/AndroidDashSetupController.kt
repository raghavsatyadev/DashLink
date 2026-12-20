package io.github.raghavsatyadev.dashlink.survival

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.recording.DashSetupController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real Android setup hooks for the dashcam onboarding and blackout screen. Construct it in
 * `onCreate` (it registers an activity-result launcher, which must happen before STARTED).
 */
class AndroidDashSetupController(private val activity: ComponentActivity) : DashSetupController {
  private val _permissions = MutableStateFlow(currentPermissions())
  override val permissions: StateFlow<Map<DashPermission, Boolean>> = _permissions.asStateFlow()
  private val _battery = MutableStateFlow(OemSettingsIntents.isBatteryUnrestricted(activity))
  override val batteryUnrestricted: StateFlow<Boolean> = _battery.asStateFlow()
  private val _home = MutableStateFlow(HomeLauncherToggle.isEnabled(activity))
  override val homeLauncherEnabled: StateFlow<Boolean> = _home.asStateFlow()
  private val _isDefaultHome = MutableStateFlow(HomeLauncherToggle.isDefaultHome(activity))
  override val isDefaultHome: StateFlow<Boolean> = _isDefaultHome.asStateFlow()
  override val deviceSecure: Boolean
    get() = HomeLauncherToggle.isDeviceSecure(activity)

  private val launcher =
    activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

  private var savedBrightness: Float? = null
  private val attempted = mutableSetOf<DashPermission>()

  override fun requestPermissions() {
    val missing = DashPermission.entries.filter { _permissions.value[it] != true }.flatMap(::manifestNames)
    if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
  }

  override fun requestPermission(permission: DashPermission) {
    val missing = manifestNames(permission).filterNot(::granted)
    if (missing.isEmpty()) {
      // Nothing to prompt for (e.g. notifications below API 33) but still not granted: system settings.
      if (_permissions.value[permission] != true) OemSettingsIntents.openAppInfo(activity)
      refresh()
      return
    }
    val permanentlyDenied =
      permission in attempted && missing.none { activity.shouldShowRequestPermissionRationale(it) }
    if (permanentlyDenied) {
      OemSettingsIntents.openAppInfo(activity)
    } else {
      attempted += permission
      launcher.launch(missing.toTypedArray())
    }
  }

  override fun requestBatteryUnrestricted() {
    OemSettingsIntents.requestBatteryUnrestricted(activity)
  }

  override fun openOemAutostartSettings() {
    OemSettingsIntents.openOemAutostartOrAppInfo(activity)
  }

  override fun refresh() {
    _permissions.value = currentPermissions()
    _battery.value = OemSettingsIntents.isBatteryUnrestricted(activity)
    _home.value = HomeLauncherToggle.isEnabled(activity)
    _isDefaultHome.value = HomeLauncherToggle.isDefaultHome(activity)
  }

  override fun setHomeLauncherEnabled(enabled: Boolean) {
    HomeLauncherToggle.setEnabled(activity, enabled)
    // Disabling the alias hands the default back to the system launcher on its own.
    refresh()
    if (enabled) HomeLauncherToggle.openHomeSettings(activity)
  }

  override fun openDefaultLauncher() {
    HomeLauncherToggle.openDefaultLauncher(activity)
    refresh()
  }

  override fun openHomeSettings() = HomeLauncherToggle.openHomeSettings(activity)

  /** OLED blackout: 1% brightness, screen kept on, system bars hidden; all restored on exit. */
  override fun setBlackoutWindow(on: Boolean) {
    val window = activity.window
    val insets = WindowCompat.getInsetsController(window, window.decorView)
    val attrs = window.attributes
    if (on) {
      if (savedBrightness == null) savedBrightness = attrs.screenBrightness
      attrs.screenBrightness = BLACKOUT_BRIGHTNESS
      window.attributes = attrs
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      insets.hide(WindowInsetsCompat.Type.systemBars())
    } else {
      attrs.screenBrightness = savedBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
      savedBrightness = null
      window.attributes = attrs
      window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      insets.show(WindowInsetsCompat.Type.systemBars())
    }
  }

  private fun currentPermissions(): Map<DashPermission, Boolean> =
    DashPermission.entries.associateWith { p ->
      when (p) {
        DashPermission.LOCATION -> manifestNames(p).any(::granted)
        DashPermission.NOTIFICATIONS ->
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(Manifest.permission.POST_NOTIFICATIONS)
          } else {
            NotificationManagerCompat.from(activity).areNotificationsEnabled()
          }
        else -> manifestNames(p).all(::granted)
      }
    }

  private fun manifestNames(p: DashPermission): List<String> =
    when (p) {
      DashPermission.CAMERA -> listOf(Manifest.permission.CAMERA)
      DashPermission.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
      DashPermission.LOCATION -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
      DashPermission.NOTIFICATIONS ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
      DashPermission.NEARBY ->
        // Same set as LinkPermissions, so one grant satisfies both.
        when {
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            listOf(
              Manifest.permission.BLUETOOTH_CONNECT,
              Manifest.permission.BLUETOOTH_SCAN,
              Manifest.permission.BLUETOOTH_ADVERTISE,
              Manifest.permission.NEARBY_WIFI_DEVICES,
            )
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            listOf(
              Manifest.permission.BLUETOOTH_CONNECT,
              Manifest.permission.BLUETOOTH_SCAN,
              Manifest.permission.BLUETOOTH_ADVERTISE,
              Manifest.permission.ACCESS_FINE_LOCATION,
            )
          else -> listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

  private fun granted(permission: String) =
    ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

  private companion object {
    const val BLACKOUT_BRIGHTNESS = 0.01f
  }
}
