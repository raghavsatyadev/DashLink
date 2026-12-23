package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import kotlinx.coroutines.launch

/**
 * A Dashcam's settings as the Client sees them, plus a way to change them.
 * [config] is null when no status has been received yet for a real dashcam (never fabricates
 * defaults). [editable] is false while a real dashcam is offline.
 */
class RemoteConfigState(
  val config: RecordingConfig?,
  val editable: Boolean,
  val error: String?,
  private val send: (Map<String, String>, () -> Unit) -> Unit,
) {
  /** Sends [entries]; [onDone] runs once the Dashcam accepted them (at once for sample ones). */
  fun push(entries: Map<String, String>, onDone: () -> Unit = {}) = send(entries, onDone)
}

/**
 * Real Dashcams: the config they report in their status (or last known status, read-only while
 * offline), with edits sent as a signed `SetConfig` only when connected. Sample Dashcams: local only.
 */
@Composable
fun rememberRemoteConfig(env: AppEnv, dashcamId: String): RemoteConfigState {
  val scope = rememberCoroutineScope()
  val peers by env.link.peers.collectAsState()
  val linkState by env.link.linkState(dashcamId).collectAsState()
  val status by env.link.status(dashcamId).collectAsState()
  val real = peers.any { it.id == dashcamId }
  val isConnectedPeer = linkState is LinkState.Connected && (linkState as LinkState.Connected).peerId == dashcamId
  var edits by remember(dashcamId) { mutableStateOf(emptyMap<String, String>()) }
  var error by remember(dashcamId) { mutableStateOf<String?>(null) }
  val editable = !real || isConnectedPeer
  val config: RecordingConfig? =
    when {
      !real -> ConfigCodec.apply(RecordingConfig(), edits)
      status == null -> null
      else -> ConfigCodec.apply(RecordingConfig(), status!!.config + edits)
    }
  return RemoteConfigState(config, editable, error) { entries, onDone ->
    if (!editable) {
      error = "Connect to change settings."
      return@RemoteConfigState
    }
    error = null
    edits = edits + entries
    if (real) {
      scope.launch {
        runCatching { env.link.pushConfig(entries, dashcamId) }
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
