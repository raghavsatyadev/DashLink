package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.dashlink.editor.ExportState
import io.github.raghavsatyadev.dashlink.offload.LibraryNames
import io.github.raghavsatyadev.dashlink.offload.LocalClip
import io.github.raghavsatyadev.dashlink.offload.formatLocalTime
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.ClipKind
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.companion.ClipPlayerRoute
import io.github.raghavsatyadev.dashlink.ui.companion.OffloadQueueScreen
import io.github.raghavsatyadev.dashlink.ui.companion.StorageSummary
import io.github.raghavsatyadev.dashlink.ui.editor.ClipEditorRoute
import io.github.raghavsatyadev.dashlink.ui.editor.ClipEditorState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Player, editor and offload queue. Real Dashcams read the local clip library; sample ones use SampleData. */
fun EntryProviderScope<NavKey>.clipEntries(nav: AppNav, env: AppEnv) {
  entry<ClipPlayer> { key ->
    var position by rememberSaveable { mutableStateOf(0f) }
    var telemetry by rememberSaveable { mutableStateOf(false) }
    ClipPlayerRoute(
      clipFor(env, key.dashcamId, key.segmentId),
      telemetry,
      onTelemetry = { telemetry = it },
      position = position,
      onSeek = { position = it },
      onEdit = { nav.open(ClipEditor(key.dashcamId, key.segmentId)) },
      onBack = nav::back,
    )
  }
  entry<ClipEditor> { key ->
    val clip = clipFor(env, key.dashcamId, key.segmentId)
    val local = remember(clip.localPath) { localFor(env, key.dashcamId, clip) }
    val state = remember(clip.id) { ClipEditorState(clip.durationSec * 1000L) }
    val scope = rememberCoroutineScope()
    val exporter = env.exporter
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
        if (local != null && exporter != null && state.export !is ExportState.Running) {
          scope.launch {
            state.export = ExportState.Running(0f)
            state.export =
              try {
                ExportState.Done(exporter.export(local, state.spec()) { state.export = ExportState.Running(it) })
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                ExportState.Failed(e.message ?: "Export failed")
              }
          }
        }
      },
      onBack = nav::back,
    )
  }
  entry<OffloadQueue> { key ->
    val offload = env.offloadFor(key.dashcamId)
    val state by offload.state.collectAsState()
    val keepLocked by offload.keepLocked.collectAsState()
    OffloadQueueScreen(
      state,
      keepLocked,
      onKeepLocked = offload::setKeepLocked,
      onStartAll = offload::startAll,
      onPause = offload::pause,
      onBack = nav::back,
    )
  }
}

/** Clips for the detail screen: SampleData for sample Dashcams, otherwise what is in the library. */
@Composable
internal fun clipsFor(env: AppEnv, dashcamId: String): List<Clip> {
  if (isSample(dashcamId)) return SampleData.clipsFor(dashcamId)
  val offload = env.offloadFor(dashcamId)
  val state by offload.state.collectAsState()
  val name = dashcamFor(env, dashcamId).name
  val clips by
    produceState(emptyList<Clip>(), name, state.entries.count { it.status.ordinal >= 2 }) {
      value = withContext(Dispatchers.Default) { libraryClips(env, name).map { it.toClip(dashcamId) } }
    }
  return clips
}

/** Storage tab numbers for a Dashcam. */
@Composable
internal fun storageFor(env: AppEnv, dashcamId: String, clips: List<Clip>): StorageSummary {
  val offload = env.offloadFor(dashcamId)
  val state by offload.state.collectAsState()
  val keepLocked by offload.keepLocked.collectAsState()
  val status by env.link.dashcamStatus.collectAsState()
  val library = offload.library()
  val free by produceState(-1L, library, state.freedBytes) { value = withContext(Dispatchers.Default) { library?.freeBytes() ?: -1L } }
  return StorageSummary(
    dashcamFreeBytes = if (isSample(dashcamId)) 24_000_000_000L else status?.freeBytes ?: -1,
    libraryPath = library?.rootPath,
    libraryFreeBytes = free,
    localClips = clips.count { it.offloaded },
    freedBytes = state.freedBytes,
    keepLocked = keepLocked,
  )
}

@Composable
private fun clipFor(env: AppEnv, dashcamId: String, segmentId: String): Clip {
  if (isSample(dashcamId)) return SampleData.clip(segmentId)
  val library = env.offloadFor(dashcamId).library()
  return remember(segmentId) { library?.find(segmentId)?.toClip(dashcamId) } ?: SampleData.clip(segmentId)
}

private fun localFor(env: AppEnv, dashcamId: String, clip: Clip): LocalClip? =
  clip.localPath?.let { env.offloadFor(dashcamId).library()?.find(clip.id) }

private fun libraryClips(env: AppEnv, dashcamName: String): List<LocalClip> {
  val folder = LibraryNames.safe(dashcamName)
  return env.offload?.library()?.clips().orEmpty().filter { it.dashcamName == folder }
}

private fun isSample(dashcamId: String) = SampleData.dashcams.any { it.id == dashcamId }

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
