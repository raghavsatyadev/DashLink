package io.github.raghavsatyadev.dashlink.offload

import android.content.Context
import android.os.Environment
import androidx.core.content.edit
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import java.io.File
import kotlinx.coroutines.flow.StateFlow

/**
 * The Client's offload: [OffloadEngine] over the paired Dashcam's session and a [FileClipLibrary] in
 * this app's Movies folder. "Download all" runs inside [OffloadWorker] (a dataSync foreground job) so
 * it keeps going with the app in the background; Pause cancels that work and resumes later from the
 * last verified chunk.
 */
class AndroidOffload private constructor(context: Context) : OffloadController {
  private val app = context.applicationContext
  private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  val engine =
    OffloadEngine(
      links = { AndroidLink.get(app).controller.offloadLink() },
      library = FileClipLibrary(libraryDir(app)),
      scope = AndroidLink.get(app).scope,
      keepLockedInitial = prefs.getBoolean(KEY_KEEP_LOCKED, true),
      onKeepLockedChanged = { keep -> prefs.edit { putBoolean(KEY_KEEP_LOCKED, keep) } },
    )

  override val state: StateFlow<OffloadState>
    get() = engine.state

  override val keepLocked: StateFlow<Boolean>
    get() = engine.keepLocked

  override fun setKeepLocked(keep: Boolean) = engine.setKeepLocked(keep)

  override fun startAll() = OffloadWorker.enqueue(app)

  override fun pause() {
    OffloadWorker.cancel(app)
    engine.pause()
  }

  override fun library(): ClipLibrary = engine.library()

  companion object {
    private const val PREFS = "offload"
    private const val KEY_KEEP_LOCKED = "keep_locked"

    @Volatile private var instance: AndroidOffload? = null

    fun get(context: Context): AndroidOffload =
      instance ?: synchronized(this) { instance ?: AndroidOffload(context).also { instance = it } }

    /** App-specific Movies/DashLink: no storage permission; falls back to internal storage. */
    private fun libraryDir(app: Context): File =
      File(app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(app.filesDir, "Movies"), "DashLink")
  }
}
