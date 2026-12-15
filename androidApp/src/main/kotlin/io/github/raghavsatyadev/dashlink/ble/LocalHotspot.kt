package io.github.raghavsatyadev.dashlink.ble

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.raghavsatyadev.dashlink.link.ClientLink
import io.github.raghavsatyadev.dashlink.link.ClientSession
import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.HotspotResult
import io.github.raghavsatyadev.dashlink.link.LinkEscalation
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.RequestHotspotPayload
import io.github.raghavsatyadev.dashlink.link.TransportAttempt
import io.github.raghavsatyadev.dashlink.link.TransportCaps
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.localLanAddresses
import io.github.raghavsatyadev.dashlink.link.toCbor
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Dashcam side: starts an Android LocalOnlyHotspot on request (over BLE) and returns its
 * credentials plus the LAN server's port. The reservation is held until [stop] or [IDLE_MS].
 */
@SuppressLint("MissingPermission")
class DashcamHotspotHost(context: Context, private val port: () -> Int?) {
  private val app = context.applicationContext
  private val wifi = app.getSystemService(WifiManager::class.java)
  private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
  private var current: HotspotResult? = null
  private val handler = Handler(Looper.getMainLooper())
  private val startLock = Mutex()
  private val release = Runnable { stop() }

  suspend fun start(req: RequestHotspotPayload): HotspotResult = startLock.withLock {
    if (!LinkEscalation.hotspotAllowed(TransportCaps(clientWifiIdle = req.clientWifiIdle, staConcurrency = req.staConcurrency))) {
      throw LinkException("Client Wi-Fi is busy")
    }
    val p = port() ?: throw LinkException("Dashcam server not running")
    current?.let { return@withLock it.withPort(p).also { touch() } }
    val result = CompletableDeferred<WifiManager.LocalOnlyHotspotReservation>()
    wifi.startLocalOnlyHotspot(
      object : WifiManager.LocalOnlyHotspotCallback() {
        override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
          if (!result.complete(r)) r.close()
        }

        override fun onStopped() {
          reservation = null
          current = null
        }

        override fun onFailed(reason: Int) {
          result.completeExceptionally(LinkException("Hotspot failed ($reason)"))
        }
      },
      handler,
    )
    val r =
      try {
        withTimeout(START_MS) { result.await() }
      } catch (t: Throwable) {
        result.cancel()
        if (result.isCompleted && !result.isCancelled) runCatching { result.getCompleted().close() }
        throw t
      }
    reservation = r
    val (ssid, pass) = credentials(r)
    val host = hotspotAddress() ?: ""
    touch()
    HotspotResult(ssid, pass, host, p).also { current = it }
  }

  fun stop() {
    handler.removeCallbacks(release)
    runCatching { reservation?.close() }
    reservation = null
    current = null
  }

  private fun touch() {
    handler.removeCallbacks(release)
    handler.postDelayed(release, IDLE_MS)
  }

  private fun HotspotResult.withPort(p: Int) = HotspotResult(ssid, passphrase, host, p)

  @Suppress("DEPRECATION")
  private fun credentials(r: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val c = r.softApConfiguration
      val ssid =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) c.wifiSsid?.toString()?.trim('"') else c.ssid
      (ssid ?: "") to (c.passphrase ?: "")
    } else {
      val c = r.wifiConfiguration
      (c?.SSID?.trim('"') ?: "") to (c?.preSharedKey?.trim('"') ?: "")
    }

  /** The soft-AP interface address (best effort; the Client falls back to its gateway). */
  private fun hotspotAddress(): String? =
    runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
          .filter { it.isUp && (it.name.startsWith("swlan") || it.name.startsWith("ap") || it.name.startsWith("wlan1")) }
          .flatMap { it.inetAddresses.toList() }
          .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
          ?.hostAddress
      }
      .getOrNull() ?: localLanAddresses().firstOrNull { it.startsWith("192.168.") }

  private companion object {
    const val START_MS = 15_000L
    const val IDLE_MS = 10 * 60_000L
  }
}

/**
 * Client side, last escalation stage: over a BLE session ask the Dashcam to open a LocalOnlyHotspot,
 * join it with a [WifiNetworkSpecifier] (Android shows a one-tap approval), bind the app to it and
 * reconnect over LAN for full-speed transfers. Skipped unless [LinkEscalation.hotspotAllowed].
 */
class ClientHotspotAttempt(
  context: Context,
  private val ble: TransportAttempt,
  private val caps: () -> TransportCaps,
) : TransportAttempt {
  private val app = context.applicationContext
  private val cm = app.getSystemService(ConnectivityManager::class.java)

  override suspend fun attempt(dashcam: PeerRecord, link: ClientLink, scope: CoroutineScope): ClientSession? {
    val c = caps()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !LinkEscalation.hotspotAllowed(c)) return null
    val bleSession = ble.attempt(dashcam, link, scope) ?: return null
    val creds =
      try {
        bleSession.command(CommandType.RequestHotspot, RequestHotspotPayload(c.clientWifiIdle, c.staConcurrency).toCbor())
          .fromCbor<HotspotResult>()
      } finally {
        // One GATT connection at a time; the LAN session replaces BLE.
        runCatching { bleSession.close() }
      }
    val (network, callback) = join(creds) ?: return null
    return try {
      cm.bindProcessToNetwork(network)
      val host = creds.host.ifBlank { gateway(network) } ?: throw LinkException("No hotspot address")
      val session = link.connectLan(dashcam, "$host:${creds.port}", scope)
      scope.launch {
        session.peer.closed.await()
        release(callback)
      }
      session
    } catch (_: Throwable) {
      release(callback)
      null
    }
  }

  private suspend fun join(creds: HotspotResult): Pair<Network, ConnectivityManager.NetworkCallback>? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val spec = WifiNetworkSpecifier.Builder().setSsid(creds.ssid).setWpa2Passphrase(creds.passphrase).build()
    val request =
      NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .setNetworkSpecifier(spec)
        .build()
    val available = CompletableDeferred<Network>()
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          available.complete(network)
        }

        override fun onUnavailable() {
          available.completeExceptionally(LinkException("Hotspot not joined"))
        }
      }
    cm.requestNetwork(request, callback, JOIN_MS.toInt())
    val network =
      try {
        withTimeoutOrNull(JOIN_MS + 2_000) {
          try {
            available.await()
          } catch (e: CancellationException) {
            throw e
          } catch (_: Throwable) {
            null
          }
        }
      } catch (e: CancellationException) {
        release(callback)
        throw e
      }
    if (network == null) {
      release(callback)
      return null
    }
    return network to callback
  }

  private fun gateway(network: Network): String? =
    cm.getLinkProperties(network)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway != null }?.gateway?.hostAddress

  private fun release(callback: ConnectivityManager.NetworkCallback) {
    runCatching { cm.bindProcessToNetwork(null) }
    runCatching { cm.unregisterNetworkCallback(callback) }
  }

  private companion object {
    const val JOIN_MS = 45_000L
  }
}
