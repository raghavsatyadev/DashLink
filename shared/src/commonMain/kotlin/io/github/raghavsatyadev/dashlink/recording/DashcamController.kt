package io.github.raghavsatyadev.dashlink.recording

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The recording engine as the UI sees it. Android backs it with `DashcamService`; desktop and
 * previews use [FakeDashcamController]. Nothing here is Android-specific.
 */
interface DashcamController {
  val status: StateFlow<RecordingStatus>
  val config: StateFlow<RecordingConfig>

  /** Starts the foreground recording service (no-op if already recording). */
  fun start()

  /** Finalizes the open segment and stops recording. */
  fun stop()

  fun updateConfig(transform: (RecordingConfig) -> RecordingConfig)

  fun setMicMuted(muted: Boolean) = updateConfig { it.copy(micMuted = muted) }
}

/** Runtime permissions the dashcam asks for during setup. */
enum class DashPermission(val title: String, val why: String, val required: Boolean) {
  CAMERA("Camera", "Record the road (and the cabin, if the phone has a second camera).", true),
  MICROPHONE("Microphone", "Optional cabin audio. You can mute it any time.", false),
  LOCATION("Location", "Speed and GPS track saved next to each clip.", false),
  NOTIFICATIONS("Notifications", "Shows that recording is running (Android requires it).", false),
  NEARBY("Nearby devices", "Reaches your phone or PC over Bluetooth when there is no Wi-Fi.", false),
}

/** Setup-time platform hooks: runtime permissions, battery/OEM settings, HOME mode and blackout. */
interface DashSetupController {
  /** Granted state per permission; refreshed when the app resumes. */
  val permissions: StateFlow<Map<DashPermission, Boolean>>

  /** Whether Android's battery optimization is disabled ("Unrestricted") for DashLink. */
  val batteryUnrestricted: StateFlow<Boolean>

  /** Whether DashLink's HOME launcher alias is enabled. */
  val homeLauncherEnabled: StateFlow<Boolean>

  /** True only while DashLink is actually the system's current default HOME app. */
  val isDefaultHome: StateFlow<Boolean>

  /** A screen lock is set: after a reboot the phone must be unlocked once before recording. */
  val deviceSecure: Boolean

  fun requestPermissions()

  /** Asks for just [permission]; opens App Info when it was denied for good so Allow never silently fails. */
  fun requestPermission(permission: DashPermission) = requestPermissions()

  /** Opens the system 1-tap dialog (or battery settings) to disable battery optimization. */
  fun requestBatteryUnrestricted()

  /** Opens OEM autostart / background-app settings if available, otherwise DashLink's App Info. */
  fun openOemAutostartSettings()

  fun refresh()

  /** Enables/disables the HOME alias; enabling also opens the system default-home picker. */
  fun setHomeLauncherEnabled(enabled: Boolean)

  /** Jumps straight to the phone's normal launcher without changing the default home app. */
  fun openDefaultLauncher() = Unit

  /** Opens Android's default home app picker. */
  fun openHomeSettings() = Unit

  /** Blackout: near-zero brightness + keep the screen on while [on]; restores both when off. */
  fun setBlackoutWindow(on: Boolean)
}

/** In-memory stand-in for desktop, previews and sample mode. */
class FakeDashcamController(initial: RecordingStatus = RecordingStatus()) : DashcamController {
  private val _status = MutableStateFlow(initial)
  override val status: StateFlow<RecordingStatus> = _status.asStateFlow()
  private val _config = MutableStateFlow(RecordingConfig())
  override val config: StateFlow<RecordingConfig> = _config.asStateFlow()

  override fun start() = _status.update { it.copy(state = DashcamState.DRIVING) }

  override fun stop() = _status.update { it.copy(state = DashcamState.IDLE) }

  override fun updateConfig(transform: (RecordingConfig) -> RecordingConfig) {
    _config.update(transform)
    _status.update { it.copy(micMuted = _config.value.micMuted) }
  }
}

/** Setup stand-in: everything granted, HOME mode kept in memory. */
class FakeDashSetupController : DashSetupController {
  override val permissions: StateFlow<Map<DashPermission, Boolean>> =
    MutableStateFlow(DashPermission.entries.associateWith { true })
  private val _battery = MutableStateFlow(true)
  override val batteryUnrestricted: StateFlow<Boolean> = _battery.asStateFlow()
  private val _home = MutableStateFlow(false)
  override val homeLauncherEnabled: StateFlow<Boolean> = _home.asStateFlow()
  private val _isDefaultHome = MutableStateFlow(false)
  override val isDefaultHome: StateFlow<Boolean> = _isDefaultHome.asStateFlow()
  override val deviceSecure: Boolean = false

  override fun requestPermissions() = Unit

  override fun requestPermission(permission: DashPermission) = Unit

  override fun requestBatteryUnrestricted() {
    _battery.value = true
  }

  override fun openOemAutostartSettings() = Unit

  override fun refresh() = Unit

  override fun setHomeLauncherEnabled(enabled: Boolean) {
    _home.value = enabled
    _isDefaultHome.value = enabled
  }

  override fun openDefaultLauncher() = Unit

  override fun openHomeSettings() = Unit

  override fun setBlackoutWindow(on: Boolean) = Unit
}
