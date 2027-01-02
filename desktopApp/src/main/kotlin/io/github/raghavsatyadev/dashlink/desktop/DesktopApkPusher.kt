package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.dashlink.pairing.LinkController
import io.github.raghavsatyadev.dashlink.update.ApkPushController
import io.github.raghavsatyadev.dashlink.update.ApkPushState
import io.github.raghavsatyadev.dashlink.update.ApkUpdatePusher
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitDialogParent
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import java.awt.KeyboardFocusManager
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

/** Lets the Desktop Client pick a DashLink `.apk` via native FileKit and push it to a Dashcam over LAN. */
class DesktopApkPusher(
  private val link: LinkController,
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ApkPushController {
  private val _state = MutableStateFlow(ApkPushState())
  override val state: StateFlow<ApkPushState> = _state.asStateFlow()

  override fun pickAndPush(dashcamId: String) {
    if (_state.value.busy || dashcamId.isBlank()) return
    scope.launch {
      val picked =
        try {
          pickApkFile()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          DiagnosticsManager.log(LogLevel.WARN, "DesktopApkPusher", "APK file picker failed", e)
          _state.value = ApkPushState(busy = false, message = e.message ?: "Could not open file picker")
          return@launch
        } ?: return@launch
      val name = link.peers.value.firstOrNull { it.id == dashcamId }?.name ?: "Dashcam"
      _state.value = ApkPushState(busy = true, progress = 0f, message = "Sending ${picked.name} to $name…")
      try {
        ApkUpdatePusher.pushFile(link, dashcamId, picked) { pct ->
          _state.value = ApkPushState(busy = true, progress = pct, message = "Sending APK to $name… ${(pct * 100).toInt()}%")
        }
        _state.value = ApkPushState(busy = false, progress = 1f, message = "Update sent and installed on $name")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        DiagnosticsManager.log(LogLevel.WARN, "DesktopApkPusher", "Failed to push APK update", e)
        _state.value = ApkPushState(busy = false, message = e.message ?: "Failed to push APK update")
      }
    }
  }

  private suspend fun pickApkFile(): File? {
    val activeWindow =
      withContext(Dispatchers.Swing) {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
      }
    val dialogSettings =
      FileKitDialogSettings(
        title = "Select DashLink APK",
        parent = activeWindow?.let { FileKitDialogParent.awt(it) },
      )
    return FileKit.openFilePicker(
        type = FileKitType.File(listOf("apk")),
        dialogSettings = dialogSettings,
      )
      ?.file
  }
}
