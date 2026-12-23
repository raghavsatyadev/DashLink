package io.github.raghavsatyadev.dashlink.pairing

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.speech.tts.TextToSpeech
import io.github.raghavsatyadev.appkit.crypto.SecretStores
import io.github.raghavsatyadev.appkit.lan.LocalNetworkAccess
import io.github.raghavsatyadev.appkit.lan.NsdDiscovery
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.ble.BlePermissions
import io.github.raghavsatyadev.dashlink.ble.ClientBleAttempt
import io.github.raghavsatyadev.dashlink.ble.ClientHotspotAttempt
import io.github.raghavsatyadev.dashlink.ble.DashcamBleHost
import io.github.raghavsatyadev.dashlink.ble.DashcamHotspotHost
import io.github.raghavsatyadev.dashlink.link.LivePreviewHub
import io.github.raghavsatyadev.dashlink.link.MdnsTag
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.link.TransportCaps
import io.github.raghavsatyadev.dashlink.server.DashcamCommands
import io.github.raghavsatyadev.dashlink.server.DashcamLinkServer
import io.github.raghavsatyadev.dashlink.server.SegmentSource
import io.github.raghavsatyadev.dashlink.service.AndroidDashcamController
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.service.DashcamRuntime
import io.github.raghavsatyadev.dashlink.service.DashcamService
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.recording.DashcamState
import io.github.raghavsatyadev.dashlink.update.PendingUpdateManager
import io.github.raghavsatyadev.dashlink.update.platformUpdateInstaller
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide secure link. A Dashcam runs the LAN server, mDNS announcer and BLE host; a Client
 * runs the reconnecting [DashLinkController] client. It follows the saved role, so switching roles
 * in Settings swaps sides without a restart.
 */
class AndroidLink private constructor(context: Context) {
  private val app = context.applicationContext
  // An unattended Dashcam must never crash-loop at boot over a port, NSD or Bluetooth failure.
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, t -> Log.w(TAG, "link task failed", t) })

  /** Live Preview frames; the camera pipeline offers JPEGs only while a Client subscribes. */
  val preview = LivePreviewHub()
  val announcer = AndroidPairingAnnouncer(app)

  private val caps: () -> TransportCaps = { readCaps() }
  private val bleAttempt = ClientBleAttempt(app)

  val controller =
    DashLinkController(
      secrets = SecretStores.forAndroid(app, directBoot = true),
      scope = scope,
      clock = System::currentTimeMillis,
      deviceName = ::deviceName,
      discovery = app.getSystemService(NsdManager::class.java)?.let { NsdDiscovery(it, SERVICE_TYPE, LocalNetworkAccess(app)) },
      caps = caps,
      ble = bleAttempt,
      hotspot = ClientHotspotAttempt(app, bleAttempt, caps),
      announcer = announcer,
    )

  init {
    // Pairing a Dashcam from onboarding happens before the saved role starts the server; make sure
    // PairHello carries this phone's LAN address.
    controller.ensureDashcamReady = { startDashcam() }
  }

  private var server: DashcamLinkServer? = null
  private val roleLock = Mutex()
  private var bleHost: DashcamBleHost? = null
  private val hotspotHost = DashcamHotspotHost(app) { server?.port() }

  /** Starts the side matching [role] and keeps following it. */
  fun follow(role: StateFlow<AppRole?>) {
    scope.launch {
      role.collect { r ->
        when (r) {
          // Keep following the role even if one start fails (e.g. the port is taken).
          AppRole.Dashcam -> {
            controller.stopClient()
            runCatching { startDashcam() }.onFailure { Log.w(TAG, "Dashcam link start failed", it) }
          }
          AppRole.Companion -> {
            stopDashcam()
            controller.startClient()
          }
          null -> {
            stopDashcam()
            controller.stopClient()
          }
        }
      }
    }
  }

  /** Re-tries BLE after the user granted Bluetooth permissions. */
  fun onPermissionsChanged() {
    bleHost?.start(scope)
  }

  private suspend fun startDashcam() = roleLock.withLock {
    if (server != null) return@withLock
    val segments = SegmentSource(app)
    val pendingUpdates = PendingUpdateManager(platformUpdateInstaller())
    var onFactoryReset: ((String) -> Unit)? = null
    val commands =
      DashcamCommands(
        segments = segments,
        dashcam = { AndroidDashcamController(app) },
        hotspot = { hotspotHost.start(it) },
        wipePairings = { callerPeerId -> onFactoryReset?.invoke(callerPeerId) ?: controller.peerStore.wipe() },
        triggerLiveEvent = {
          DashcamRuntime.status.value.state.recording && DashcamRuntime.eventRequest?.invoke("manual") == true
        },
        setParked = { park ->
          val request = DashcamRuntime.parkRequest ?: throw LinkException("The dashcam isn't recording")
          if (!request(park)) throw LinkException("The car is moving, so it keeps recording")
        },
        authorizeUpdate = pendingUpdates::authorize,
      )
    val core = controller.serverCore(::status, commands)
    val id = controller.myDeviceId
    val srv = DashcamLinkServer(app, core, segments, preview, id, "DashLink-${MdnsTag.of(id).take(6)}", pendingUpdates)
    val ble = DashcamBleHost(app, core) { controller.peerStore.advKey() }
    core.onRevoked = { peerId ->
      srv.drop(peerId, scope)
      ble.drop(peerId, scope)
    }
    onFactoryReset = { callerPeerId ->
      val peerIds = controller.peerStore.peers.value.map { it.id }
      peerIds.filter { it != callerPeerId }.forEach { core.forget(it) }
      controller.peerStore.wipe()
      // Let the caller's success reply flush before closing its socket and live preview.
      scope.launch {
        delay(250L)
        srv.drop(callerPeerId, scope)
        ble.drop(callerPeerId, scope)
      }
    }
    controller.dashcamLan = srv::lan
    server = srv
    bleHost = ble
    srv.start(scope)
    ble.start(scope)
  }

  private suspend fun stopDashcam() = roleLock.withLock {
    bleHost?.stop()
    bleHost = null
    server?.stop()
    server = null
    hotspotHost.stop()
    controller.clearServerCore()
  }

  private fun status(): StatusResult {
    val s = DashcamRuntime.status.value
    return StatusResult(
      name = deviceName(),
      recording = s.state.recording,
      freeBytes = s.storage.freeBytes,
      batteryPct = s.batteryPercent,
      lan = server?.lan().orEmpty(),
      config = ConfigCodec.encode(DashcamRuntime.config(app).value),
      stateLabel = s.state.label,
      thermalLabel = s.tier.label,
      speedMps = s.speedMps,
      gpsFix = s.gpsFix,
      eventsCount = s.eventsSaved,
      micMuted = s.micMuted,
      charging = s.charging,
      parked = s.parked.takeIf { DashcamRuntime.parkRequest != null && s.state != DashcamState.IDLE },
    )
  }

  private fun deviceName(): String =
    runCatching { Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() }
      ?: Build.MODEL

  @Suppress("DEPRECATION")
  private fun readCaps(): TransportCaps {
    val cm = app.getSystemService(ConnectivityManager::class.java)
    val wifi = app.getSystemService(WifiManager::class.java)
    // Check ALL connected Wi-Fi networks, not only activeNetwork: Wireless Android Auto uses a
    // local-only Wi-Fi link with no internet, so activeNetwork stays Cellular while Wi-Fi is busy.
    val onWifi =
      cm?.allNetworks?.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } == true ||
        cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    val sta = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wifi?.isStaConcurrencyForLocalOnlyConnectionsSupported == true
    return TransportCaps(bleAvailable = BlePermissions.granted(app), clientWifiIdle = !onWifi, staConcurrency = sta)
  }

  companion object {
    const val SERVICE_TYPE = "_dashlink._tcp"
    private const val TAG = "AndroidLink"

    @Volatile private var instance: AndroidLink? = null

    fun get(context: Context): AndroidLink =
      instance ?: synchronized(this) { instance ?: AndroidLink(context).also { instance = it } }
  }
}

/** Speaks pairing prompts and the SAS aloud and plays short tones, for a mounted phone nobody watches. */
class AndroidPairingAnnouncer(context: Context) : PairingAnnouncer {
  private val app = context.applicationContext
  private var ready = false
  private val pending = ArrayDeque<String>()
  private val tts: TextToSpeech by lazy {
    TextToSpeech(app) { status ->
      synchronized(pending) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) while (pending.isNotEmpty()) speakNow(pending.removeFirst())
      }
    }
  }
  private val tones by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }

  override fun say(text: String) {
    val engine = tts
    synchronized(pending) { if (ready) speakNow(text, engine) else pending.addLast(text) }
  }

  private fun speakNow(text: String, engine: TextToSpeech = tts) {
    engine.speak(text, TextToSpeech.QUEUE_ADD, null, "dl-${text.hashCode()}")
  }

  override fun confirmTone() {
    tones?.startTone(ToneGenerator.TONE_PROP_ACK, 300)
  }

  override fun errorTone() {
    tones?.startTone(ToneGenerator.TONE_PROP_NACK, 500)
  }
}
