package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import kotlinx.coroutines.launch

/** A Dashcam's settings as the Client sees them, plus a way to change them. */
class RemoteConfigState(
  val config: RecordingConfig,
  val error: String?,
  private val send: (Map<String, String>, () -> Unit) -> Unit,
) {
  /** Sends [entries]; [onDone] runs once the Dashcam accepted them (at once for sample ones). */
  fun push(entries: Map<String, String>, onDone: () -> Unit = {}) = send(entries, onDone)
}

/**
 * Real Dashcams: the config they report in their status, with edits shown at once and sent as a
 * signed `SetConfig` (rolled back with an error if the Dashcam refuses). Sample Dashcams: local only.
 */
@Composable
fun rememberRemoteConfig(env: AppEnv, dashcamId: String): RemoteConfigState {
  val scope = rememberCoroutineScope()
  val peers by env.link.peers.collectAsState()
  val status by env.link.dashcamStatus.collectAsState()
  val real = peers.any { it.id == dashcamId }
  var edits by remember(dashcamId) { mutableStateOf(emptyMap<String, String>()) }
  var error by remember(dashcamId) { mutableStateOf<String?>(null) }
  val reported = if (real) status?.config.orEmpty() else emptyMap()
  val config = ConfigCodec.apply(RecordingConfig(), reported + edits)
  return RemoteConfigState(config, error) { entries, onDone ->
    error = null
    edits = edits + entries
    if (real) {
      scope.launch {
        runCatching { env.link.pushConfig(entries) }
          .onSuccess {
            edits = edits - entries.keys
            onDone()
          }
          .onFailure {
            edits = edits - entries.keys
            error = it.message ?: "Couldn't reach the dashcam. Try again when it's connected."
          }
      }
    } else {
      onDone()
    }
  }
}
