package io.github.raghavsatyadev.dashlink.sync

import io.github.raghavsatyadev.appkit.crypto.SecretStore
import io.github.raghavsatyadev.dashlink.offload.ClipLibrary
import io.github.raghavsatyadev.dashlink.offload.LibraryNames
import io.github.raghavsatyadev.dashlink.offload.LocalClip
import io.github.raghavsatyadev.dashlink.offload.OffloadState
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.InputProvider
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.asSource
import kotlinx.io.buffered

/** Small non-secret key-value store for sync settings (credentials never go here). */
interface SyncPrefsStore {
  fun getString(key: String, default: String): String
  fun putString(key: String, value: String)
  fun getBoolean(key: String, default: Boolean): Boolean
  fun putBoolean(key: String, value: Boolean)
}

/**
 * Optional self-hosted home Wi-Fi sync engine for verified offloaded clips (Immich or WebDAV).
 * - Zero forced cloud: does nothing while [SyncProvider.OFF].
 * - Credentials (`apiKeyOrToken`) live strictly in [secrets] (Keystore / DPAPI), never in prefs/Room.
 * - Tracks uploaded clip IDs in `<libraryRoot>/.dashlink-synced-ids` so each clip uploads once.
 */
class SelfHostedSyncEngine(
  private val library: () -> ClipLibrary?,
  private val secrets: SecretStore,
  private val settings: SyncPrefsStore,
  private val scope: CoroutineScope,
  private val deviceId: () -> String,
  private val isWifiAndCharging: () -> Boolean = { true },
) : SyncController {
  private val _config = MutableStateFlow(loadConfig())
  override val config: StateFlow<SyncConfig> = _config.asStateFlow()

  private val _state = MutableStateFlow(SyncState())
  override val state: StateFlow<SyncState> = _state.asStateFlow()

  private val mutex = Mutex()
  private val http by lazy {
    HttpClient(CIO) {
      followRedirects = false
      install(HttpTimeout) {
        connectTimeoutMillis = 15_000
        requestTimeoutMillis = 15 * 60 * 1_000L
        socketTimeoutMillis = 120_000
      }
    }
  }

  /** Automatically kicks off a background sync after offload finishes when configured. */
  fun watchOffload(offloadState: StateFlow<OffloadState>): Job =
    scope.launch {
      var wasRunning = false
      offloadState.map { it.running to it.done }.distinctUntilChanged().collect { (running, done) ->
        if (wasRunning && !running && done > 0 && _config.value.provider != SyncProvider.OFF) {
          sync(manual = false)
        }
        wasRunning = running
      }
    }

  override fun saveConfig(
    provider: SyncProvider,
    serverUrl: String,
    username: String,
    wifiAndChargingOnly: Boolean,
    apiKeyOrToken: String?,
  ) {
    val cleanUrl = serverUrl.trim().trimEnd('/')
    val cleanUser = username.trim().replace("\r", "").replace("\n", "")
    if (provider != SyncProvider.OFF) {
      val err = validateServerUrl(cleanUrl)
      if (err != null) {
        _state.update { it.copy(error = err, message = null) }
        return
      }
    }
    settings.putString(KEY_PROVIDER, provider.name)
    settings.putString(KEY_URL, cleanUrl)
    settings.putString(KEY_USER, cleanUser)
    settings.putBoolean(KEY_WIFI_CHARGING, wifiAndChargingOnly)
    if (!apiKeyOrToken.isNullOrBlank()) {
      secrets.put(SECRET_KEY, apiKeyOrToken.trim().replace("\r", "").replace("\n", ""))
    }
    val hasCred = !secrets.get(SECRET_KEY).isNullOrBlank()
    _config.value = SyncConfig(provider, cleanUrl, cleanUser, wifiAndChargingOnly, hasCred)
    _state.update { it.copy(error = null, message = if (provider == SyncProvider.OFF) "Sync turned off" else "Sync settings saved") }
  }

  override fun clearCredential() {
    secrets.remove(SECRET_KEY)
    _config.update { it.copy(hasCredential = false) }
    _state.update { it.copy(message = "Saved API key / token cleared") }
  }

  override fun syncNow() {
    scope.launch { sync(manual = true) }
  }

  suspend fun sync(manual: Boolean): Boolean {
    if (!mutex.tryLock()) return false
    try {
      val cfg = _config.value
      if (cfg.provider == SyncProvider.OFF) {
        if (manual) _state.update { it.copy(message = "Choose Immich or WebDAV to enable sync", error = null) }
        return false
      }
      val urlError = validateServerUrl(cfg.serverUrl)
      if (urlError != null) {
        _state.update { it.copy(error = urlError, message = null) }
        return false
      }
      if (cfg.wifiAndChargingOnly && !isWifiAndCharging()) {
        if (manual) {
          _state.update { it.copy(message = "Waiting for Wi-Fi and charger (or turn off that requirement)", error = null) }
        }
        return false
      }
      val lib = library()
      if (lib == null) {
        if (manual) _state.update { it.copy(error = "Clip library unavailable", message = null) }
        return false
      }
      val secret = secrets.get(SECRET_KEY).orEmpty()
      if (cfg.provider == SyncProvider.IMMICH && secret.isBlank()) {
        _state.update { it.copy(error = "Immich requires an API key", message = null) }
        return false
      }
      val ledgerFile = File(lib.rootPath, LEDGER_FILE)
      val uploaded = withContext(Dispatchers.IO) { readLedger(ledgerFile) }.toMutableSet()
      val verified =
        withContext(Dispatchers.IO) {
          lib.clips().filter { !it.edited && it.sha256Hex.isNotBlank() && File(it.path).isFile }
        }
      val pending = verified.filterNot { it.id in uploaded }
      if (pending.isEmpty()) {
        _state.update {
          it.copy(
            running = false,
            uploadedCount = uploaded.size,
            pendingCount = 0,
            error = null,
            message = if (verified.isEmpty()) "No verified clips to sync yet" else "All ${verified.size} verified clips are synced",
          )
        }
        return true
      }
      _state.update {
        it.copy(running = true, uploadedCount = uploaded.size, pendingCount = pending.size, error = null, message = "Syncing ${pending.size} clips…")
      }
      var newlyUploaded = 0
      var remaining = pending.size
      var paused = false
      for (clip in pending) {
        if (cfg.wifiAndChargingOnly && !isWifiAndCharging()) {
          paused = true
          _state.update { it.copy(message = "Paused until Wi-Fi and charger return", pendingCount = remaining) }
          break
        }
        val file = File(clip.path)
        if (!file.isFile) continue
        when (cfg.provider) {
          SyncProvider.IMMICH -> uploadImmich(cfg.serverUrl, secret, clip, file)
          SyncProvider.WEBDAV -> uploadWebDav(cfg.serverUrl, cfg.username, secret, clip, file)
          SyncProvider.OFF -> break
        }
        uploaded += clip.id
        newlyUploaded++
        remaining--
        withContext(Dispatchers.IO) { writeLedger(ledgerFile, uploaded) }
        _state.update {
          it.copy(uploadedCount = uploaded.size, pendingCount = remaining, message = "Synced $newlyUploaded of ${pending.size}…")
        }
      }
      if (!paused) {
        _state.update {
          it.copy(
            running = false,
            uploadedCount = uploaded.size,
            pendingCount = remaining,
            error = null,
            message = "Uploaded $newlyUploaded clip${if (newlyUploaded == 1) "" else "s"} to ${cfg.provider.label}",
          )
        }
      }
      return true
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      _state.update { it.copy(running = false, error = t.message ?: "Sync failed", message = null) }
      return false
    } finally {
      _state.update { it.copy(running = false) }
      mutex.unlock()
    }
  }

  private suspend fun uploadImmich(serverUrl: String, apiKey: String, clip: LocalClip, file: File) {
    val createdIso = ISO_UTC.format(Instant.ofEpochMilli(clip.startMs))
    val modifiedIso = ISO_UTC.format(Instant.ofEpochMilli(file.lastModified()))
    val resp =
      http.post("$serverUrl/api/assets") {
        header("x-api-key", apiKey)
        header(HttpHeaders.Accept, "application/json")
        setBody(
          MultiPartFormDataContent(
            formData {
              append("deviceAssetId", "dashlink-${clip.id}")
              append("deviceId", deviceId())
              append("fileCreatedAt", createdIso)
              append("fileModifiedAt", modifiedIso)
              append(
                "assetData",
                InputProvider(size = file.length()) { FileInputStream(file).asSource().buffered() },
                Headers.build {
                  append(HttpHeaders.ContentType, "video/mp4")
                  val safeFilename = file.name.replace("\\", "_").replace("\"", "_")
                  append(HttpHeaders.ContentDisposition, "filename=\"$safeFilename\"")
                },
              )
            }
          )
        )
      }
    val code = resp.status.value
    if (code !in setOf(200, 201, 409)) {
      throw IllegalStateException("Immich rejected ${file.name} (HTTP $code)")
    }
  }

  private suspend fun uploadWebDav(serverUrl: String, username: String, secret: String, clip: LocalClip, file: File) {
    val camDir = encodeSegment(LibraryNames.safe(clip.dashcamName))
    val dayDir = DAY_FMT.format(Instant.ofEpochMilli(clip.startMs).atZone(ZoneId.systemDefault()))
    val fileSeg = encodeSegment(file.name)
    val auth = webDavAuthHeader(username, secret)
    mkcol("$serverUrl/$camDir", auth)
    mkcol("$serverUrl/$camDir/$dayDir", auth)
    val resp =
      http.put("$serverUrl/$camDir/$dayDir/$fileSeg") {
        if (auth != null) header(HttpHeaders.Authorization, auth)
        setBody(
          object : OutgoingContent.WriteChannelContent() {
            override val contentType: ContentType = ContentType("video", "mp4")
            override val contentLength: Long = file.length()

            override suspend fun writeTo(channel: ByteWriteChannel) {
              withContext(Dispatchers.IO) {
                FileInputStream(file).use { input ->
                  val buf = ByteArray(64 * 1024)
                  while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    channel.writeFully(buf, 0, n)
                  }
                }
              }
            }
          }
        )
      }
    val code = resp.status.value
    if (code !in setOf(200, 201, 204)) {
      throw IllegalStateException("WebDAV rejected ${file.name} (HTTP $code)")
    }
  }

  private suspend fun mkcol(url: String, auth: String?) {
    runCatching {
      http.request(url) {
        method = HttpMethod("MKCOL")
        if (auth != null) header(HttpHeaders.Authorization, auth)
      }
    }
  }

  private fun webDavAuthHeader(username: String, secret: String): String? =
    when {
      username.isNotBlank() -> "Basic ${Base64.encode("$username:$secret".encodeToByteArray())}"
      secret.isNotBlank() -> "Bearer $secret"
      else -> null
    }

  private fun loadConfig(): SyncConfig {
    val rawProvider = settings.getString(KEY_PROVIDER, SyncProvider.OFF.name)
    val prov = SyncProvider.entries.find { it.name == rawProvider } ?: SyncProvider.OFF
    val url = settings.getString(KEY_URL, "")
    val user = settings.getString(KEY_USER, "")
    val wifiCharging = settings.getBoolean(KEY_WIFI_CHARGING, true)
    val hasCred = !secrets.get(SECRET_KEY).isNullOrBlank()
    return SyncConfig(prov, url, user, wifiCharging, hasCred)
  }

  private fun readLedger(file: File): Set<String> =
    if (!file.isFile) emptySet()
    else runCatching { file.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())

  private fun writeLedger(file: File, ids: Set<String>) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.writeText(ids.sorted().joinToString("\n"))
    runCatching { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
      .onFailure { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
  }

  private fun encodeSegment(raw: String): String = URLEncoder.encode(raw, Charsets.UTF_8.name()).replace("+", "%20")

  private fun validateServerUrl(raw: String): String? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return "Invalid server URL"
    if (uri.scheme !in setOf("http", "https")) return "Server URL must start with http:// or https://"
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return "Server URL is missing a host"
    if (uri.rawUserInfo != null) return "Do not put credentials in the URL; use the key/token field"
    if (uri.rawQuery != null || uri.rawFragment != null) return "Server URL cannot contain query parameters or fragments"
    val addr = runCatching { InetAddress.getByName(host) }.getOrNull()
    if (addr != null && (addr.isLinkLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress)) {
      return "Disallowed server host ($host)"
    }
    return null
  }

  private companion object {
    const val KEY_PROVIDER = "sync_provider"
    const val KEY_URL = "sync_server_url"
    const val KEY_USER = "sync_username"
    const val KEY_WIFI_CHARGING = "sync_wifi_charging"
    const val SECRET_KEY = "self-hosted-sync-secret"
    const val LEDGER_FILE = ".dashlink-synced-ids"
    val ISO_UTC: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC)
    val DAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
  }
}
