package io.github.raghavsatyadev.dashlink.ui.onboarding

import io.github.raghavsatyadev.appkit.onboarding.DeviceLinkGraphic
import io.github.raghavsatyadev.appkit.onboarding.OnboardingAnswers
import io.github.raghavsatyadev.appkit.onboarding.OnboardingMedia
import io.github.raghavsatyadev.appkit.onboarding.OnboardingOption
import io.github.raghavsatyadev.appkit.onboarding.OnboardingSetupItem
import io.github.raghavsatyadev.appkit.onboarding.OnboardingSetupStatus
import io.github.raghavsatyadev.appkit.onboarding.OnboardingStep
import io.github.raghavsatyadev.appkit.onboarding.OnboardingSummaryHighlight
import io.github.raghavsatyadev.appkit.onboarding.OnboardingVideoSource
import io.github.raghavsatyadev.appkit.onboarding.PulsingRadarGraphic
import io.github.raghavsatyadev.appkit.onboarding.ShieldPulseGraphic
import io.github.raghavsatyadev.appkit.onboarding.SparkFocusGraphic
import io.github.raghavsatyadev.dashlink.AppPlatform
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.CompanionPriority
import io.github.raghavsatyadev.dashlink.DashcamLoopPreset
import io.github.raghavsatyadev.dashlink.pairing.ClientPairStatus
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons

internal const val STEP_ROLE = "role"
internal const val STEP_DASH_PERMS = "dash_permissions"
internal const val STEP_DASH_PRESET = "dash_preset"
internal const val STEP_DASH_PAIR = "dash_pair"
internal const val STEP_COMP_PRIORITY = "companion_priority"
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
    add(dashcamPresetStep())
    add(dashcamPairStep(state, actions))
    add(dashcamReadyStep(state, answers))
  } else {
    add(companionPriorityStep())
    add(companionPairStep(state, actions))
    add(companionReadyStep(state, answers))
  }
}

private fun roleChoiceStep(): OnboardingStep.ChoiceStep =
  OnboardingStep.ChoiceStep(
    id = STEP_ROLE,
    eyebrow = "Welcome to DashLink",
    title = "Choose this device's role",
    subtitle = "Your selection adapts the setup steps and home screen automatically.",
    media = OnboardingMedia.Graphic { DashcamWindshieldGraphic(it) },
    options =
      listOf(
        OnboardingOption(
          id = ROLE_DASHCAM,
          title = "Dashcam (Spare Phone in Car)",
          subtitle = "Mount on the windshield for crash-safe loop recording & blackout mode.",
          icon = DashIcons.Videocam,
          badge = "Windshield",
        ),
        OnboardingOption(
          id = ROLE_COMPANION,
          title = "Companion (Daily Phone / Desktop Viewer)",
          subtitle = "Watch live video, sync SHA-256 verified clips, and tune settings remotely.",
          icon = DashIcons.Phone,
          badge = "Recommended",
        ),
      ),
  )

private fun dashcamPermissionsStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  val vendor = state.deviceVendor.ifBlank { "Android" }
  fun permStatus(perm: DashPermission): OnboardingSetupStatus =
    if (state.permissions[perm] == true) OnboardingSetupStatus.Completed else OnboardingSetupStatus.Pending

  val batteryStatus =
    if (state.batteryUnrestricted) {
      OnboardingSetupStatus.Completed
    } else {
      OnboardingSetupStatus.NeedsAttention("Set Unrestricted so $vendor doesn't stop recording")
    }

  return OnboardingStep.SetupStep(
    id = STEP_DASH_PERMS,
    eyebrow = "Dashcam · Step 1",
    title = "Permissions & OEM survival",
    subtitle = "Grant camera and background survival right here so recording stays reliable.",
    media = OnboardingMedia.Graphic { ShieldPulseGraphic(it) },
    items =
      listOf(
        OnboardingSetupItem(
          id = "perm_camera",
          title = "Camera",
          subtitle = DashPermission.CAMERA.why,
          actionLabel = "Grant",
          status = permStatus(DashPermission.CAMERA),
          required = true,
          icon = DashIcons.Videocam,
          onAction = actions.onRequestPermissions,
        ),
        OnboardingSetupItem(
          id = "perm_mic",
          title = "Microphone",
          subtitle = DashPermission.MICROPHONE.why,
          actionLabel = "Allow",
          status = permStatus(DashPermission.MICROPHONE),
          icon = DashIcons.Subtitles,
          onAction = actions.onRequestPermissions,
        ),
        OnboardingSetupItem(
          id = "perm_gps",
          title = "Location / GPS",
          subtitle = DashPermission.LOCATION.why,
          actionLabel = "Allow",
          status = permStatus(DashPermission.LOCATION),
          icon = DashIcons.Horizon,
          onAction = actions.onRequestPermissions,
        ),
        OnboardingSetupItem(
          id = "perm_notif",
          title = "Notifications",
          subtitle = DashPermission.NOTIFICATIONS.why,
          actionLabel = "Allow",
          status = permStatus(DashPermission.NOTIFICATIONS),
          icon = DashIcons.Shield,
          onAction = actions.onRequestPermissions,
        ),
        OnboardingSetupItem(
          id = "oem_battery",
          title = "Battery & $vendor survival",
          subtitle = "Keep recording alive through heat, screen-off, and long drives.",
          actionLabel = "Unrestrict",
          status = batteryStatus,
          icon = DashIcons.Tune,
          onAction = actions.onRequestBatteryUnrestricted,
        ),
      ),
  )
}

private fun dashcamPresetStep(): OnboardingStep.ChoiceStep =
  OnboardingStep.ChoiceStep(
    id = STEP_DASH_PRESET,
    eyebrow = "Dashcam · Step 2",
    title = "Loop storage & blackout preset",
    subtitle = "Oldest loop clips rotate automatically while locked events stay protected.",
    media = OnboardingMedia.Graphic { LoopRecordingGraphic(it) },
    options =
      listOf(
        OnboardingOption(
          id = DashcamLoopPreset.Balanced.id,
          title = "1080p Loop + Auto Blackout",
          subtitle = "Balanced 1080p30 video with instant OLED blackout when the car powers on.",
          icon = DashIcons.Videocam,
          badge = "Recommended",
        ),
        OnboardingOption(
          id = DashcamLoopPreset.LongRange.id,
          title = "720p Extended Loop + Auto Blackout",
          subtitle = "Fits more driving hours on older phones with smaller storage.",
          icon = DashIcons.Devices,
        ),
        OnboardingOption(
          id = DashcamLoopPreset.HighDetail.id,
          title = "1080p + Impact Lock (Manual Start)",
          subtitle = "Full 1080p30 with G-sensor locking; enter blackout manually from Home.",
          icon = DashIcons.Lock,
        ),
      ),
  )

private fun dashcamPairStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  val pairStatus =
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
    eyebrow = "Dashcam · Step 3",
    title = "Pair with your Companion",
    subtitle = "Scan your daily phone or PC's QR once. BLE & Wi-Fi reconnect hands-free after.",
    media =
      OnboardingMedia.Video(
        source =
          OnboardingVideoSource(
            uri = "",
            title = "Windshield-to-Companion link",
            subtitle = "P-256 encrypted local Wi-Fi & BLE beacon — zero cloud.",
            durationLabel = "0:12",
          ),
        caption = "End-to-end encrypted local link",
        fallbackGraphic = { DeviceLinkGraphic(it) },
      ),
    items =
      listOf(
        OnboardingSetupItem(
          id = "dash_pair_qr",
          title = "Scan Companion QR / BLE beacon",
          subtitle =
            if (pairStatus is OnboardingSetupStatus.Completed) {
              "Companion phone paired and ready."
            } else {
              "Open DashLink on your daily phone or PC to display a pairing QR."
            },
          actionLabel = "Scan QR",
          status = pairStatus,
          icon = DashIcons.Wifi,
          onAction = actions.onOpenDashScanner,
        ),
        OnboardingSetupItem(
          id = "dash_home_mode",
          title = "Dashcam HOME launcher (optional)",
          subtitle = "Auto-reopen DashLink into blackout recording after a car reboot.",
          actionLabel = if (state.homeLauncherEnabled) "Enabled" else "Enable",
          status =
            if (state.homeLauncherEnabled) OnboardingSetupStatus.Completed
            else OnboardingSetupStatus.Pending,
          icon = DashIcons.Shield,
          onAction = { actions.onToggleHomeMode(!state.homeLauncherEnabled) },
        ),
      ),
  )
}

private fun dashcamReadyStep(
  state: DashLinkOnboardingState,
  answers: OnboardingAnswers,
): OnboardingStep.ReadyStep {
  val grantedCount = state.permissions.values.count { it }
  val preset = DashcamLoopPreset.fromId(answers.selectedOption(STEP_DASH_PRESET))
  val linkText =
    if (state.hasPairedClient || state.dashPairStatus is DashPairStatus.Done) {
      "Companion paired"
    } else {
      "Pair anytime from Home"
    }
  return OnboardingStep.ReadyStep(
    id = STEP_READY,
    eyebrow = "All set",
    title = "Your dashcam is ready",
    subtitle = "Start blackout recording in one tap from your focused Dashcam Home.",
    media = OnboardingMedia.Graphic { SparkFocusGraphic(it) },
    primaryActionLabel = "Open Dashcam Home",
    summaryItems =
      listOf(
        OnboardingSummaryHighlight("Role", "Dashcam (Windshield)", DashIcons.Videocam),
        OnboardingSummaryHighlight("Permissions", "$grantedCount / ${DashPermission.entries.size} granted", DashIcons.Shield),
        OnboardingSummaryHighlight("Preset", preset.label, DashIcons.Tune),
        OnboardingSummaryHighlight("Link", linkText, DashIcons.Wifi),
      ),
  )
}

private fun companionPriorityStep(): OnboardingStep.ChoiceStep =
  OnboardingStep.ChoiceStep(
    id = STEP_COMP_PRIORITY,
    eyebrow = "Companion · Step 1",
    title = "Pick your Home screen focus",
    subtitle = "We'll highlight your #1 action on Home and tuck advanced tools neatly into detail tabs.",
    media =
      OnboardingMedia.Video(
        source =
          OnboardingVideoSource(
            uri = "",
            title = "Live preview & instant offload",
            subtitle = "One hero card on Home, zero clutter.",
            durationLabel = "0:10",
          ),
        caption = "Adapts your Home primary CTA",
        fallbackGraphic = { DeviceLinkGraphic(it) },
      ),
    options =
      listOf(
        OnboardingOption(
          id = CompanionPriority.LiveView.id,
          title = CompanionPriority.LiveView.label,
          subtitle = "Hero button opens live road/cabin feed with 1-tap event locking.",
          icon = DashIcons.Play,
          badge = "Recommended",
        ),
        OnboardingOption(
          id = CompanionPriority.AutoOffload.id,
          title = CompanionPriority.AutoOffload.label,
          subtitle = "Hero button starts SHA-256 verified clip downloads & Immich/WebDAV sync.",
          icon = DashIcons.Download,
        ),
      ),
  )

private fun companionPairStep(
  state: DashLinkOnboardingState,
  actions: DashLinkOnboardingActions,
): OnboardingStep.SetupStep {
  val pairStatus =
    when {
      state.hasPairedDashcam || state.clientPairStatus is ClientPairStatus.Done ->
        OnboardingSetupStatus.Completed
      state.clientPairStatus is ClientPairStatus.ShowingCode ||
        state.clientPairStatus is ClientPairStatus.Handshaking ||
        state.clientPairStatus is ClientPairStatus.ConfirmSas -> OnboardingSetupStatus.InProgress
      state.clientPairStatus is ClientPairStatus.Failed ->
        OnboardingSetupStatus.NeedsAttention(state.clientPairStatus.reason)
      state.clientPairStatus is ClientPairStatus.Expired ->
        OnboardingSetupStatus.NeedsAttention("QR expired — tap Pair to generate a fresh code")
      else -> OnboardingSetupStatus.Pending
    }
  val items = buildList {
    if (state.platform == AppPlatform.Android) {
      add(
        OnboardingSetupItem(
          id = "comp_link_perms",
          title = "BLE & Nearby Wi-Fi access",
          subtitle = "Lets your phone auto-discover the windshield dashcam in the car.",
          actionLabel = "Allow",
          status =
            if (state.permissions[DashPermission.NEARBY] == true) OnboardingSetupStatus.Completed
            else OnboardingSetupStatus.Pending,
          icon = DashIcons.Wifi,
          onAction = actions.onRequestLinkPermissions,
        )
      )
    }
    add(
      OnboardingSetupItem(
        id = "comp_pair_qr",
        title = "Pair Dashcam via QR & LAN/BLE",
        subtitle =
          if (pairStatus is OnboardingSetupStatus.Completed) {
            "Dashcam paired — reconnects automatically."
          } else {
            "Show a secure pairing QR for your windshield phone to scan."
          },
        actionLabel = "Pair now",
        status = pairStatus,
        icon = DashIcons.Devices,
        onAction = actions.onOpenPairQr,
      )
    )
    add(
      OnboardingSetupItem(
        id = "comp_sample",
        title = "Preview with sample dashcams",
        subtitle = "No spare phone handy? Explore live status, clips, and offload with realistic demo data.",
        actionLabel = if (state.sampleActive) "Active" else "Try sample",
        status =
          if (state.sampleActive) OnboardingSetupStatus.Completed else OnboardingSetupStatus.Pending,
        icon = DashIcons.Play,
        onAction = actions.onStartSample,
      )
    )
  }
  return OnboardingStep.SetupStep(
    id = STEP_COMP_PAIR,
    eyebrow = "Companion · Step 2",
    title = "Connect your dashcam",
    subtitle = "Pair over local Wi-Fi Direct, LAN, or BLE right here — or try sample mode first.",
    media = OnboardingMedia.Graphic { PulsingRadarGraphic(it, centerIcon = DashIcons.Wifi) },
    items = items,
  )
}

private fun companionReadyStep(
  state: DashLinkOnboardingState,
  answers: OnboardingAnswers,
): OnboardingStep.ReadyStep {
  val priority = CompanionPriority.fromId(answers.selectedOption(STEP_COMP_PRIORITY))
  val linkText =
    when {
      state.hasPairedDashcam || state.clientPairStatus is ClientPairStatus.Done -> "Dashcam paired"
      state.sampleActive -> "Sample dashcams active"
      else -> "Pair anytime from Home"
    }
  return OnboardingStep.ReadyStep(
    id = STEP_READY,
    eyebrow = "All set",
    title = "Your Companion is ready",
    subtitle = "Replay this setup guide anytime from Settings.",
    media = OnboardingMedia.Graphic { SparkFocusGraphic(it) },
    primaryActionLabel = "Open Companion Home",
    summaryItems =
      listOf(
        OnboardingSummaryHighlight("Role", "Companion Viewer", DashIcons.Phone),
        OnboardingSummaryHighlight("Home focus", priority.label, DashIcons.Play),
        OnboardingSummaryHighlight("Connection", linkText, DashIcons.Wifi),
      ),
  )
}
