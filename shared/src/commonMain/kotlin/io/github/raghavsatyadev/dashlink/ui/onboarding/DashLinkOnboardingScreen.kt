package io.github.raghavsatyadev.dashlink.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.raghavsatyadev.appkit.onboarding.OnboardingAnswers
import io.github.raghavsatyadev.appkit.onboarding.OnboardingFlowScaffold
import io.github.raghavsatyadev.appkit.onboarding.rememberOnboardingFlowState
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.appkit.theme.ui.ExpressiveThemeToggleButton
import io.github.raghavsatyadev.dashlink.AppPlatform
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.CompanionPriority
import io.github.raghavsatyadev.dashlink.DashcamLoopPreset
import io.github.raghavsatyadev.dashlink.pairing.ClientPairStatus
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview

/** Live device & pairing state displayed inside the adaptive onboarding setup steps. */
data class DashLinkOnboardingState(
  val platform: AppPlatform,
  val theme: AppThemeMode,
  val initialRole: AppRole? = null,
  val initialPriority: CompanionPriority = CompanionPriority.LiveView,
  val initialPreset: DashcamLoopPreset = DashcamLoopPreset.Balanced,
  val deviceVendor: String = "Android",
  val permissions: Map<DashPermission, Boolean> = emptyMap(),
  val batteryUnrestricted: Boolean = false,
  val homeLauncherEnabled: Boolean = false,
  val hasPairedDashcam: Boolean = false,
  val hasPairedClient: Boolean = false,
  val dashPairStatus: DashPairStatus = DashPairStatus.Idle,
  val clientPairStatus: ClientPairStatus = ClientPairStatus.Idle,
  val sampleActive: Boolean = false,
)

/** Callbacks triggered directly inside onboarding setup steps and on completion/skip. */
data class DashLinkOnboardingActions(
  val onTheme: (AppThemeMode) -> Unit = {},
  val onRequestPermissions: () -> Unit = {},
  val onRequestBatteryUnrestricted: () -> Unit = {},
  val onToggleHomeMode: (Boolean) -> Unit = {},
  val onOpenDashScanner: () -> Unit = {},
  val onRequestLinkPermissions: () -> Unit = {},
  val onOpenPairQr: () -> Unit = {},
  val onStartSample: () -> Unit = {},
  val onComplete: (AppRole, CompanionPriority, DashcamLoopPreset) -> Unit = { _, _, _ -> },
  val onSkip: (AppRole) -> Unit = {},
)

/**
 * Adaptive branching onboarding for DashLink powered by AppKit's [OnboardingFlowScaffold].
 *
 * Step 1 selects Dashcam vs Companion (skipped on Desktop, which is always Companion), then
 * dynamically branches to configure permissions, OEM survival, storage presets, pairing, and Home
 * focus right inside onboarding.
 */
@Composable
fun DashLinkOnboardingScreen(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
  modifier: Modifier = Modifier,
) {
  val defaultRoleId =
    when {
      !state.platform.canBeDashcam -> ROLE_COMPANION
      state.initialRole == AppRole.Dashcam -> ROLE_DASHCAM
      else -> ROLE_COMPANION
    }
  val initialAnswers =
    OnboardingAnswers()
      .withOption(STEP_ROLE, defaultRoleId)
      .withOption(STEP_COMP_PRIORITY, state.initialPriority.id)
      .withOption(STEP_DASH_PRESET, state.initialPreset.id)

  val flowState =
    rememberOnboardingFlowState(
      initialAnswers = initialAnswers,
      onComplete = { answers ->
        val role = resolvedRole(state.platform, answers)
        val priority = CompanionPriority.fromId(answers.selectedOption(STEP_COMP_PRIORITY))
        val preset = DashcamLoopPreset.fromId(answers.selectedOption(STEP_DASH_PRESET))
        actions.onComplete(role, priority, preset)
      },
    ) { answers ->
      buildDashLinkSteps(state, actions, answers)
    }

  OnboardingFlowScaffold(
    state = flowState,
    modifier = modifier,
    onSkip = { actions.onSkip(resolvedRole(state.platform, flowState.answers)) },
    topBarTrailing = {
      ExpressiveThemeToggleButton(mode = state.theme, onModeChange = actions.onTheme)
    },
  )
}

@Preview(name = "Onboarding Phone Light", widthDp = 412, heightDp = 840)
@Composable
private fun DashLinkOnboardingPhoneLightPreview() =
  DashPreview(dark = false) {
    DashLinkOnboardingScreen(
      state =
        DashLinkOnboardingState(
          platform = AppPlatform.Android,
          theme = AppThemeMode.LIGHT,
          initialRole = AppRole.Dashcam,
          permissions = mapOf(DashPermission.CAMERA to true, DashPermission.NOTIFICATIONS to true),
        ),
      actions = DashLinkOnboardingActions(),
    )
  }

@Preview(name = "Onboarding Desktop Dark", widthDp = 960, heightDp = 640)
@Composable
private fun DashLinkOnboardingDesktopDarkPreview() =
  DashPreview(dark = true) {
    DashLinkOnboardingScreen(
      state =
        DashLinkOnboardingState(
          platform = AppPlatform.Desktop,
          theme = AppThemeMode.DARK,
          initialRole = AppRole.Companion,
          hasPairedDashcam = true,
        ),
      actions = DashLinkOnboardingActions(),
    )
  }
