package io.github.raghavsatyadev.dashlink.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** UI state for pushing a local APK update from Client to a specific paired Dashcam. */
data class ApkPushState(
  val busy: Boolean = false,
  val progress: Float = 0f,
  val message: String? = null,
)

/**
 * Platform-provided APK picker + pusher (Dev + Git on Android, Desktop on PC; null in Prod Android
 * builds so Prod never exposes or links APK self-update).
 */
interface ApkPushController {
  val state: StateFlow<ApkPushState>

  /** Opens the platform file picker for an APK and streams it strictly to [dashcamId]. */
  fun pickAndPush(dashcamId: String)
}

/** No-op stand-in for Compose previews. */
class FakeApkPushController(initial: ApkPushState = ApkPushState()) : ApkPushController {
  override val state: StateFlow<ApkPushState> = MutableStateFlow(initial)

  override fun pickAndPush(dashcamId: String) {}
}
