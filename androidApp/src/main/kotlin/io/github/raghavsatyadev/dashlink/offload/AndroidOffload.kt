package io.github.raghavsatyadev.dashlink.offload

import android.content.Context
import android.os.Environment
import androidx.core.content.edit
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.DashLinkApp
import io.github.raghavsatyadev.dashlink.androidPrefs
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The Client's per-dashcam offload hub: one [OffloadEngine] per paired dashcam over a shared
 * [FileClipLibrary] in this app's Movies folder. "Download all" runs inside [OffloadWorker]
 * (a dataSync foreground job per dashcam) so it keeps going with the app in the background;
 * Pause cancels that dashcam's work and resumes later from the last verified chunk.
 */
class AndroidOffload private constructor(context: Context) : OffloadHubController {
  private val app = context.applicationContext
  private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  private val clipLibrary = FileClipLibrary(libraryDir(app))
  private val resumeWatchers = mutableMapOf<String, Job>()

  val hub: OffloadHub =
    OffloadHub(
      peers = AndroidLink.get(app).controller.peers,
      links = { id -> AndroidLink.get(app).controller.offloadLink(id) },
      library = clipLibrary,
      scope = AndroidLink.get(app).scope,
      readKeepLocked = { id ->
        val key = "$KEY_KEEP_LOCKED_PREFIX$id"
        if (prefs.contains(key)) prefs.getBoolean(key, true) else prefs.getBoolean(KEY_KEEP_LOCKED, true)
      },
      writeKeepLocked = { id, keep -> prefs.edit { putBoolean("$KEY_KEEP_LOCKED_PREFIX$id", keep) } },
      onStartRequest = ::requestStart,
      onPauseRequest = { id ->
        clearPendingResume(id)
        OffloadWorker.cancel(app, id)
      },
      onHoldChanged = { id, held ->
        val ctrl = AndroidLink.get(app).controller
        if (held) ctrl.hold(id) else ctrl.release(id)
      },
    )

  init {
    OffloadWorker.cancelLegacy(app)
  }

  override val states: StateFlow<Map<String, OffloadState>>
    get() = hub.states

  override fun forDashcam(dashcamId: String): OffloadController = hub.forDashcam(dashcamId)

  override fun startAll() = hub.startAll()

  override fun library(): ClipLibrary = clipLibrary

  private fun requestStart(id: String) {
    clearPendingResume(id)
    OffloadWorker.enqueue(app, id, replaceExisting = !hub.engineFor(id).state.value.running)
  }

  /** Watches [dashcamId]'s link so an offline-paused offload resumes as soon as it reconnects. */
  @Synchronized
  fun markPendingResume(dashcamId: String) {
    if (resumeWatchers[dashcamId]?.isActive == true) return
    val androidLink = AndroidLink.get(app)
    val ctrl = androidLink.controller
    val appPrefs = (app as? DashLinkApp)?.prefs ?: androidPrefs(app)
    resumeWatchers[dashcamId] =
      androidLink.scope.launch {
        ctrl.linkState(dashcamId).first { it is LinkState.Connected && ctrl.offloadLink(dashcamId) != null }
        finishPendingResume(dashcamId)
        if (
          appPrefs.role.value != AppRole.Dashcam &&
            ctrl.peerStore.find(dashcamId) != null &&
            !hub.engineFor(dashcamId).state.value.running
        ) {
          OffloadWorker.enqueue(app, dashcamId, replaceExisting = true)
        }
      }
  }

  @Synchronized
  private fun finishPendingResume(dashcamId: String) {
    resumeWatchers.remove(dashcamId)
  }

  @Synchronized
  fun clearPendingResume(dashcamId: String) {
    resumeWatchers.remove(dashcamId)?.cancel()
  }

  /** Stable, increasing notification/request ID per dashcam (never hash-based). */
  @Synchronized
  fun notificationIdFor(dashcamId: String): Int {
    val key = "$KEY_NOTIF_ID_PREFIX$dashcamId"
    val existing = prefs.getInt(key, -1)
    if (existing > 0) return existing
    val next = prefs.getInt(KEY_NEXT_NOTIF_ID, FIRST_NOTIF_ID)
    prefs.edit {
      putInt(key, next)
      putInt(KEY_NEXT_NOTIF_ID, next + 1)
    }
    return next
  }

  companion object {
    private const val PREFS = "offload"
    private const val KEY_KEEP_LOCKED = "keep_locked"
    private const val KEY_KEEP_LOCKED_PREFIX = "keep_locked_"
    private const val KEY_NOTIF_ID_PREFIX = "notif_id_"
    private const val KEY_NEXT_NOTIF_ID = "next_notif_id"
    private const val FIRST_NOTIF_ID = 100

    @Volatile private var instance: AndroidOffload? = null

    fun get(context: Context): AndroidOffload =
      instance ?: synchronized(this) { instance ?: AndroidOffload(context).also { instance = it } }

    /** App-specific Movies/DashLink: no storage permission; falls back to internal storage. */
    private fun libraryDir(app: Context): File =
      File(app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(app.filesDir, "Movies"), "DashLink")
  }
}
