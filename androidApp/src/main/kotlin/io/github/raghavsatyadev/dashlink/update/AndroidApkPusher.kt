package io.github.raghavsatyadev.dashlink.update

import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.dashlink.pairing.LinkController
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lets a `Dev` or `Git` Android Client pick a local DashLink APK and push it to the specific
 * Dashcam for which the picker was opened, surviving process death via [SavedStateRegistry].
 * Never instantiated in `Prod` builds (`BuildConfig.SELF_UPDATE_ENABLED`).
 */
class AndroidApkPusher(
  private val activity: ComponentActivity,
  private val link: () -> LinkController,
) : ApkPushController {
  private val _state = MutableStateFlow(ApkPushState())
  override val state: StateFlow<ApkPushState> = _state.asStateFlow()

  private var pendingDashcamId: String? = null

  private val picker =
    activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      val targetId = pendingDashcamId ?: restorePendingId()
      pendingDashcamId = null
      if (uri != null && !targetId.isNullOrBlank()) pushUri(targetId, uri)
    }

  init {
    val registry = activity.savedStateRegistry
    registry.registerSavedStateProvider(SAVED_STATE_KEY) {
      Bundle().apply { putString(KEY_PENDING_DASHCAM_ID, pendingDashcamId) }
    }
    activity.lifecycle.addObserver(
      object : LifecycleEventObserver {
        override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
          if (event == Lifecycle.Event.ON_CREATE) {
            source.lifecycle.removeObserver(this)
            if (pendingDashcamId == null) pendingDashcamId = restorePendingId()
          }
        }
      }
    )
  }

  private fun restorePendingId(): String? {
    val registry = activity.savedStateRegistry
    if (!registry.isRestored) return null
    return registry.consumeRestoredStateForKey(SAVED_STATE_KEY)?.getString(KEY_PENDING_DASHCAM_ID)
  }

  override fun pickAndPush(dashcamId: String) {
    if (_state.value.busy || dashcamId.isBlank()) return
    pendingDashcamId = dashcamId
    picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
  }

  private fun pushUri(dashcamId: String, uri: Uri) {
    activity.lifecycleScope.launch {
      val name = link().peers.value.firstOrNull { it.id == dashcamId }?.name ?: "Dashcam"
      _state.value = ApkPushState(busy = true, progress = 0f, message = "Preparing APK for $name…")
      val temp = File(activity.cacheDir, "client-push-update.apk")
      try {
        val copied =
          withContext(Dispatchers.IO) {
            activity.contentResolver.openInputStream(uri)?.use { input ->
              FileOutputStream(temp).use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                  val n = input.read(buf)
                  if (n < 0) break
                  total += n
                  require(total <= PendingUpdateManager.MAX_APK_BYTES) { "Selected APK exceeds 256 MB limit" }
                  out.write(buf, 0, n)
                }
              }
              true
            } ?: false
          }
        if (!copied || temp.length() <= 0L) {
          _state.value = ApkPushState(busy = false, message = "Could not read selected APK")
          return@launch
        }
        val versionCode = readVersionCode(temp)
        _state.value = ApkPushState(busy = true, progress = 0f, message = "Sending APK to $name…")
        ApkUpdatePusher.pushFile(link(), dashcamId, temp, versionCode) { pct ->
          _state.value = ApkPushState(busy = true, progress = pct, message = "Sending APK to $name… ${(pct * 100).toInt()}%")
        }
        _state.value = ApkPushState(busy = false, progress = 1f, message = "Update sent and installed on $name")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        DiagnosticsManager.log(LogLevel.WARN, "AndroidApkPusher", "Failed to push APK update", e)
        _state.value = ApkPushState(busy = false, message = e.message ?: "Failed to push APK update")
      } finally {
        temp.delete()
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun readVersionCode(apk: File): Long {
    val info =
      runCatching {
          val pm = activity.packageManager
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(0))
          } else {
            pm.getPackageArchiveInfo(apk.absolutePath, 0)
          }
        }
        .getOrNull()
    return info?.longVersionCode ?: 1L
  }

  private companion object {
    const val SAVED_STATE_KEY = "dashlink.apk_pusher"
    const val KEY_PENDING_DASHCAM_ID = "pending_dashcam_id"
  }
}
