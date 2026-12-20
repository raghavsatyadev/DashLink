package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.appkit.nav3.growsFromCard
import io.github.raghavsatyadev.dashlink.pairing.LinkUiMapping
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.decodeJpegImageBitmap
import io.github.raghavsatyadev.dashlink.ui.companion.DashcamDetailActions
import io.github.raghavsatyadev.dashlink.ui.companion.DashcamDetailScreen
import io.github.raghavsatyadev.dashlink.ui.companion.EnrollCompanionScreen
import io.github.raghavsatyadev.dashlink.ui.companion.HomeScreen
import io.github.raghavsatyadev.dashlink.ui.companion.LiveViewScreen
import io.github.raghavsatyadev.dashlink.ui.companion.MotionZoneEditorScreen
import io.github.raghavsatyadev.dashlink.ui.companion.PairedDevicesScreen
import io.github.raghavsatyadev.dashlink.ui.companion.ParkRequestState
import io.github.raghavsatyadev.dashlink.ui.companion.RemoteSettingsScreen
import io.github.raghavsatyadev.dashlink.ui.companion.remoteRows
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STATUS_REFRESH_MS = 5_000L

/** Phone/PC side: pairing, Home, per-dashcam detail and its tools. Sample mode fills the lists. */
fun EntryProviderScope<NavKey>.companionEntries(nav: AppNav, env: AppEnv) {
  clientPairingEntries(nav, env)
  entry<Home> {
    val scope = rememberCoroutineScope()
    val theme by env.prefs.theme.collectAsState()
    val sampleActive by env.sample.active.collectAsState()
    val peers by env.link.peers.collectAsState()
    val state by env.link.linkState.collectAsState()
    val status by env.link.dashcamStatus.collectAsState()
    LaunchedEffect(Unit) { env.link.startClient() }
    val dashcams =
      LinkUiMapping.dashcams(peers, state, status) +
        if (sampleActive) SampleData.dashcams else emptyList()
    val latestClips = dashcams.firstOrNull()?.let { clipsFor(env, it.id) }.orEmpty()
    HomeScreen(
      dashcams = dashcams,
      latestClips = latestClips,
      theme = theme,
      onTheme = env.prefs::setTheme,
      onOpen = { nav.open(DashcamDetail(it.id)) },
      onLive = { nav.open(LiveView(it.id)) },
      onSync = { nav.open(OffloadQueue(it.id)) },
      onClip = { nav.open(ClipPlayer(it.dashcamId, it.id)) },
      onAllClips = { nav.open(DashcamDetail(it.id, DetailTab.Clips)) },
      onAdd = { nav.open(ShowPairQr) },
      onTrySample = { scope.launch { env.sample.start() } },
      onSettings = { nav.open(Settings) },
    )
  }
  // Grows out of its Home card (sharedContainer on both sides).
  entry<DashcamDetail>(metadata = growsFromCard) { key ->
    var tab by rememberSaveable { mutableStateOf(key.tab) }
    val id = key.dashcamId
    val clips = clipsFor(env, id)
    val scope = rememberCoroutineScope()
    var park by remember(id) { mutableStateOf(ParkRequestState()) }
    val peers by env.link.peers.collectAsState()
    val isReal = peers.any { it.id == id }
    // The dashcam parks and resumes by itself too, so keep what's on screen current.
    LaunchedEffect(id, isReal, park.busy) {
      while (isReal && !park.busy) {
        env.link.refreshStatus()
        delay(STATUS_REFRESH_MS)
      }
    }
    DashcamDetailScreen(
      dashcam = dashcamFor(env, id),
      clips = clips,
      tab = tab,
      actions =
        DashcamDetailActions(
          onBack = nav::back,
          onTab = { tab = it },
          onLive = { nav.open(LiveView(id)) },
          onClip = { nav.open(ClipPlayer(id, it.id)) },
          onOffload = { nav.open(OffloadQueue(id)) },
          onSettings = { nav.open(RemoteSettings(id, it)) },
          onPark = { parked ->
            if (!isReal) {
              park = ParkRequestState(note = "Sample mode: no dashcam connected.")
            } else {
              park = ParkRequestState(busy = true)
              scope.launch {
                val error = runCatching { env.link.setParked(parked) }.exceptionOrNull()
                if (error is CancellationException) throw error
                park = ParkRequestState(note = error?.let { it.message ?: "Couldn't reach the dashcam." })
              }
            }
          },
        ),
      storage = storageFor(env, id, clips),
      parkRequest = park,
    )
  }
  entry<LiveView> { key ->
    val scope = rememberCoroutineScope()
    val peers by env.link.peers.collectAsState()
    val isReal = peers.any { it.id == key.dashcamId }
    var lens by rememberSaveable { mutableStateOf(key.cam) }
    var frame by remember(key.dashcamId) { mutableStateOf<ImageBitmap?>(null) }
    var note by remember(key.dashcamId) { mutableStateOf<String?>(null) }
    LaunchedEffect(key.dashcamId, isReal) {
      if (!isReal) {
        frame = null
        note = "Sample mode shows a placeholder preview."
        return@LaunchedEffect
      }
      note = null
      env.link.previewFrames.collect { preview ->
        val decoded = withContext(Dispatchers.Default) { decodeJpegImageBitmap(preview.jpeg) }
        if (decoded != null) frame = decoded
      }
    }
    LiveViewScreen(
      dashcam = dashcamFor(env, key.dashcamId),
      lens = lens,
      onLens = { lens = it },
      onSaveClip = {
        if (!isReal) {
          note = "Sample mode: no dashcam connected."
        } else {
          scope.launch {
            note =
              runCatching { env.link.lockEvent() }
                .fold(onSuccess = { "Event saved on dashcam." }, onFailure = { it.message ?: "Couldn't save event." })
          }
        }
      },
      onBack = nav::back,
      liveFrame = frame,
      statusNote = note,
    )
  }
  clipEntries(nav, env)
  remoteEntries(nav, env)
}

private fun EntryProviderScope<NavKey>.remoteEntries(nav: AppNav, env: AppEnv) {
  entry<MotionZoneEditor> { key ->
    val remote = rememberRemoteConfig(env, key.dashcamId)
    // Zones are edited locally and sent once on Save; sensitivity is sent straight away.
    var zones by remember(remote.config.motionZoneMask) { mutableStateOf(ConfigCodec.zonesOf(remote.config.motionZoneMask)) }
    MotionZoneEditorScreen(
      zones,
      remote.config.motionSensitivity,
      remote.error,
      onToggle = { i -> zones = if (i in zones) zones - i else zones + i },
      onSensitivity = { remote.push(mapOf(ConfigCodec.MOTION_SENSITIVITY to it.name)) },
      onSave = {
        // Leave only once the Dashcam took it: this screen's scope dies with it.
        remote.push(mapOf(ConfigCodec.MOTION_ZONES to ConfigCodec.maskOf(zones).toString()), nav::back)
      },
      onBack = nav::back,
    )
  }
  entry<RemoteSettings> { key ->
    var section by rememberSaveable { mutableStateOf(key.section) }
    val remote = rememberRemoteConfig(env, key.dashcamId)
    RemoteSettingsScreen(
      dashcamName = dashcamFor(env, key.dashcamId).name,
      section = section,
      rows = remoteRows(section, remote.config),
      error = remote.error,
      onSection = { section = it },
      onEdit = { k, v -> remote.push(mapOf(k to v)) },
      onAlign = { nav.open(MountAlignment(key.dashcamId)) },
      onMotionZones = { nav.open(MotionZoneEditor(key.dashcamId)) },
      onPairedDevices = { nav.open(PairedDevices(key.dashcamId)) },
      onBack = nav::back,
    )
  }
  entry<PairedDevices> { key ->
    val scope = rememberCoroutineScope()
    val realPeers by env.link.peers.collectAsState()
    val status by env.link.dashcamStatus.collectAsState()
    val samplePeers = remember { mutableStateListOf(*SampleData.peers.toTypedArray()) }
    val real = realPeers.any { it.id == key.dashcamId }
    var revokeError by remember { mutableStateOf<String?>(null) }
    PairedDevicesScreen(
      if (real) status?.peers.orEmpty().map { LinkUiMapping.peer(it, env.link.myDeviceId) } else samplePeers,
      onEnroll = { nav.open(EnrollCompanion(key.dashcamId)) },
      onRevoke = { peer ->
        if (real) {
          scope.launch {
            revokeError = null
            try {
              env.link.revokePeer(peer.id)
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              revokeError = e.message ?: "Could not remove companion."
            }
          }
        } else {
          samplePeers.remove(peer)
        }
      },
      onBack = nav::back,
      error = revokeError,
    )
  }
  entry<EnrollCompanion> { key ->
    val scope = rememberCoroutineScope()
    var invite by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    EnrollCompanionScreen(
      dashcamFor(env, key.dashcamId).name,
      invite,
      error,
      onCreate = {
        scope.launch {
          error = null
          runCatching { env.link.createEnrollInvite("Companion") }
            .onSuccess { invite = it }
            .onFailure { error = it.message ?: "Connect to the dashcam first." }
        }
      },
      onBack = nav::back,
    )
  }
}
