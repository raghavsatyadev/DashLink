package io.github.raghavsatyadev.dashlink.ui.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import io.github.raghavsatyadev.appkit.onboarding.OnboardingAnswers
import io.github.raghavsatyadev.appkit.onboarding.OnboardingFlowState
import io.github.raghavsatyadev.appkit.onboarding.OnboardingJourneyGraph
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.CompanionPriority
import io.github.raghavsatyadev.dashlink.DashcamLoopPreset

/**
 * Holds the onboarding step and answers. The app keeps it in the Onboarding entry's ViewModel store,
 * so leaving for a pairing screen and coming back resumes on the same step with the same choices.
 */
class DashLinkOnboardingFlow(initialState: DashLinkOnboardingState) : ViewModel() {
  private var latestState by mutableStateOf(initialState)
  private var latestActions = DashLinkOnboardingActions()

  // Steps outlive a composition (and an activity), so their callbacks look up the latest actions.
  private val forwarded =
    DashLinkOnboardingActions(
      onTheme = { latestActions.onTheme(it) },
      onRequestPermissions = { latestActions.onRequestPermissions() },
      onRequestBatteryUnrestricted = { latestActions.onRequestBatteryUnrestricted() },
      onToggleHomeMode = { latestActions.onToggleHomeMode(it) },
      onOpenDashScanner = { latestActions.onOpenDashScanner() },
      onRequestLinkPermissions = { latestActions.onRequestLinkPermissions() },
      onOpenPairQr = { latestActions.onOpenPairQr() },
      onStartSample = { latestActions.onStartSample() },
    )

  val flowState =
    OnboardingFlowState(
      graph = OnboardingJourneyGraph { buildDashLinkSteps(latestState, forwarded, it) },
      initialAnswers = initialAnswers(initialState),
      onComplete = { answers ->
        latestActions.onComplete(
          resolvedRole(latestState.platform, answers),
          CompanionPriority.fromId(answers.selectedOption(STEP_COMP_PRIORITY)),
          DashcamLoopPreset.fromId(answers.selectedOption(STEP_DASH_PRESET)),
        )
      },
    )

  fun update(state: DashLinkOnboardingState, actions: DashLinkOnboardingActions) {
    latestState = state
    latestActions = actions
  }

  fun skip() = latestActions.onSkip(resolvedRole(latestState.platform, flowState.answers))

  private fun initialAnswers(state: DashLinkOnboardingState): OnboardingAnswers {
    val roleId =
      if (state.platform.canBeDashcam && state.initialRole == AppRole.Dashcam) ROLE_DASHCAM
      else ROLE_COMPANION
    return OnboardingAnswers()
      .withOption(STEP_ROLE, roleId)
      .withOption(STEP_COMP_PRIORITY, state.initialPriority.id)
      .withOption(STEP_DASH_PRESET, state.initialPreset.id)
  }
}
