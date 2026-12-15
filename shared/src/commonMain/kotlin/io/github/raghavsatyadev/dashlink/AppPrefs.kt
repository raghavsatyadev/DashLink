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

/** Primary companion workflow chosen in onboarding; shapes the Home hero CTA. */
enum class CompanionPriority(val id: String, val label: String) {
  LiveView("live_view", "Live View & Instant Clip Download"),
  AutoOffload("auto_offload", "Auto-Offload & Self-Hosted Backup");

  companion object {
    fun fromId(id: String?): CompanionPriority = entries.find { it.id == id } ?: LiveView
  }
}

/** Dashcam storage loop & blackout auto-start preset chosen in onboarding. */
enum class DashcamLoopPreset(val id: String, val label: String, val autoBlackout: Boolean) {
  Balanced("balanced", "1080p Loop · Auto Blackout", true),
  LongRange("long_range", "720p Extended Loop · Auto Blackout", true),
  HighDetail("high_detail", "1080p + Impact Lock · Manual Start", false);

  companion object {
    fun fromId(id: String?): DashcamLoopPreset = entries.find { it.id == id } ?: Balanced
  }
}

/** Small persisted UI preferences (role, theme, onboarding, sample mode) on multiplatform-settings. */
class AppPrefs(private val settings: Settings = Settings()) {
  private val _theme =
    MutableStateFlow(AppThemeMode.fromStorage(settings.getStringOrNull(KEY_THEME)))
  val theme: StateFlow<AppThemeMode> = _theme.asStateFlow()

  private val _role =
    MutableStateFlow(settings.getStringOrNull(KEY_ROLE)?.let { r -> AppRole.entries.find { it.name == r } })
  val role: StateFlow<AppRole?> = _role.asStateFlow()

  private val _companionPriority =
    MutableStateFlow(CompanionPriority.fromId(settings.getStringOrNull(KEY_COMPANION_PRIORITY)))
  val companionPriority: StateFlow<CompanionPriority> = _companionPriority.asStateFlow()

  private val _dashcamLoopPreset =
    MutableStateFlow(DashcamLoopPreset.fromId(settings.getStringOrNull(KEY_DASHCAM_PRESET)))
  val dashcamLoopPreset: StateFlow<DashcamLoopPreset> = _dashcamLoopPreset.asStateFlow()

  val sampleMode: Boolean
    get() = settings.getBoolean(KEY_SAMPLE, false)

  val onboardingCompleted: Boolean
    get() = settings.getBoolean(KEY_ONBOARDING_DONE, false)

  fun setTheme(mode: AppThemeMode) {
    settings.putString(KEY_THEME, mode.toStorage())
    _theme.value = mode
  }

  fun setRole(role: AppRole) {
    settings.putString(KEY_ROLE, role.name)
    _role.value = role
  }

  fun setCompanionPriority(priority: CompanionPriority) {
    settings.putString(KEY_COMPANION_PRIORITY, priority.id)
    _companionPriority.value = priority
  }

  fun setDashcamLoopPreset(preset: DashcamLoopPreset) {
    settings.putString(KEY_DASHCAM_PRESET, preset.id)
    _dashcamLoopPreset.value = preset
  }

  fun setOnboardingCompleted(completed: Boolean) = settings.putBoolean(KEY_ONBOARDING_DONE, completed)

  fun resetOnboarding() = settings.putBoolean(KEY_ONBOARDING_DONE, false)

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
    const val KEY_ONBOARDING_DONE = "onboarding_done"
    const val KEY_COMPANION_PRIORITY = "companion_priority"
    const val KEY_DASHCAM_PRESET = "dashcam_preset"
    const val KEY_AA_PREVIEW_DRIVING = "aa_preview_while_driving"
  }
}
