package io.github.raghavsatyadev.dashlink.auto

import android.content.Context
import android.os.UserManager
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.DashLinkApp
import io.github.raghavsatyadev.dashlink.androidPrefs
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.LinkTransport
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PreviewFrame
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.offload.AndroidOffload
import io.github.raghavsatyadev.dashlink.offload.LibraryNames
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import io.github.raghavsatyadev.dashlink.recording.SegmentIndexDb
import io.github.raghavsatyadev.dashlink.service.DashcamRuntime
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Snapshot rendered on the Android Auto HUD overlay and [StatusScreen]. */
data class AutoHudSnapshot(
  val isDashcamRole: Boolean = false,
  val connected: Boolean = false,
  val recording: Boolean = false,
  val badgeLabel: String = "IDLE",
  val stateLabel: String = "Idle",
  val speedKmh: Int? = null,
  val thermalLabel: String = "Normal",
  val storageFreeLabel: String = "--",
  val eventsCount: Int = 0,
  val batteryLabel: String = "--",
  val transportLabel: String = "Offline",
  val micMuted: Boolean = false,
  val lensLabel: String = "Front",
)

/** One locked event clip row displayed in [EventsScreen] while parked. */
data class AutoEventItem(
  val id: String,
  val startEpochMs: Long,
  val durationMs: Long,
  val sizeBytes: Long,
  val category: String,
)

/**
 * Bridges Android Auto screens to either the in-process Dashcam engine or the remote Client link
 * for the currently shown dashcam tab, holding its connection while the car screen is active.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutoStateProvider(
  context: Context,
  private val parkedDetector: ParkedDetector,
) {
  private val app = context.applicationContext
  private val prefs = (app as? DashLinkApp)?.prefs ?: androidPrefs(app)
  private val link = AndroidLink.get(app)

  private val _snapshot = MutableStateFlow(AutoHudSnapshot())
  val snapshot: StateFlow<AutoHudSnapshot> = _snapshot.asStateFlow()

  val previewWhileDriving: StateFlow<Boolean> = prefs.aaPreviewWhileDriving

  /** Live JPEG frames from [LiveFrameSource.InProcess] or [LiveFrameSource.Remote] by role. */
  val liveFrames: Flow<PreviewFrame> =
    prefs.role.flatMapLatest { role -> LiveFrameSource.forRole(app, role).frames }

  private var job: Job? = null
  private var heldDashcamId: String? = null

  private fun shownDashcamId(): String? {
    val dashcams = link.controller.peers.value.filter { it.kind == PeerKind.Dashcam }
    val active = link.controller.activeDashcamId.value
    return (if (active != null) dashcams.firstOrNull { it.id == active } else null)?.id ?: dashcams.firstOrNull()?.id
  }

  private fun shownDashcamIdFlow(): Flow<String?> =
    combine(link.controller.peers, link.controller.activeDashcamId) { peers, active ->
      val dashcams = peers.filter { it.kind == PeerKind.Dashcam }
      (if (active != null) dashcams.firstOrNull { it.id == active } else null)?.id ?: dashcams.firstOrNull()?.id
    }.distinctUntilChanged()

  fun start(scope: CoroutineScope) {
    if (job?.isActive == true) return
    if (prefs.role.value != AppRole.Dashcam) link.controller.startClient()
    job =
      scope.launch {
        launch {
          combine(prefs.role, shownDashcamIdFlow()) { role, id -> if (role == AppRole.Dashcam) null else id }
            .distinctUntilChanged()
            .collect { targetId -> updateHold(targetId) }
        }
        launch {
          val remotePairFlow: Flow<Pair<LinkState, StatusResult?>> =
            shownDashcamIdFlow().flatMapLatest { id ->
              if (id == null) flowOf(LinkState.NotPaired to null)
              else combine(link.controller.linkState(id), link.controller.status(id)) { st, stat -> st to stat }
            }
          combine(
              prefs.role,
              DashcamRuntime.status,
              remotePairFlow,
              parkedDetector.speedMps,
            ) { role, local, (linkState, remote), speedMps ->
              if (role == AppRole.Dashcam) {
                buildLocalSnapshot(local, speedMps)
              } else {
                buildRemoteSnapshot(linkState, remote, speedMps)
              }
            }
            .collect { _snapshot.value = it }
        }
        while (isActive) {
          if (prefs.role.value != AppRole.Dashcam) {
            shownDashcamId()?.let { id -> runCatching { link.controller.refreshStatus(id) } }
          }
          delay(STATUS_POLL_MS)
        }
      }
  }

  fun stop() {
    job?.cancel()
    job = null
    updateHold(null)
  }

  @Synchronized
  private fun updateHold(nextId: String?) {
    if (heldDashcamId == nextId) return
    heldDashcamId?.let { link.controller.release(it) }
    heldDashcamId = nextId
    nextId?.let { link.controller.hold(it) }
  }

  suspend fun saveEvent(): Result<String> {
    return if (prefs.role.value == AppRole.Dashcam) {
      val trigger = DashcamRuntime.eventRequest
      if (!DashcamRuntime.status.value.state.recording || trigger == null) {
        Result.failure(IllegalStateException("Dashcam is not recording"))
      } else if (trigger("manual")) {
        Result.success("Event saved")
      } else {
        Result.failure(IllegalStateException("Dashcam is not recording"))
      }
    } else {
      val id = shownDashcamId() ?: return Result.failure(IllegalStateException("No dashcam paired"))
      runCatching {
        link.controller.lockEvent(dashcamId = id)
        "Event saved"
      }
    }
  }

  suspend fun toggleMic(): Result<Boolean> {
    val nextMuted = !_snapshot.value.micMuted
    return if (prefs.role.value == AppRole.Dashcam) {
      DashcamRuntime.updateConfig(app) { it.copy(micMuted = nextMuted) }
      Result.success(nextMuted)
    } else {
      val id = shownDashcamId() ?: return Result.failure(IllegalStateException("No dashcam paired"))
      runCatching {
        link.controller.pushConfig(mapOf(ConfigCodec.MIC_MUTED to nextMuted.toString()), dashcamId = id)
        nextMuted
      }
    }
  }

  fun toggleLensMessage(): String = "Single camera active (Front)"

  suspend fun loadLockedEvents(limit: Int = 6): List<AutoEventItem> =
    withContext(Dispatchers.IO) {
      if (prefs.role.value == AppRole.Dashcam) {
        val unlocked = app.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true
        if (!unlocked) return@withContext emptyList()
        runCatching {
            SegmentIndexDb.get(app)
              .segments()
              .lockedEvents()
              .first()
              .take(limit)
              .map { AutoEventItem(it.id, it.startEpochMs, it.durationMs, it.sizeBytes, it.category) }
          }
          .getOrDefault(emptyList())
      } else {
        val id = shownDashcamId() ?: return@withContext emptyList()
        val remote =
          runCatching { link.controller.listSegments(id) }
            .getOrDefault(emptyList())
            .filter { it.locked || it.category == "EVENT" }
            .sortedByDescending { it.startMs }
            .take(limit)
            .map { AutoEventItem(it.id, it.startMs, it.durationMs, it.sizeBytes, it.category) }
        if (remote.isNotEmpty()) return@withContext remote
        val folder = link.controller.clipFolderName(id)?.let(LibraryNames::safe) ?: return@withContext emptyList()
        runCatching {
            AndroidOffload.get(app)
              .library()
              .clips()
              .filter { it.dashcamName == folder && (it.locked || it.category == "EVENT") }
              .take(limit)
              .map { AutoEventItem(it.id, it.startMs, 0L, it.sizeBytes, it.category) }
          }
          .getOrDefault(emptyList())
      }
    }

  private fun buildLocalSnapshot(local: RecordingStatus, speedMps: Float?): AutoHudSnapshot {
    val kmh = speedMps?.let { (it * 3.6f).roundToInt() }
    val badge =
      when {
        local.eventRecording -> "EVENT"
        local.state.recording -> "REC"
        else -> local.state.name.substringBefore('_')
      }
    val batt =
      if (local.batteryPercent >= 0) {
        if (local.charging) "${local.batteryPercent}% · Charging" else "${local.batteryPercent}%"
      } else {
        "--"
      }
    return AutoHudSnapshot(
      isDashcamRole = true,
      connected = true,
      recording = local.state.recording,
      badgeLabel = badge,
      stateLabel = local.state.label,
      speedKmh = kmh,
      thermalLabel = local.tier.label,
      storageFreeLabel = formatBytes(local.storage.freeBytes),
      eventsCount = local.eventsSaved,
      batteryLabel = batt,
      transportLabel = "In-process",
      micMuted = local.micMuted,
    )
  }

  private fun buildRemoteSnapshot(
    linkState: LinkState,
    remote: StatusResult?,
    speedMps: Float?,
  ): AutoHudSnapshot {
    val connected = linkState is LinkState.Connected
    val transport =
      when (linkState) {
        is LinkState.Connected ->
          when (linkState.transport) {
            LinkTransport.Lan -> "LAN"
            LinkTransport.Hotspot -> "Hotspot"
            LinkTransport.Ble -> "BLE"
          }
        is LinkState.Searching -> "Searching"
        is LinkState.Waiting -> "Reconnecting"
        LinkState.NotPaired -> "Not paired"
      }
    val recording = connected && remote?.recording == true
    val stateLabel =
      when {
        !connected -> transport
        remote == null -> "Connected"
        remote.stateLabel.isNotBlank() -> remote.stateLabel
        remote.recording -> "Recording"
        else -> "Idle"
      }
    val badge =
      when {
        !connected -> "OFFLINE"
        recording -> "REC"
        else -> "IDLE"
      }
    val batt =
      if (remote != null && remote.batteryPct >= 0) {
        if (remote.charging) "${remote.batteryPct}% · Charging" else "${remote.batteryPct}%"
      } else {
        "--"
      }
    val muted = remote?.micMuted ?: (remote?.config?.get(ConfigCodec.MIC_MUTED)?.toBooleanStrictOrNull() ?: false)
    return AutoHudSnapshot(
      isDashcamRole = false,
      connected = connected,
      recording = recording,
      badgeLabel = badge,
      stateLabel = stateLabel,
      speedKmh = speedMps?.let { (it * 3.6f).roundToInt() },
      thermalLabel = remote?.thermalLabel?.ifBlank { "Normal" } ?: "--",
      storageFreeLabel = if (remote != null && remote.freeBytes >= 0) formatBytes(remote.freeBytes) else "--",
      eventsCount = remote?.eventsCount ?: 0,
      batteryLabel = batt,
      transportLabel = transport,
      micMuted = muted,
    )
  }

  private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) "%.1f GB".format(gb) else "${(bytes / (1024L * 1024L))} MB"
  }

  private companion object {
    const val STATUS_POLL_MS = 5_000L
  }
}
