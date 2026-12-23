package io.github.raghavsatyadev.dashlink.ui.onboarding

import androidx.compose.ui.graphics.vector.ImageVector
import io.github.raghavsatyadev.appkit.onboarding.OnboardingAnswers
import io.github.raghavsatyadev.appkit.onboarding.OnboardingFeature
import io.github.raghavsatyadev.appkit.onboarding.OnboardingMedia
import io.github.raghavsatyadev.appkit.onboarding.OnboardingOption
import io.github.raghavsatyadev.appkit.onboarding.OnboardingSetupItem
import io.github.raghavsatyadev.appkit.onboarding.OnboardingSetupStatus
import io.github.raghavsatyadev.appkit.onboarding.OnboardingStep
import io.github.raghavsatyadev.appkit.onboarding.OnboardingSummaryHighlight
import io.github.raghavsatyadev.dashlink.AppPlatform
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.DashcamLoopPreset
import io.github.raghavsatyadev.dashlink.pairing.ClientPairStatus
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons

internal const val STEP_ROLE = "role"
internal const val STEP_DASH_PERMS = "dash_permissions"
internal const val STEP_DASH_KEEP = "dash_keep_running"
internal const val STEP_DASH_PRESET = "dash_preset"
internal const val STEP_DASH_PAIR = "dash_pair"
internal const val STEP_COMP_FEATURES = "companion_features"
internal const val STEP_COMP_PAIR = "companion_pair"
internal const val STEP_READY = "ready"

internal const val ROLE_DASHCAM = "dashcam"
internal const val ROLE_COMPANION = "companion"

internal fun resolvedRole(platform: AppPlatform, answers: OnboardingAnswers): AppRole =
  if (platform.canBeDashcam && answers.selectedOption(STEP_ROLE) == ROLE_DASHCAM) {
    AppRole.Dashcam
  } else {
    AppRole.Companion
  }

internal fun buildDashLinkSteps(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
  answers: OnboardingAnswers,
): List<OnboardingStep> = buildList {
  if (state.platform.canBeDashcam) {
    add(roleChoiceStep())
  }
  val isDashcam = resolvedRole(state.platform, answers) == AppRole.Dashcam
  if (isDashcam) {
    add(dashcamPermissionsStep(state, actions))
    add(dashcamKeepRunningStep(state, actions))
    add(dashcamPresetStep())
    add(dashcamPairStep(state, actions))
    add(dashcamReadyStep(state, answers))
  } else {
    add(companionFeaturesStep(state))
    add(companionPairStep(state, actions))
    add(companionReadyStep(state))
  }
}

private fun roleChoiceStep(): OnboardingStep.ChoiceStep =
  OnboardingStep.ChoiceStep(
    id = STEP_ROLE,
    title = "What is this phone for?",
    subtitle =
      "DashLink uses two devices: an old phone that records, and the one you carry. You can change this in Settings.",
    media = OnboardingMedia.Graphic { DashcamWindshieldGraphic(it) },
    options =
      listOf(
        OnboardingOption(
          id = ROLE_DASHCAM,
          title = "Dashcam",
          subtitle = "A spare phone that stays in the car and records the road.",
          icon = DashIcons.Videocam,
        ),
        OnboardingOption(
          id = ROLE_COMPANION,
          title = "Companion",
          subtitle = "The phone you carry. Watch live, save clips and change dashcam settings.",
          icon = DashIcons.Phone,
        ),
      ),
  )

private fun dashcamPermissionsStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  fun item(perm: DashPermission, icon: ImageVector) =
    OnboardingSetupItem(
      id = "perm_${perm.name.lowercase()}",
      title = perm.title,
      subtitle = perm.why,
      actionLabel = "Allow",
      status =
        if (state.permissions[perm] == true) OnboardingSetupStatus.Completed
        else OnboardingSetupStatus.Pending,
      required = perm.required,
      icon = icon,
      onAction = { actions.onRequestPermission(perm) },
    )
  return OnboardingStep.SetupStep(
    id = STEP_DASH_PERMS,
    title = "Allow recording",
    subtitle = "Only the camera is required. Android asks for each one in turn.",
    items =
      listOf(
        item(DashPermission.CAMERA, DashIcons.Videocam),
        item(DashPermission.MICROPHONE, DashIcons.Mic),
        item(DashPermission.LOCATION, DashIcons.Place),
        item(DashPermission.NOTIFICATIONS, DashIcons.Bell),
        item(DashPermission.NEARBY, DashIcons.Wifi),
      ),
  )
}

private fun dashcamKeepRunningStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  val vendor = state.deviceVendor.ifBlank { "Android" }
  val pickHome = state.homeLauncherEnabled && !state.isDefaultHome
  return OnboardingStep.SetupStep(
    id = STEP_DASH_KEEP,
    title = "Keep it recording",
    subtitle = "Phones close apps to save battery. These two settings stop that from ending a recording.",
    items =
      listOf(
        OnboardingSetupItem(
          id = "oem_battery",
          title = "No battery limits",
          subtitle = "Set battery use to Unrestricted so $vendor leaves DashLink running.",
          actionLabel = "Change",
          status =
            if (state.batteryUnrestricted) OnboardingSetupStatus.Completed
            else OnboardingSetupStatus.Pending,
          icon = DashIcons.Tune,
          onAction = actions.onRequestBatteryUnrestricted,
        ),
        OnboardingSetupItem(
          id = "dash_home_mode",
          title = "Open by itself after a restart",
          subtitle =
            if (pickHome) "Enabled — pick DashLink in Android's Home app list to finish."
            else
              "Makes DashLink the home screen. Best for a phone that only lives in the car. " +
                "You can jump back to your normal home screen anytime from Dashcam Home or Settings.",
          actionLabel = if (pickHome) "Choose home app" else "Turn on",
          status =
            if (state.isDefaultHome) OnboardingSetupStatus.Completed
            else OnboardingSetupStatus.Pending,
          icon = DashIcons.Shield,
          onAction = { actions.onToggleHomeMode(if (pickHome) true else !state.homeLauncherEnabled) },
        ),
      ),
  )
}

private fun dashcamPresetStep(): OnboardingStep.ChoiceStep =
  OnboardingStep.ChoiceStep(
    id = STEP_DASH_PRESET,
    title = "How should it record?",
    subtitle = "When storage fills up, the oldest clips are replaced. Locked clips are always kept.",
    options =
      listOf(
        OnboardingOption(
          id = DashcamLoopPreset.Balanced.id,
          title = "1080p, starts by itself",
          subtitle = "Records with the screen dark as soon as the car powers on.",
          icon = DashIcons.Videocam,
          badge = "Recommended",
        ),
        OnboardingOption(
          id = DashcamLoopPreset.LongRange.id,
          title = "720p, starts by itself",
          subtitle = "Fits more hours on a phone with little storage.",
          icon = DashIcons.Devices,
        ),
        OnboardingOption(
          id = DashcamLoopPreset.HighDetail.id,
          title = "1080p, you start it",
          subtitle = "Records only after you tap Start on the dashcam.",
          icon = DashIcons.Lock,
        ),
      ),
  )

private fun dashcamPairStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  val status =
    when {
      state.hasPairedClient || state.dashPairStatus is DashPairStatus.Done ->
        OnboardingSetupStatus.Completed
      state.dashPairStatus is DashPairStatus.Connecting ||
        state.dashPairStatus is DashPairStatus.ConfirmSas -> OnboardingSetupStatus.InProgress
      state.dashPairStatus is DashPairStatus.Failed ->
        OnboardingSetupStatus.NeedsAttention(state.dashPairStatus.reason)
      else -> OnboardingSetupStatus.Pending
    }
  return OnboardingStep.SetupStep(
    id = STEP_DASH_PAIR,
    title = "Pair with your phone or PC",
    subtitle = "You do this once. After that they reconnect by themselves.",
    items =
      listOf(
        OnboardingSetupItem(
          id = "dash_pair_qr",
          title = "Scan the pairing code",
          subtitle =
            if (status is OnboardingSetupStatus.Completed) "Paired and ready."
            else "Open DashLink on the other device, choose Companion, then Show code.",
          actionLabel = "Scan code",
          status = status,
          icon = DashIcons.Wifi,
          onAction = actions.onOpenDashScanner,
        )
      ),
  )
}

private fun dashcamReadyStep(
  state: DashLinkOnboardingState,
  answers: OnboardingAnswers,
): OnboardingStep.ReadyStep {
  val preset = DashcamLoopPreset.fromId(answers.selectedOption(STEP_DASH_PRESET))
  val paired = state.hasPairedClient || state.dashPairStatus is DashPairStatus.Done
  val cameraAllowed = state.permissions[DashPermission.CAMERA] == true
  return OnboardingStep.ReadyStep(
    id = STEP_READY,
    title = if (cameraAllowed) "The dashcam is ready" else "The camera still needs access",
    subtitle =
      when {
        !cameraAllowed -> "Go back and allow the camera, or do it later from the dashcam screen."
        preset.autoBlackout -> "Mount the phone and plug it into the car. Recording starts with the car."
        else -> "Mount the phone, plug it into the car and tap Start when you drive."
      },
    primaryActionLabel = "Open dashcam",
    summaryItems =
      listOf(
        OnboardingSummaryHighlight("Recording", preset.label, DashIcons.Videocam),
        OnboardingSummaryHighlight(
          "Battery limits",
          if (state.batteryUnrestricted) "Off" else "On, recording may stop",
          DashIcons.Tune,
        ),
        OnboardingSummaryHighlight(
          "Companion",
          if (paired) "Paired" else "Not paired yet",
          DashIcons.Wifi,
        ),
      ),
  )
}

private fun companionFeaturesStep(state: DashLinkOnboardingState): OnboardingStep.WalkthroughStep {
  val isDesktop = state.platform == AppPlatform.Desktop
  val device = if (isDesktop) "PC" else "phone"
  return OnboardingStep.WalkthroughStep(
    id = STEP_COMP_FEATURES,
    title = "Your dashcam, on this $device",
    subtitle = "An old phone in the car records. You see and control it from here.",
    features =
      listOf(
        OnboardingFeature(
          "Watch live",
          "See the road and the cabin, and lock a clip with one ${if (isDesktop) "click" else "tap"}.",
          DashIcons.Videocam,
        ),
        OnboardingFeature(
          "Save clips",
          "Download clips and GPS/speed files here, or back them up to your own Immich or WebDAV server.",
          DashIcons.Devices,
        ),
        OnboardingFeature(
          "Change its settings",
          "No need to touch the phone on the windshield.",
          DashIcons.Tune,
        ),
        OnboardingFeature(
          "Stays between your devices",
          "Video goes over your own Wi-Fi, encrypted. There is no DashLink account or cloud.",
          DashIcons.Shield,
        ),
      ),
  )
}

private fun companionPairStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  val isAndroid = state.platform == AppPlatform.Android
  val status =
    when {
      state.hasPairedDashcam || state.clientPairStatus is ClientPairStatus.Done ->
        OnboardingSetupStatus.Completed
      state.clientPairStatus is ClientPairStatus.ShowingCode ||
        state.clientPairStatus is ClientPairStatus.Handshaking ||
        state.clientPairStatus is ClientPairStatus.ConfirmSas -> OnboardingSetupStatus.InProgress
      state.clientPairStatus is ClientPairStatus.Failed ->
        OnboardingSetupStatus.NeedsAttention(state.clientPairStatus.reason)
      state.clientPairStatus is ClientPairStatus.Expired ->
        OnboardingSetupStatus.NeedsAttention("The code expired. Show a new one.")
      else -> OnboardingSetupStatus.Pending
    }
  return OnboardingStep.SetupStep(
    id = STEP_COMP_PAIR,
    title = "Connect your dashcam",
    subtitle =
      if (isAndroid) "Install DashLink on the spare phone, choose Dashcam there, and keep it next to you."
      else "Install DashLink on the spare phone and choose Dashcam there. Both need the same Wi-Fi.",
    items =
      buildList {
        if (isAndroid) {
          add(
            OnboardingSetupItem(
              id = "comp_link_perms",
              title = "Find nearby devices",
              subtitle = "Lets this phone reach the dashcam in the car without a router.",
              actionLabel = "Allow",
              status =
                if (state.permissions[DashPermission.NEARBY] == true)
                  OnboardingSetupStatus.Completed
                else OnboardingSetupStatus.Pending,
              icon = DashIcons.Wifi,
              onAction = actions.onRequestLinkPermissions,
            )
          )
        }
        add(
          OnboardingSetupItem(
            id = "comp_pair_qr",
            title = "Pair with a code",
            subtitle =
              if (status is OnboardingSetupStatus.Completed) "Paired. It reconnects by itself."
              else "Shows a code here. Scan it with the dashcam phone.",
            actionLabel = "Show code",
            status = status,
            icon = DashIcons.Devices,
            onAction = actions.onOpenPairQr,
          )
        )
        add(
          OnboardingSetupItem(
            id = "comp_sample",
            title = "No dashcam yet?",
            subtitle = "Look around with sample dashcams and clips. You can pair a real one later.",
            actionLabel = "Use samples",
            status =
              if (state.sampleActive) OnboardingSetupStatus.Completed
              else OnboardingSetupStatus.Pending,
            icon = DashIcons.Play,
            onAction = actions.onStartSample,
          )
        )
      },
  )
}

private fun companionReadyStep(state: DashLinkOnboardingState): OnboardingStep.ReadyStep {
  val paired = state.hasPairedDashcam || state.clientPairStatus is ClientPairStatus.Done
  return OnboardingStep.ReadyStep(
    id = STEP_READY,
    title = if (paired) "Your dashcam is connected" else "You can pair any time",
    subtitle =
      if (paired) "Open Home to watch it live and see its clips."
      else "Home has a Pair button. This guide is also in Settings.",
    primaryActionLabel = "Open Home",
    summaryItems =
      listOf(
        OnboardingSummaryHighlight(
          "Dashcam",
          when {
            paired -> "Paired"
            state.sampleActive -> "Showing samples"
            else -> "Not paired yet"
          },
          DashIcons.Wifi,
        )
      ),
  )
}
