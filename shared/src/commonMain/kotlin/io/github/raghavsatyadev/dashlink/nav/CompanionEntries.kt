package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.appkit.nav3.growsFromCard
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.pairing.LinkUiMapping
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.recording.MotionSensitivity
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.MissingResourceScreen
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
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STATUS_REFRESH_MS = 5_000L
private const val BACKGROUND_TAB_REFRESH_MS = 30_000L

/** Phone/PC side: pairing, Home, per-dashcam detail and its tools. Sample mode fills the lists. */
fun EntryProviderScope<NavKey>.companionEntries(nav: AppNav, env: AppEnv) {
  clientPairingEntries(nav, env)
  entry<Home> {
    val scope = rememberCoroutineScope()
    val theme by env.prefs.theme.collectAsState()
    val sampleActive by env.sample.active.collectAsState()
    val peers by env.link.peers.collectAsState()
    val activeId by env.link.activeDashcamId.collectAsState()
    val storeWarning by env.link.pairingStoreWarning.collectAsState()
    LaunchedEffect(Unit) { env.link.startClient() }

    val realPeers = peers.filter { it.kind == PeerKind.Dashcam }
    val realDashcams =
      realPeers.map { peer ->
        val st by env.link.linkState(peer.id).collectAsState()
        val stat by env.link.status(peer.id).collectAsState()
        val seen by env.link.lastSeenMs(peer.id).collectAsState()
        LinkUiMapping.dashcam(peer, st, stat, seen)
      }
    val dashcams = realDashcams + if (sampleActive) SampleData.dashcams else emptyList()
    var sampleSelectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var lastActiveId by rememberSaveable { mutableStateOf(activeId) }
    LaunchedEffect(activeId) {
      if (activeId != lastActiveId) {
        lastActiveId = activeId
        if (activeId != null) sampleSelectedId = null
      }
    }
    val selected =
      dashcams.firstOrNull { it.id == sampleSelectedId }
        ?: dashcams.firstOrNull { it.id == activeId }
        ?: dashcams.firstOrNull()
    val shownRealId =
      activeId?.takeIf { id -> realPeers.any { it.id == id } } ?: realPeers.firstOrNull()?.id

    val lifecycleOwner = LocalLifecycleOwner.current
    // Poll the shown dashcam every 5 s while Home is STARTED.
    LaunchedEffect(shownRealId, lifecycleOwner) {
      val id = shownRealId ?: return@LaunchedEffect
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
          env.link.refreshStatus(id)
          delay(STATUS_REFRESH_MS)
        }
      }
    }
    // Poll other paired dashcams every 30 s while Home is STARTED.
    val otherIds = realPeers.map { it.id }.filter { it != shownRealId }
    LaunchedEffect(otherIds, lifecycleOwner) {
      if (otherIds.isEmpty()) return@LaunchedEffect
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
          otherIds.forEach { id -> env.link.refreshStatus(id) }
          delay(BACKGROUND_TAB_REFRESH_MS)
        }
      }
    }

    val latestClips = selected?.let { clipsFor(env, it.id) }.orEmpty()
    val selectedOffload = selected?.let { env.offloadFor(it.id) }
    val offloadState = selectedOffload?.state?.collectAsState()?.value
    HomeScreen(
      dashcams = dashcams,
      selectedId = selected?.id,
      onSelect = { id ->
        if (realPeers.any { it.id == id }) {
          sampleSelectedId = null
          env.link.selectDashcam(id)
        } else {
          sampleSelectedId = id
        }
      },
      latestClips = latestClips,
      offloadState = offloadState,
      onPauseOffload = selectedOffload?.let { it::pause },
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
      storeWarning = storeWarning,
    )
  }
  // Grows out of its Home card (sharedContainer on both sides).
  entry<DashcamDetail>(metadata = growsFromCard) { key ->
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    if (dashcam == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    var tab by rememberSaveable { mutableStateOf(key.tab) }
    val id = key.dashcamId
    val clips = clipsFor(env, id)
    val scope = rememberCoroutineScope()
    var park by remember(id) { mutableStateOf(ParkRequestState()) }
    val peers by env.link.peers.collectAsState()
    val isReal = peers.any { it.id == id }
    val lifecycleOwner = LocalLifecycleOwner.current
    // The dashcam parks and resumes by itself too, so keep what's on screen current while STARTED.
    LaunchedEffect(id, isReal, park.busy, lifecycleOwner) {
      if (!isReal || park.busy) return@LaunchedEffect
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
          env.link.refreshStatus(id)
          delay(STATUS_REFRESH_MS)
        }
      }
    }
    DashcamDetailScreen(
      dashcam = dashcam,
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
                val error = runCatching { env.link.setParked(parked, id) }.exceptionOrNull()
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
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    if (dashcam == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    val scope = rememberCoroutineScope()
    val peers by env.link.peers.collectAsState()
    val isReal = peers.any { it.id == key.dashcamId }
    val isThisConnected = isConnectedTo(env, key.dashcamId)
    var lens by rememberSaveable { mutableStateOf(key.cam) }
    var frame by remember(key.dashcamId) { mutableStateOf<ImageBitmap?>(null) }
    var note by remember(key.dashcamId) { mutableStateOf<String?>(null) }
    LaunchedEffect(key.dashcamId, isReal, isThisConnected) {
      if (!isReal) {
        frame = null
        note = "Sample mode shows a placeholder preview."
        return@LaunchedEffect
      }
      if (!isThisConnected) {
        frame = null
        val targetName = peers.firstOrNull { it.id == key.dashcamId }?.name ?: "dashcam"
        note = "Not connected to $targetName"
        return@LaunchedEffect
      }
      note = null
      env.link.previewFrames(key.dashcamId).collect { preview ->
        val decoded = withContext(Dispatchers.Default) { decodeJpegImageBitmap(preview.jpeg) }
        if (decoded != null) frame = decoded
      }
    }
    LiveViewScreen(
      dashcam = dashcam,
      lens = lens,
      onLens = { lens = it },
      onSaveClip = {
        if (!isReal) {
          note = "Sample mode: no dashcam connected."
        } else {
          scope.launch {
            note =
              runCatching { env.link.lockEvent(dashcamId = key.dashcamId) }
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
    if (dashcamForOrNull(env, key.dashcamId) == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    val remote = rememberRemoteConfig(env, key.dashcamId)
    val cfg = remote.config
    // Zones are edited locally (surviving rotation and status refreshes) and sent once on Save.
    var pendingMask by rememberSaveable(key.dashcamId) { mutableStateOf<Int?>(null) }
    val zones = ConfigCodec.zonesOf(pendingMask ?: cfg?.motionZoneMask ?: 0)
    MotionZoneEditorScreen(
      zones = zones,
      sensitivity = cfg?.motionSensitivity ?: MotionSensitivity.LOW,
      error = remote.error,
      onToggle = { i ->
        if (!remote.editable) return@MotionZoneEditorScreen
        val next = if (i in zones) zones - i else zones + i
        pendingMask = ConfigCodec.maskOf(next)
      },
      onSensitivity = { remote.push(mapOf(ConfigCodec.MOTION_SENSITIVITY to it.name)) },
      onSave = {
        remote.push(mapOf(ConfigCodec.MOTION_ZONES to ConfigCodec.maskOf(zones).toString())) {
          pendingMask = null
          nav.back()
        }
      },
      onBack = nav::back,
      editable = remote.editable && cfg != null,
    )
  }
  entry<RemoteSettings> { key ->
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    if (dashcam == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    var section by rememberSaveable { mutableStateOf(key.section) }
    val remote = rememberRemoteConfig(env, key.dashcamId)
    RemoteSettingsScreen(
      dashcamName = dashcam.name,
      section = section,
      rows = remote.config?.let { remoteRows(section, it) },
      error = remote.error,
      onSection = { section = it },
      onEdit = { k, v -> remote.push(mapOf(k to v)) },
      onAlign = { nav.open(MountAlignment(key.dashcamId)) },
      onMotionZones = { nav.open(MotionZoneEditor(key.dashcamId)) },
      onPairedDevices = { nav.open(PairedDevices(key.dashcamId)) },
      onBack = nav::back,
      editable = remote.editable,
    )
  }
  entry<PairedDevices> { key ->
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    if (dashcam == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    val scope = rememberCoroutineScope()
    val realPeers by env.link.peers.collectAsState()
    val status by env.link.status(key.dashcamId).collectAsState()
    val samplePeers = remember { mutableStateListOf(*SampleData.peers.toTypedArray()) }
    val real = realPeers.any { it.id == key.dashcamId }
    val connected = isConnectedTo(env, key.dashcamId)
    var revokeError by remember { mutableStateOf<String?>(null) }
    PairedDevicesScreen(
      if (real) status?.takeIf { connected }?.peers.orEmpty().map { LinkUiMapping.peer(it, env.link.myDeviceId) } else samplePeers,
      onEnroll = { nav.open(EnrollCompanion(key.dashcamId)) },
      onRevoke = { peer ->
        if (real) {
          scope.launch {
            revokeError = null
            try {
              env.link.revokePeer(peer.id, key.dashcamId)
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
      error = revokeError ?: if (real && !connected) "Not connected to ${dashcam.name}" else null,
    )
  }
  entry<EnrollCompanion> { key ->
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    if (dashcam == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    val scope = rememberCoroutineScope()
    var invite by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    EnrollCompanionScreen(
      dashcam.name,
      invite,
      error,
      onCreate = {
        scope.launch {
          error = null
          runCatching { env.link.createEnrollInvite("Companion", dashcamId = key.dashcamId) }
            .onSuccess { invite = it }
            .onFailure { error = it.message ?: "Connect to the dashcam first." }
        }
      },
      onBack = nav::back,
    )
  }
}
