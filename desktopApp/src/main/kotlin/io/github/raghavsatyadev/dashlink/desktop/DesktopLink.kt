package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.appkit.crypto.SecretStores
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.appkit.lan.JvmMdnsProbe
import io.github.raghavsatyadev.dashlink.pairing.DashLinkController
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The PC is always a Client: LAN only (mDNS probe + remembered addresses), no BLE or hotspot.
 * Keys live in DPAPI (Windows) / Keychain (macOS) under [dataDir].
 */
fun desktopLink(dataDir: File, dev: Boolean): DashLinkController {
  val secrets = SecretStores.forThisComputer(File(dataDir, "keys").toPath(), if (dev) "DashLink-dev" else "DashLink")
  return DashLinkController(
    secrets = secrets,
    scope =
      CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
          CoroutineExceptionHandler { _, t ->
            DiagnosticsManager.log(LogLevel.ERROR, "DesktopLink", "DashLink link task failed", t)
          },
      ),
    clock = System::currentTimeMillis,
    deviceName = ::hostName,
    discovery = JvmMdnsProbe(listOf("_dashlink._tcp")).asDiscovery(),
  )
}

private fun hostName(): String =
  System.getenv("COMPUTERNAME")
    ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
    ?: "This PC"
