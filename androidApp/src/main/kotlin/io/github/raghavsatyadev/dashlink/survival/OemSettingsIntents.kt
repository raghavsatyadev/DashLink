package io.github.raghavsatyadev.dashlink.survival

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Best-effort deep links for Android battery optimization and OEM autostart / background-app
 * managers. Every intent is resolved and wrapped in [runCatching] before launching, falling back
 * to DashLink's system App Info page if the OEM moved or removed the activity.
 */
object OemSettingsIntents {

  /** True when Android is not restricting DashLink with Doze / App Standby battery optimization. */
  fun isBatteryUnrestricted(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java) ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
  }

  /**
   * Opens Android's 1-tap "Let app always run in background?" dialog, falling back to the system
   * battery-optimization list and then DashLink's App Info page.
   */
  @SuppressLint("BatteryLife")
  fun requestBatteryUnrestricted(context: Context) {
    val direct =
      Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        .setData(Uri.fromParts("package", context.packageName, null))
    if (tryStart(context, direct)) return
    val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    if (tryStart(context, list)) return
    openAppInfo(context)
  }

  /**
   * Tries known OEM Autostart / Background-launch settings screens for Xiaomi/HyperOS/MIUI,
   * OPPO/Realme ColorOS, OnePlus OxygenOS, Vivo/iQOO Funtouch/OriginOS, Samsung One UI, and
   * Huawei/Honor. Falls back to DashLink's App Info page when none resolves.
   */
  fun openOemAutostartOrAppInfo(context: Context) {
    val pkg = context.packageName
    val candidates =
      listOf(
        // Xiaomi / Redmi / POCO (MIUI & HyperOS)
        component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
        // OPPO / Realme (ColorOS / Realme UI)
        component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        component("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
        component("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        // OnePlus (OxygenOS — older + ColorOS-based)
        component("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
        component("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
        // Vivo / iQOO (Funtouch OS / OriginOS)
        component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        // Samsung One UI (Device Care → Battery)
        component("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        component("com.samsung.android.sm_cn", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        // Huawei / Honor
        component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        // Asus
        component("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"),
        // Generic App Info fallback with package URI
        appInfoIntent(pkg),
      )
    for (intent in candidates) {
      if (tryStart(context, intent)) return
    }
    openAppInfo(context)
  }

  fun openAppInfo(context: Context) {
    tryStart(context, appInfoIntent(context.packageName))
  }

  /** Human-friendly vendor string combining manufacturer and brand (so POCO, Redmi, iQOO, Realme show accurately). */
  fun detectedVendorLabel(): String {
    val mfg = Build.MANUFACTURER.orEmpty().trim()
    val brand = Build.BRAND.orEmpty().trim()
    val mfgTitle = mfg.replaceFirstChar { it.uppercase() }
    val brandTitle = brand.replaceFirstChar { it.uppercase() }
    return when {
      mfg.isBlank() && brand.isBlank() -> "Android"
      brand.isBlank() || brand.equals(mfg, ignoreCase = true) -> mfgTitle
      else -> "$mfgTitle ($brandTitle)"
    }
  }

  private fun appInfoIntent(pkg: String): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))

  private fun component(pkg: String, cls: String): Intent = Intent().setComponent(ComponentName(pkg, cls))

  private fun tryStart(context: Context, intent: Intent): Boolean {
    val pm = context.packageManager
    val resolved =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
      } else {
        @Suppress("DEPRECATION")
        pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
      }
    if (resolved == null || !resolved.activityInfo.exported) return false
    return runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
      }
      .getOrDefault(false)
  }
}
