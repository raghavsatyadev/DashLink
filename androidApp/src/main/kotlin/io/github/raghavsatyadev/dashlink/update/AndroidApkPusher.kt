package io.github.raghavsatyadev.dashlink.update

import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import io.github.raghavsatyadev.dashlink.pairing.LinkController
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lets a `Dev` or `Git` Android Client pick a local DashLink APK and push it to the paired
 * Dashcam over Wi-Fi. Never instantiated in `Prod` builds (`BuildConfig.SELF_UPDATE_ENABLED`).
 */
class AndroidApkPusher(
  private val activity: ComponentActivity,
  private val link: () -> LinkController,
) : ApkPushController {
  private val _state = MutableStateFlow(ApkPushState())
  override val state: StateFlow<ApkPushState> = _state.asStateFlow()

  private val picker =
    activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      if (uri != null) pushUri(uri)
    }

  override fun pickAndPush() {
    if (_state.value.busy) return
    picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
  }

  private fun pushUri(uri: Uri) {
    activity.lifecycleScope.launch {
      _state.value = ApkPushState(busy = true, progress = 0f, message = "Preparing APK…")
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
        _state.value = ApkPushState(busy = true, progress = 0f, message = "Sending APK to Dashcam…")
        ApkUpdatePusher.pushFile(link(), temp, versionCode) { pct ->
          _state.value = ApkPushState(busy = true, progress = pct, message = "Sending APK… ${(pct * 100).toInt()}%")
        }
        _state.value = ApkPushState(busy = false, progress = 1f, message = "Update sent and installed on Dashcam")
      } catch (t: Throwable) {
        _state.value = ApkPushState(busy = false, message = t.message ?: "Failed to push APK update")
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
}
