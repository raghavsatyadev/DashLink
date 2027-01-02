package io.github.raghavsatyadev.dashlink.nav

import kotlinx.serialization.Serializable

/** Shared marker for all type-safe DashLink navigation routes across Android and Desktop. */
sealed interface AppRoute

// ---- Shared ------------------------------------------------------------------------------------

/** Adaptive branching onboarding journey (role, prerequisites and pairing). */
@Serializable data object Onboarding : AppRoute

@Serializable data object Settings : AppRoute

@Serializable data object Diagnostics : AppRoute

@Serializable data object About : AppRoute

// ---- Dashcam (old phone on the windshield) ------------------------------------------------------

/** Battery optimisation, autostart and OEM killers (MIUI, One UI, ColorOS) checklist. */
@Serializable data object DashOemSurvival : AppRoute

@Serializable data object DashScanPair : AppRoute

/** Short authentication string both phones show (and the dashcam reads aloud). */
@Serializable data class DashConfirmCode(val sas: String, val wasRecording: Boolean = false) : AppRoute

@Serializable data object DashReady : AppRoute

/** Focused Dashcam Home: recording status + one prominent Start Driving / Blackout CTA. */
@Serializable data object DashcamHome : AppRoute

/** Root while recording: true black, a drifting REC dot, tap wakes a HUD for 10 s. */
@Serializable data object Blackout : AppRoute

@Serializable data object DashStatusOverlay : AppRoute

/** Blind re-pair after Volume-Down 10 s, or a lost Companion key. */
@Serializable data object DashRepair : AppRoute

// ---- Companion (phone or PC) --------------------------------------------------------------------

@Serializable data object ShowPairQr : AppRoute

@Serializable data object PairWaiting : AppRoute

@Serializable data class PairConfirmCode(val sas: String) : AppRoute

/** Remote horizon-grid framing for the mounted (screen-blind) dashcam. */
@Serializable data class MountAlignment(val dashcamId: String) : AppRoute

/** Companion root: paired dashcams. */
@Serializable data object Home : AppRoute

@Serializable data class DashcamDetail(val dashcamId: String, val tab: DetailTab = DetailTab.Overview) : AppRoute

@Serializable data class LiveView(val dashcamId: String, val cam: CameraLens = CameraLens.Front) : AppRoute

@Serializable data class ClipPlayer(val dashcamId: String, val segmentId: String) : AppRoute

/** Non-destructive editor: every edit is saved as a new copy, originals stay untouched. */
@Serializable data class ClipEditor(val dashcamId: String, val segmentId: String) : AppRoute

@Serializable data class OffloadQueue(val dashcamId: String) : AppRoute

@Serializable data class MotionZoneEditor(val dashcamId: String) : AppRoute

@Serializable
data class RemoteSettings(val dashcamId: String, val section: SettingsSection = SettingsSection.Recording) : AppRoute

@Serializable data class PairedDevices(val dashcamId: String) : AppRoute

/** Adds another Companion to an already-paired dashcam (owner-signed EnrollPeer). */
@Serializable data class EnrollCompanion(val dashcamId: String) : AppRoute

// ---- Arguments ----------------------------------------------------------------------------------

@Serializable
enum class DetailTab(val label: String) {
  Overview("Overview"),
  Clips("Clips"),
  Events("Events"),
}

@Serializable
enum class CameraLens(val label: String) {
  Front("Front"),
  Cabin("Cabin"),
}

@Serializable
enum class SettingsSection(val label: String) {
  Recording("Recording"),
  Motion("Motion & G-sensor"),
  Parking("Parking"),
  Night("Night mode"),
  Telemetry("Telemetry & plate"),
  Voice("Voice cues"),
}
