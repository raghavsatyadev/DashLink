package io.github.raghavsatyadev.dashlink

import com.russhwolf.settings.Settings
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What this install does. Desktop is always [Companion] ("Client"); Android picks on first run. */
enum class AppRole(val label: String) {
  Dashcam("Dashcam"),
  Companion("Client"),
}

enum class AppPlatform {
  Android,
  Desktop;

  val canBeDashcam: Boolean
    get() = this == Android
}

/** Small persisted UI preferences (role, theme, sample mode) on multiplatform-settings. */
class AppPrefs(private val settings: Settings = Settings()) {
  private val _theme =
    MutableStateFlow(AppThemeMode.fromStorage(settings.getStringOrNull(KEY_THEME)))
  val theme: StateFlow<AppThemeMode> = _theme.asStateFlow()

  private val _role =
    MutableStateFlow(settings.getStringOrNull(KEY_ROLE)?.let { r -> AppRole.entries.find { it.name == r } })
  val role: StateFlow<AppRole?> = _role.asStateFlow()

  val sampleMode: Boolean
    get() = settings.getBoolean(KEY_SAMPLE, false)

  fun setTheme(mode: AppThemeMode) {
    settings.putString(KEY_THEME, mode.toStorage())
    _theme.value = mode
  }

  fun setRole(role: AppRole) {
    settings.putString(KEY_ROLE, role.name)
    _role.value = role
  }

  fun setSampleMode(on: Boolean) = settings.putBoolean(KEY_SAMPLE, on)

  /** Dashcam setup finished: launches (and HOME/reboots) go straight to Blackout and record. */
  val dashReady: Boolean
    get() = settings.getBoolean(KEY_DASH_READY, false)

  fun setDashReady(ready: Boolean) = settings.putBoolean(KEY_DASH_READY, ready)

  /** Android Auto: live camera preview is ON by default while driving (off = dark status HUD). */
  private val _aaPreviewWhileDriving =
    MutableStateFlow(settings.getBoolean(KEY_AA_PREVIEW_DRIVING, true))
  val aaPreviewWhileDriving: StateFlow<Boolean> = _aaPreviewWhileDriving.asStateFlow()

  fun setAaPreviewWhileDriving(enabled: Boolean) {
    settings.putBoolean(KEY_AA_PREVIEW_DRIVING, enabled)
    _aaPreviewWhileDriving.value = enabled
  }

  private companion object {
    const val KEY_THEME = "theme"
    const val KEY_ROLE = "role"
    const val KEY_SAMPLE = "sample_mode"
    const val KEY_DASH_READY = "dash_ready"
    const val KEY_AA_PREVIEW_DRIVING = "aa_preview_while_driving"
  }
}
