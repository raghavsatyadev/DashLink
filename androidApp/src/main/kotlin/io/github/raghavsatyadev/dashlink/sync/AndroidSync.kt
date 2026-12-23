package io.github.raghavsatyadev.dashlink.sync

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.core.content.edit
import io.github.raghavsatyadev.appkit.crypto.SecretStores
import io.github.raghavsatyadev.dashlink.offload.AndroidOffload
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink

/**
 * Android Client optional self-hosted sync (Immich / WebDAV). API keys/tokens live strictly in
 * Android Keystore-backed [SecretStores], and auto-sync waits for home Wi-Fi + charging when enabled.
 */
object AndroidSync {
  private const val PREFS = "dashlink_sync"
  @Volatile private var instance: SelfHostedSyncEngine? = null

  fun get(context: Context): SelfHostedSyncEngine =
    instance
      ?: synchronized(this) {
        instance
          ?: create(context.applicationContext).also { instance = it }
      }

  private fun create(app: Context): SelfHostedSyncEngine {
    val link = AndroidLink.get(app)
    val offload = AndroidOffload.get(app)
    val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val store =
      object : SyncPrefsStore {
        override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default

        override fun putString(key: String, value: String) = prefs.edit { putString(key, value) }

        override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

        override fun putBoolean(key: String, value: Boolean) = prefs.edit { putBoolean(key, value) }
      }
    val engine =
      SelfHostedSyncEngine(
        library = { offload.library() },
        secrets = SecretStores.forAndroid(app, directBoot = false),
        settings = store,
        scope = link.scope,
        deviceId = { "dashlink-android-${link.controller.myDeviceId.take(12)}" },
        isWifiAndCharging = { onWifi(app) && isCharging(app) },
      )
    engine.watchOffloadHub(offload.states)
    return engine
  }

  private fun onWifi(app: Context): Boolean {
    val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
  }

  private fun isCharging(app: Context): Boolean {
    val bm = app.getSystemService(BatteryManager::class.java)
    if (bm != null && bm.isCharging) return true
    val sticky = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
    val plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    return plugged != 0
  }
}
