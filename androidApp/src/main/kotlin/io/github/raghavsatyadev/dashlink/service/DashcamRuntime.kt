package io.github.raghavsatyadev.dashlink.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.recording.DashcamController
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide recording state shared by [DashcamService] (writer) and the UI (reader). Config is
 * kept in device-protected storage so a direct-boot service start can read it before unlock.
 */
object DashcamRuntime {
  val status = MutableStateFlow(RecordingStatus())

  /** Parks or resumes the running session; null while nothing records. Returns false if the car is moving. */
  @Volatile var parkRequest: (suspend (Boolean) -> Boolean)? = null

  /** Triggers a locked event clip on the running session without restarting the foreground service. */
  @Volatile var eventRequest: ((String) -> Boolean)? = null

  private var _config: MutableStateFlow<RecordingConfig>? = null

  fun config(context: Context): MutableStateFlow<RecordingConfig> =
    synchronized(this) { _config ?: MutableStateFlow(ConfigStore.load(context)).also { _config = it } }

  fun updateConfig(context: Context, transform: (RecordingConfig) -> RecordingConfig) {
    val flow = config(context)
    flow.update(transform)
    ConfigStore.save(context, flow.value)
    status.update { it.copy(micMuted = flow.value.micMuted) }
  }
}

/** Every user-facing setting, stored as its `ConfigCodec` string entry. */
private object ConfigStore {
  private const val FILE = "dashcam_config"

  private fun prefs(context: Context) =
    context.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)

  fun load(context: Context): RecordingConfig {
    val stored = prefs(context).all.mapNotNull { (k, v) -> if (k in ConfigCodec.KEYS && v != null) k to v.toString() else null }
    return ConfigCodec.apply(RecordingConfig(), stored.toMap())
  }

  fun save(context: Context, c: RecordingConfig) =
    prefs(context).edit {
      // Earlier builds stored ints/booleans natively; rewrite every key as a string.
      clear()
      ConfigCodec.encode(c).forEach { (k, v) -> putString(k, v) }
    }
}

/** UI-facing controller: starts/stops [DashcamService] and edits the shared config. */
class AndroidDashcamController(context: Context) : DashcamController {
  private val app = context.applicationContext
  override val status: StateFlow<RecordingStatus> = DashcamRuntime.status.asStateFlow()
  override val config: StateFlow<RecordingConfig> = DashcamRuntime.config(app).asStateFlow()

  override fun start() {
    ContextCompat.startForegroundService(app, Intent(app, DashcamService::class.java).setAction(DashcamService.ACTION_START))
  }

  override fun stop() {
    if (!status.value.state.recording && status.value.sessionStartEpochMs == 0L && DashcamRuntime.parkRequest == null) return
    app.startService(Intent(app, DashcamService::class.java).setAction(DashcamService.ACTION_STOP))
  }

  override fun updateConfig(transform: (RecordingConfig) -> RecordingConfig) =
    DashcamRuntime.updateConfig(app, transform)
}
