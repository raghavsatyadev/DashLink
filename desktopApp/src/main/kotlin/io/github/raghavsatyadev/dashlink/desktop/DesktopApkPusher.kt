package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.dashlink.pairing.LinkController
import io.github.raghavsatyadev.dashlink.update.ApkPushController
import io.github.raghavsatyadev.dashlink.update.ApkPushState
import io.github.raghavsatyadev.dashlink.update.ApkUpdatePusher
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.SwingUtilities
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** Lets the Desktop Client pick a DashLink `.apk` and push it to a specific Dashcam over LAN. */
class DesktopApkPusher(
  private val link: LinkController,
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ApkPushController {
  private val _state = MutableStateFlow(ApkPushState())
  override val state: StateFlow<ApkPushState> = _state.asStateFlow()

  override fun pickAndPush(dashcamId: String) {
    if (_state.value.busy || dashcamId.isBlank()) return
    scope.launch {
      val picked = pickApkFile() ?: return@launch
      val name = link.peers.value.firstOrNull { it.id == dashcamId }?.name ?: "Dashcam"
      _state.value = ApkPushState(busy = true, progress = 0f, message = "Sending ${picked.name} to $name…")
      try {
        ApkUpdatePusher.pushFile(link, dashcamId, picked) { pct ->
          _state.value = ApkPushState(busy = true, progress = pct, message = "Sending APK to $name… ${(pct * 100).toInt()}%")
        }
        _state.value = ApkPushState(busy = false, progress = 1f, message = "Update sent and installed on $name")
      } catch (t: Throwable) {
        _state.value = ApkPushState(busy = false, message = t.message ?: "Failed to push APK update")
      }
    }
  }

  private suspend fun pickApkFile(): File? =
    suspendCancellableCoroutine { cont ->
      SwingUtilities.invokeLater {
        val dialog =
          FileDialog(null as Frame?, "Select DashLink APK", FileDialog.LOAD).apply {
            setFilenameFilter { _, name -> name.endsWith(".apk", ignoreCase = true) }
            isVisible = true
          }
        val file = if (dialog.directory != null && dialog.file != null) File(dialog.directory, dialog.file) else null
        dialog.dispose()
        if (cont.isActive) cont.resume(file)
      }
    }
}
