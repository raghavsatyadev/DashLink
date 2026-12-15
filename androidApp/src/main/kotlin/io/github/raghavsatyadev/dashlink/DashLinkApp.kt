package io.github.raghavsatyadev.dashlink

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.appkit.diagnostics.AndroidDiagnosticsPlatform
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsConfig
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink

class DashLinkApp : Application() {
  val prefs by lazy { androidPrefs(this) }

  override fun onCreate() {
    super.onCreate()
    // The link keeps its keys in direct-boot storage, so a rebooted, still-locked Dashcam serves too.
    AndroidLink.get(this).follow(prefs.role)
    // Direct Boot safe: credential-encrypted diagnostics storage is only readable after user unlock.
    val userManager = getSystemService(UserManager::class.java)
    if (userManager == null || userManager.isUserUnlocked) {
      initDiagnostics()
    } else {
      val receiver =
        object : BroadcastReceiver() {
          override fun onReceive(context: Context, intent: Intent) {
            runCatching { unregisterReceiver(this) }
            initDiagnostics()
          }
        }
      ContextCompat.registerReceiver(
        this,
        receiver,
        IntentFilter(Intent.ACTION_USER_UNLOCKED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    }
  }

  private fun initDiagnostics() {
    DiagnosticsManager.initialize(
      DiagnosticsConfig("DashLink", BuildConfig.VERSION_NAME, "raghavsatyadev/DashLink"),
      AndroidDiagnosticsPlatform(this),
      promptOnFirstRun = true,
    )
  }
}
