package io.github.raghavsatyadev.dashlink.nav

import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

// ---- Shared ------------------------------------------------------------------------------------

/** Adaptive branching onboarding journey (role, prerequisites, pairing, and Home focus). */
@Serializable data object Onboarding : NavKey

/** Android first run: this phone becomes a Dashcam or a Companion. Desktop never shows it. */
@Serializable data object RoleSelect : NavKey

@Serializable data object Settings : NavKey

@Serializable data object Diagnostics : NavKey

@Serializable data object About : NavKey

// ---- Dashcam (old phone on the windshield) ------------------------------------------------------

@Serializable data object DashWelcome : NavKey

@Serializable data object DashPermissions : NavKey

/** Battery optimisation, autostart and OEM killers (MIUI, One UI, ColorOS). */
@Serializable data object DashOemSurvival : NavKey

/** Optional: make DashLink the default HOME app so it survives reboots and car power cuts. */
@Serializable data object DashHomeMode : NavKey

/** Wi-Fi networks the dashcam may join (car hotspot, home Wi-Fi). */
@Serializable data object DashNetworks : NavKey

@Serializable data object DashScanPair : NavKey

/** Short authentication string both phones show (and the dashcam reads aloud). */
@Serializable data class DashConfirmCode(val sas: String) : NavKey

@Serializable data object DashReady : NavKey

/** Focused Dashcam Home: recording status + one prominent Start Driving / Blackout CTA. */
@Serializable data object DashcamHome : NavKey

/** Root while recording: true black, a drifting REC dot, tap wakes a HUD for 10 s. */
@Serializable data object Blackout : NavKey

@Serializable data object DashStatusOverlay : NavKey

/** Blind re-pair after Volume-Down 10 s, or a lost Companion key. */
@Serializable data object DashRepair : NavKey

// ---- Companion (phone or PC) --------------------------------------------------------------------

@Serializable data object CompanionWelcome : NavKey

@Serializable data object ShowPairQr : NavKey

@Serializable data object PairWaiting : NavKey

@Serializable data class PairConfirmCode(val sas: String) : NavKey

@Serializable data object SendNetworks : NavKey

/** Remote horizon-grid framing for the mounted (screen-blind) dashcam. */
@Serializable data class MountAlignment(val dashcamId: String) : NavKey

/** Companion root: paired dashcams. */
@Serializable data object Home : NavKey

@Serializable data class DashcamDetail(val dashcamId: String, val tab: DetailTab = DetailTab.Overview) : NavKey

@Serializable data class LiveView(val dashcamId: String, val cam: CameraLens = CameraLens.Front) : NavKey

@Serializable data class ClipPlayer(val dashcamId: String, val segmentId: String) : NavKey

/** Non-destructive editor: every edit is saved as a new copy, originals stay untouched. */
@Serializable data class ClipEditor(val dashcamId: String, val segmentId: String) : NavKey

@Serializable data class OffloadQueue(val dashcamId: String) : NavKey

@Serializable data class MotionZoneEditor(val dashcamId: String) : NavKey

@Serializable
data class RemoteSettings(val dashcamId: String, val section: SettingsSection = SettingsSection.Recording) : NavKey

@Serializable data class PairedDevices(val dashcamId: String) : NavKey

/** Adds another Companion to an already-paired dashcam (owner-signed EnrollPeer). */
@Serializable data class EnrollCompanion(val dashcamId: String) : NavKey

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

/** Saves the back stack on every platform: Nav3 needs each [NavKey] registered. */
val NavConfig = SavedStateConfiguration {
  serializersModule = SerializersModule {
    polymorphic(NavKey::class) {
      subclass(Onboarding::class, Onboarding.serializer())
      subclass(RoleSelect::class, RoleSelect.serializer())
      subclass(Settings::class, Settings.serializer())
      subclass(Diagnostics::class, Diagnostics.serializer())
      subclass(About::class, About.serializer())
      subclass(DashWelcome::class, DashWelcome.serializer())
      subclass(DashPermissions::class, DashPermissions.serializer())
      subclass(DashOemSurvival::class, DashOemSurvival.serializer())
      subclass(DashHomeMode::class, DashHomeMode.serializer())
      subclass(DashNetworks::class, DashNetworks.serializer())
      subclass(DashScanPair::class, DashScanPair.serializer())
      subclass(DashConfirmCode::class, DashConfirmCode.serializer())
      subclass(DashReady::class, DashReady.serializer())
      subclass(DashcamHome::class, DashcamHome.serializer())
      subclass(Blackout::class, Blackout.serializer())
      subclass(DashStatusOverlay::class, DashStatusOverlay.serializer())
      subclass(DashRepair::class, DashRepair.serializer())
      subclass(CompanionWelcome::class, CompanionWelcome.serializer())
      subclass(ShowPairQr::class, ShowPairQr.serializer())
      subclass(PairWaiting::class, PairWaiting.serializer())
      subclass(PairConfirmCode::class, PairConfirmCode.serializer())
      subclass(SendNetworks::class, SendNetworks.serializer())
      subclass(MountAlignment::class, MountAlignment.serializer())
      subclass(Home::class, Home.serializer())
      subclass(DashcamDetail::class, DashcamDetail.serializer())
      subclass(LiveView::class, LiveView.serializer())
      subclass(ClipPlayer::class, ClipPlayer.serializer())
      subclass(ClipEditor::class, ClipEditor.serializer())
      subclass(OffloadQueue::class, OffloadQueue.serializer())
      subclass(MotionZoneEditor::class, MotionZoneEditor.serializer())
      subclass(RemoteSettings::class, RemoteSettings.serializer())
      subclass(PairedDevices::class, PairedDevices.serializer())
      subclass(EnrollCompanion::class, EnrollCompanion.serializer())
    }
  }
}
