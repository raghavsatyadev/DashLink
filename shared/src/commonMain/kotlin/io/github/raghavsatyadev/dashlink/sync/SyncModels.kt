package io.github.raghavsatyadev.dashlink.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Optional self-hosted clip backup target. Off by default — DashLink never forces any cloud. */
enum class SyncProvider(val label: String) {
  OFF("Off"),
  IMMICH("Immich"),
  WEBDAV("WebDAV"),
}

/**
 * Non-secret self-hosted sync settings. The API key / Bearer token / password is never placed here,
 * in preferences, or in Room — it lives strictly in `SecretStore` (Android Keystore / DPAPI).
 */
data class SyncConfig(
  val provider: SyncProvider = SyncProvider.OFF,
  val serverUrl: String = "",
  /** Optional WebDAV username for HTTP Basic auth; leave blank to use Bearer token auth. */
  val username: String = "",
  val wifiAndChargingOnly: Boolean = true,
  /** True when a key or token is stored in `SecretStore`. */
  val hasCredential: Boolean = false,
)

data class SyncState(
  val running: Boolean = false,
  val verifying: Boolean = false,
  val uploadedCount: Int = 0,
  val pendingCount: Int = 0,
  val message: String? = null,
  val error: String? = null,
)

/** Client-side optional self-hosted sync controller (Immich / WebDAV). */
interface SyncController {
  val config: StateFlow<SyncConfig>
  val state: StateFlow<SyncState>

  /**
   * Updates sync settings. When [apiKeyOrToken] is non-null and non-blank, writes it to
   * `SecretStore`; when null, keeps any existing credential untouched.
   */
  fun saveConfig(
    provider: SyncProvider,
    serverUrl: String,
    username: String,
    wifiAndChargingOnly: Boolean,
    apiKeyOrToken: String? = null,
  )

  /** Removes the stored API key / token from `SecretStore`. */
  fun clearCredential()

  /** Starts a manual sync pass of verified offloaded clips. */
  fun syncNow()
}

/** In-memory stand-in for previews. */
class FakeSyncController(
  initialConfig: SyncConfig = SyncConfig(),
  initialState: SyncState = SyncState(),
) : SyncController {
  private val _config = MutableStateFlow(initialConfig)
  override val config: StateFlow<SyncConfig> = _config

  private val _state = MutableStateFlow(initialState)
  override val state: StateFlow<SyncState> = _state

  override fun saveConfig(
    provider: SyncProvider,
    serverUrl: String,
    username: String,
    wifiAndChargingOnly: Boolean,
    apiKeyOrToken: String?,
  ) {
    val hasCred = if (!apiKeyOrToken.isNullOrBlank()) true else _config.value.hasCredential
    _config.value = SyncConfig(provider, serverUrl.trim(), username.trim(), wifiAndChargingOnly, hasCred)
  }

  override fun clearCredential() {
    _config.value = _config.value.copy(hasCredential = false)
  }

  override fun syncNow() {
    _state.value = _state.value.copy(message = "Sample mode: sync preview only")
  }
}
