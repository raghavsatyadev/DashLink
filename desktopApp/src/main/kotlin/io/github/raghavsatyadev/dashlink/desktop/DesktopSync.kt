package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.appkit.crypto.SecretStores
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.dashlink.offload.OffloadHub
import io.github.raghavsatyadev.dashlink.pairing.DashLinkController
import io.github.raghavsatyadev.dashlink.sync.SelfHostedSyncEngine
import io.github.raghavsatyadev.dashlink.sync.SyncPrefsStore
import java.io.File
import java.util.prefs.Preferences
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Desktop Client optional self-hosted sync (Immich / WebDAV). Credentials live in DPAPI / Keychain
 * via [SecretStores.forThisComputer], never in Preferences.
 */
fun desktopSync(
  dataDir: File,
  dev: Boolean,
  link: DashLinkController,
  offload: OffloadHub,
): SelfHostedSyncEngine {
  val secrets = SecretStores.forThisComputer(File(dataDir, "sync-keys").toPath(), if (dev) "DashLink-sync-dev" else "DashLink-sync")
  val prefs = Preferences.userRoot().node(if (dev) "dashlink-dev/sync" else "dashlink/sync")
  val store =
    object : SyncPrefsStore {
      override fun getString(key: String, default: String): String = prefs.get(key, default)

      override fun putString(key: String, value: String) = prefs.put(key, value)

      override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

      override fun putBoolean(key: String, value: Boolean) = prefs.putBoolean(key, value)
    }
  val scope =
    CoroutineScope(
      SupervisorJob() + Dispatchers.IO +
        CoroutineExceptionHandler { _, t ->
          DiagnosticsManager.log(LogLevel.ERROR, "DesktopSync", "DashLink sync task failed", t)
        },
    )
  val engine =
    SelfHostedSyncEngine(
      library = { offload.library() },
      secrets = secrets,
      settings = store,
      scope = scope,
      deviceId = { "dashlink-desktop-${link.myDeviceId.take(12)}" },
      isWifiAndCharging = { true },
    )
  engine.watchOffloadHub(offload.states)
  return engine
}
