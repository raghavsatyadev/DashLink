package io.github.raghavsatyadev.dashlink.survival

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * "Default HOME" mode: the `DashHomeLauncher` activity-alias (disabled in the manifest) makes
 * DashLink a launcher, so a reboot or an accidental Home press lands back on the dashcam.
 */
object HomeLauncherToggle {
  /** Class name is namespace-based, so it is the same for every flavor's applicationId. */
  private const val ALIAS = "io.github.raghavsatyadev.dashlink.DashHomeLauncher"
  private const val DASHLINK_PKG_PREFIX = "io.github.raghavsatyadev.dashlink"

  private fun component(context: Context) = ComponentName(context.packageName, ALIAS)

  fun isEnabled(context: Context): Boolean =
    context.packageManager.getComponentEnabledSetting(component(context)) ==
      PackageManager.COMPONENT_ENABLED_STATE_ENABLED

  fun setEnabled(context: Context, enabled: Boolean) {
    val state =
      if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    context.packageManager.setComponentEnabledSetting(component(context), state, PackageManager.DONT_KILL_APP)
  }

  private fun homeIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

  /** True only while DashLink is the system's current default HOME app (not just an enabled alias). */
  fun isDefaultHome(context: Context): Boolean {
    val resolved = context.packageManager.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == context.packageName
  }

  /**
   * Returns straight to the phone's normal launcher. Android 10+ (MIUI, Pixel, One UI) blocks
   * launching a non-default launcher while another app holds ROLE_HOME, so when DashLink itself is
   * the default home app we disable its HOME alias first (handing ROLE_HOME back to the system
   * launcher) and then fire CATEGORY_HOME.
   */
  fun openDefaultLauncher(context: Context) {
    if (isDefaultHome(context)) {
      setEnabled(context, false)
    }
    val resolvedPkg =
      context.packageManager
        .resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo
        ?.packageName
    if (resolvedPkg != null && resolvedPkg.startsWith(DASHLINK_PKG_PREFIX)) {
      // Another DashLink flavor still holds ROLE_HOME: open the system picker instead of bouncing into it.
      openHomeSettings(context)
      return
    }
    val launch =
      homeIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    try {
      context.startActivity(launch)
    } catch (_: Exception) {
      openHomeSettings(context)
    }
  }

  /** Opens the system "Default home app" picker so the user can make DashLink the launcher. */
  fun openHomeSettings(context: Context) {
    val intent = Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
      context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
      context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
  }

  /**
   * A PIN/pattern/password is set. Credential-encrypted storage then stays locked after a reboot
   * until the first unlock, so the dashcam only starts recording after that unlock.
   */
  fun isDeviceSecure(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
}
