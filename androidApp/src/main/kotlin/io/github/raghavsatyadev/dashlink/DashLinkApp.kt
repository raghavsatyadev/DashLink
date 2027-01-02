package io.github.raghavsatyadev.dashlink

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.UserManager
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.appkit.diagnostics.AndroidDiagnosticsPlatform
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsConfig
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.updater.AppUpdates
import io.github.raghavsatyadev.dashlink.editor.YuNetFaceDetector
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.update.createAppUpdates
import java.lang.ref.WeakReference

class DashLinkApp : Application() {
  val prefs by lazy { androidPrefs(this) }
  /** One per process: it owns the downloaded face detection files. */
  val faceDetector by lazy { YuNetFaceDetector(this) }

  private var activeActivityRef: WeakReference<Activity>? = null
  val appUpdates: AppUpdates by lazy {
    createAppUpdates(this) { activeActivityRef?.get() }
  }

  override fun onCreate() {
    super.onCreate()
    // The link keeps its keys in direct-boot storage, so a rebooted, still-locked Dashcam serves too.
    val androidLink = AndroidLink.get(this)
    androidLink.follow(prefs.role)
    androidLink.controller.setForeground(false)
    registerActivityLifecycleCallbacks(
      object : ActivityLifecycleCallbacks {
        private var started = 0

        override fun onActivityStarted(activity: Activity) {
          activeActivityRef = WeakReference(activity)
          if (++started == 1) androidLink.controller.setForeground(true)
        }

        override fun onActivityResumed(a: Activity) {
          activeActivityRef = WeakReference(a)
        }

        override fun onActivityStopped(activity: Activity) {
          if (activeActivityRef?.get() === activity) activeActivityRef = null
          started = (started - 1).coerceAtLeast(0)
          if (started == 0) androidLink.controller.setForeground(false)
        }

        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
      }
    )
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
