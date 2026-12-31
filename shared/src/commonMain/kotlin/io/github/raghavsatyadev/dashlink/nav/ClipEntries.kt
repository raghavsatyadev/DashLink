package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.raghavsatyadev.appkit.energy.EnergyButton
import io.github.raghavsatyadev.appkit.energy.EnergyDialog
import io.github.raghavsatyadev.appkit.energy.EnergyGhostButton
import io.github.raghavsatyadev.dashlink.editor.ExportState
import io.github.raghavsatyadev.dashlink.editor.FaceDetector
import io.github.raghavsatyadev.dashlink.editor.FacePack
import io.github.raghavsatyadev.dashlink.editor.VideoExporter
import io.github.raghavsatyadev.dashlink.ui.editor.FaceScan
import io.github.raghavsatyadev.dashlink.offload.LibraryNames
import io.github.raghavsatyadev.dashlink.offload.LocalClip
import io.github.raghavsatyadev.dashlink.offload.formatLocalTime
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.ClipKind
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.MissingResourceScreen
import io.github.raghavsatyadev.dashlink.ui.companion.ClipPlayerRoute
import io.github.raghavsatyadev.dashlink.ui.companion.OffloadQueueScreen
import io.github.raghavsatyadev.dashlink.ui.companion.StorageSummary
import io.github.raghavsatyadev.dashlink.ui.editor.ClipEditorRoute
import io.github.raghavsatyadev.dashlink.ui.editor.ClipEditorState
import io.github.raghavsatyadev.dashlink.ui.editor.FaceActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Holds [ClipEditorState] and the active export job across configuration changes (rotation). */
internal class ClipEditorViewModel(initialDurationMs: Long) : ViewModel() {
  val state = ClipEditorState(initialDurationMs)
  private var exportJob: Job? = null
  private var faceJob: Job? = null

  /** Downloads the detector if it isn't here yet, then looks through the trimmed part of the clip. */
  fun findFaces(local: LocalClip, detector: FaceDetector) {
    if (state.findingFaces) return
    val from = state.ms(state.trim.start)
    val to = state.ms(state.trim.endInclusive)
    val download = detector.pack.downloadBytes > 0
    state.faceScan = if (download) FaceScan.Downloading(0f) else FaceScan.Running(0f)
    state.faceRemovalPending = false
    faceJob =
      viewModelScope.launch {
        try {
          detector.pack.install { if (download) state.faceScan = FaceScan.Downloading(it) }
          syncFacePack(detector.pack)
          state.faceScan = FaceScan.Running(0f)
          state.showFaces(detector.detect(local.path, from, to) { state.faceScan = FaceScan.Running(it) }, from, to)
        } catch (e: CancellationException) {
          state.faceScan = FaceScan.Idle
          throw e
        } catch (e: Exception) {
          state.faceScan = FaceScan.Failed(e.message ?: "unknown error")
        } finally {
          syncFacePack(detector.pack)
        }
      }
  }

  fun cancelFindFaces() {
    faceJob?.cancel()
  }

  fun syncFacePack(pack: FacePack) {
    state.faceDownloadBytes = pack.downloadBytes
    state.faceInstalledBytes = pack.installedBytes
  }

  fun removeFacePack(pack: FacePack) {
    state.faceRemovalPending = !pack.remove()
    syncFacePack(pack)
  }

  fun startExport(local: LocalClip, exporter: VideoExporter) {
    if (state.export is ExportState.Running) return
    exportJob =
      viewModelScope.launch {
        state.export = ExportState.Running(0f)
        state.export =
          try {
            ExportState.Done(exporter.export(local, state.spec()) { state.export = ExportState.Running(it) })
          } catch (e: CancellationException) {
            state.export = ExportState.Idle
            throw e
          } catch (e: Exception) {
            ExportState.Failed(e.message ?: "Export failed")
          }
      }
  }

  fun cancelExport() {
    exportJob?.cancel()
    exportJob = null
    if (state.export is ExportState.Running) state.export = ExportState.Idle
  }
}

private sealed interface ClipLookup {
  data object Loading : ClipLookup

  data class Found(val clip: Clip, val local: LocalClip?) : ClipLookup

  data object Missing : ClipLookup
}

/** Player, editor and offload queue. Real Dashcams read the local clip library; sample ones use SampleData. */
fun EntryProviderScope<NavKey>.clipEntries(nav: AppNav, env: AppEnv) {
  entry<ClipPlayer> { key ->
    var position by rememberSaveable { mutableStateOf(0f) }
    var telemetry by rememberSaveable { mutableStateOf(false) }
    when (val lookup = rememberClipLookup(env, key.dashcamId, key.segmentId)) {
      ClipLookup.Loading -> DashScaffold(title = "Clip", onBack = nav::back) {}
      ClipLookup.Missing ->
        MissingResourceScreen("Clip unavailable", "This clip is no longer on this device.", onBack = nav::back)
      is ClipLookup.Found ->
        ClipPlayerRoute(
          lookup.clip,
          telemetry,
          onTelemetry = { telemetry = it },
          position = position,
          onSeek = { position = it },
          onEdit = { nav.open(ClipEditor(key.dashcamId, key.segmentId)) },
          onBack = nav::back,
        )
    }
  }
  entry<ClipEditor> { key ->
    when (val lookup = rememberClipLookup(env, key.dashcamId, key.segmentId)) {
      ClipLookup.Loading -> DashScaffold(title = "Edit a copy", onBack = nav::back) {}
      ClipLookup.Missing ->
        MissingResourceScreen("Clip unavailable", "This clip is no longer on this device.", onBack = nav::back)
      is ClipLookup.Found -> {
        val clip = lookup.clip
        val local = lookup.local
        val vm = viewModel(key = "editor:${key.dashcamId}:${key.segmentId}") { ClipEditorViewModel(clip.durationSec * 1000L) }
        val state = vm.state
        val exporter = env.exporter
        val detector = env.faceDetector
        LaunchedEffect(vm, detector) { detector?.let { vm.syncFacePack(it.pack) } }
        var confirmCancel by remember { mutableStateOf(false) }
        val exporting = state.export is ExportState.Running
        if (LocalNavigationEventDispatcherOwner.current != null) {
          NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = exporting,
            onBackCompleted = { confirmCancel = true },
          )
        }
        val requestBack = {
          if (exporting) confirmCancel = true else nav.back()
        }
        val reason =
          when {
            local == null -> "Download this clip before editing it. Sample clips can't be exported."
            exporter == null -> "Export isn't available on this device."
            else -> exporter.unavailableReason()
          }
        ClipEditorRoute(
          clip,
          state,
          reason,
          onSaveCopy = {
            if (local != null && exporter != null) vm.startExport(local, exporter)
          },
          onBack = requestBack,
          faces =
            if (detector != null && local != null) {
              FaceActions({ vm.findFaces(local, detector) }, vm::cancelFindFaces, { vm.removeFacePack(detector.pack) })
            } else null,
        )
        if (confirmCancel) {
          EnergyDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("Stop saving this copy?") },
            text = { Text("The copy being saved will be cancelled.") },
            confirmButton = {
              EnergyButton(
                onClick = {
                  confirmCancel = false
                  vm.cancelExport()
                  nav.back()
                }
              ) {
                Text("Stop")
              }
            },
            dismissButton = { EnergyGhostButton(onClick = { confirmCancel = false }) { Text("Keep saving") } },
          )
        }
      }
    }
  }
  entry<OffloadQueue> { key ->
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    val offload = env.offloadFor(key.dashcamId)
    val state by offload.state.collectAsState()
    val keepLocked by offload.keepLocked.collectAsState()
    OffloadQueueScreen(
      state = state,
      keepLocked = keepLocked,
      onKeepLocked = offload::setKeepLocked,
      onStartAll = offload::startAll,
      onPause = offload::pause,
      onBack = nav::back,
      dashcamName = dashcam?.name,
    )
  }
}

/** Clips for the detail screen: SampleData for sample Dashcams, otherwise what is in the library. */
@Composable
internal fun clipsFor(env: AppEnv, dashcamId: String): List<Clip> {
  if (isSample(dashcamId)) return SampleData.clipsFor(dashcamId)
  val offload = env.offloadFor(dashcamId)
  val state by offload.state.collectAsState()
  val folderName = env.link.clipFolderName(dashcamId) ?: dashcamForOrNull(env, dashcamId)?.name ?: return emptyList()
  return key(dashcamId) {
    val clips by
      produceState(emptyList<Clip>(), folderName, state.entries.count { it.status.ordinal >= 2 }) {
        value = withContext(Dispatchers.Default) { libraryClips(env, folderName).map { it.toClip(dashcamId) } }
      }
    clips
  }
}

/** Storage tab numbers for a Dashcam. */
@Composable
internal fun storageFor(env: AppEnv, dashcamId: String, clips: List<Clip>): StorageSummary {
  val offload = env.offloadFor(dashcamId)
  val state by offload.state.collectAsState()
  val keepLocked by offload.keepLocked.collectAsState()
  val status by env.link.status(dashcamId).collectAsState()
  val connected = isConnectedTo(env, dashcamId)
  val library = offload.library()
  val free by produceState(-1L, library, state.freedBytes) { value = withContext(Dispatchers.Default) { library?.freeBytes() ?: -1L } }
  return StorageSummary(
    dashcamFreeBytes = if (isSample(dashcamId)) 24_000_000_000L else status?.takeIf { connected }?.freeBytes ?: -1,
    libraryPath = library?.rootPath,
    libraryFreeBytes = free,
    localClips = clips.count { it.offloaded },
    freedBytes = state.freedBytes,
    keepLocked = keepLocked,
  )
}

@Composable
private fun rememberClipLookup(env: AppEnv, dashcamId: String, segmentId: String): ClipLookup {
  if (isSample(dashcamId)) return ClipLookup.Found(SampleData.clip(segmentId), null)
  val library = env.offloadFor(dashcamId).library()
  val folder = env.link.clipFolderName(dashcamId) ?: dashcamForOrNull(env, dashcamId)?.folderName
  val result by
    produceState<ClipLookup>(ClipLookup.Loading, library, folder, dashcamId, segmentId) {
      val local =
        if (folder == null) null
        else withContext(Dispatchers.Default) { library?.find(folder, segmentId) }
      value = if (local != null) ClipLookup.Found(local.toClip(dashcamId), local) else ClipLookup.Missing
    }
  return result
}

private fun libraryClips(env: AppEnv, dashcamName: String): List<LocalClip> {
  val folder = LibraryNames.safe(dashcamName)
  return env.clipLibrary()?.clips().orEmpty().filter { it.dashcamName == folder }
}

internal fun isSample(dashcamId: String) = SampleData.dashcams.any { it.id == dashcamId }

private fun LocalClip.toClip(dashcamId: String) =
  Clip(
    id = id,
    dashcamId = dashcamId,
    title = if (edited) "Edited copy · ${formatLocalTime(startMs)}" else "Clip ${formatLocalTime(startMs)}",
    startedAt = formatLocalTime(startMs),
    durationSec = 0,
    sizeMb = (sizeBytes / 1_000_000).toInt(),
    kind =
      when {
        edited -> ClipKind.Manual
        locked || category == "EVENT" -> ClipKind.Event
        category == "PARKING" -> ClipKind.Motion
        else -> ClipKind.Loop
      },
    lens = CameraLens.Front,
    offloaded = true,
    sha256 = sha256Hex,
    localPath = path,
    srtPath = srtPath,
  )
