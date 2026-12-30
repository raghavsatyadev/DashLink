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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.io.FileInputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Optional self-hosted home Wi-Fi sync engine for verified offloaded clips and their GPS/speed
 * telemetry sidecars (Immich or WebDAV).
 * - Zero forced cloud: does nothing while [SyncProvider.OFF].
 * - Credentials (`apiKeyOrToken`) live strictly in [secrets] (Keystore / DPAPI), never in prefs/Room.
 * - Tracks uploaded video and sidecar keys in `<libraryRoot>/.dashlink-synced-ids` so each file
 *   uploads once, late sidecars upload without re-sending the video, and local files are never deleted.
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

  /** Automatically kicks off a background sync after any dashcam offload finishes when configured. */
  fun watchOffloadHub(states: StateFlow<Map<String, OffloadState>>): Job =
    scope.launch {
      val wasRunning = mutableMapOf<String, Boolean>()
      states.collect { map ->
        var trigger = false
        for ((id, st) in map) {
          if (wasRunning[id] == true && !st.running && st.done > 0) trigger = true
          wasRunning[id] = st.running
        }
        wasRunning.keys.retainAll(map.keys)
        if (trigger && _config.value.provider != SyncProvider.OFF) sync(manual = false)
      }
    }

  override fun saveConfig(
    provider: SyncProvider, serverUrl: String, username: String, wifiAndChargingOnly: Boolean, apiKeyOrToken: String?,
  ) {
    val cleanUrl = serverUrl.trim().trimEnd('/')
    val cleanUser = username.trim().replace("\r", "").replace("\n", "")
    val cleanSecret = apiKeyOrToken?.trim()?.replace("\r", "")?.replace("\n", "")?.takeIf { it.isNotEmpty() }
    if (provider == SyncProvider.OFF) {
      persistConfig(provider, cleanUrl, cleanUser, wifiAndChargingOnly, cleanSecret, "Sync turned off"); return
    }
    SyncTelemetry.validateServerUrl(cleanUrl)?.let { err -> _state.update { it.copy(error = err, message = null) }; return }
    val effectiveSecret = cleanSecret ?: secrets.get(SECRET_KEY)?.trim().orEmpty()
    if (_state.value.verifying) return
    scope.launch {
      _state.update { it.copy(verifying = true, error = null, message = null) }
      val verifyError = SyncCredentialVerifier.verify(http, provider, cleanUrl, cleanUser, effectiveSecret)
      if (verifyError != null) {
        _state.update { it.copy(verifying = false, error = verifyError, message = null) }; return@launch
      }
      persistConfig(provider, cleanUrl, cleanUser, wifiAndChargingOnly, cleanSecret, "Sync credentials verified and saved")
    }
  }

  private fun persistConfig(
    provider: SyncProvider, cleanUrl: String, cleanUser: String, wifiAndChargingOnly: Boolean, cleanSecret: String?, statusMessage: String,
  ) {
    val prev = _config.value.provider
    if (prev != SyncProvider.OFF && provider != prev && settings.getString(KEY_LEGACY_PROVIDER, "").isBlank()) {
      settings.putString(KEY_LEGACY_PROVIDER, prev.name)
    }
    settings.putString(KEY_PROVIDER, provider.name); settings.putString(KEY_URL, cleanUrl)
    settings.putString(KEY_USER, cleanUser); settings.putBoolean(KEY_WIFI_CHARGING, wifiAndChargingOnly)
    if (cleanSecret != null) secrets.put(SECRET_KEY, cleanSecret)
    _config.value = SyncConfig(provider, cleanUrl, cleanUser, wifiAndChargingOnly, !secrets.get(SECRET_KEY).isNullOrBlank())
    _state.update { it.copy(verifying = false, error = null, message = statusMessage) }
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
      val urlError = SyncTelemetry.validateServerUrl(cfg.serverUrl)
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
      val ledgerFile = File(lib.rootPath, SyncLedger.LEDGER_FILE)
      val uploaded = withContext(Dispatchers.IO) { SyncLedger.readLedger(ledgerFile) }.toMutableSet()
      val allClips = withContext(Dispatchers.IO) { lib.clips() }
      val legacyProvider =
        settings.getString(KEY_LEGACY_PROVIDER, "").let { raw ->
          SyncProvider.entries.find { it.name == raw && it != SyncProvider.OFF }
        } ?: cfg.provider
      val migratedLegacy = SyncLedger.migrateLegacyVideoKeys(uploaded, legacyProvider)
      val migratedFolders = SyncLedger.migrateToFolderScopedKeys(uploaded, allClips)
      if (migratedLegacy || migratedFolders) {
        withContext(Dispatchers.IO) {
          SyncLedger.backupOnce(ledgerFile)
          SyncLedger.writeLedger(ledgerFile, uploaded)
        }
      }
      val verified =
        withContext(Dispatchers.IO) {
          allClips.filter { !it.edited && it.sha256Hex.isNotBlank() && File(it.path).isFile }
        }
      val pending =
        withContext(Dispatchers.IO) {
          verified.mapNotNull { clip ->
            val file = File(clip.path)
            val needVideo = SyncLedger.videoKey(cfg.provider, clip.dashcamName, clip.id) !in uploaded
            val pendingSidecars =
              SyncTelemetry.findSidecars(file).filter {
                SyncLedger.sidecarKey(cfg.provider, clip.dashcamName, clip.id, it.kind) !in uploaded
              }
            if (needVideo || pendingSidecars.isNotEmpty()) {
              ClipSyncWork(clip, file, needVideo, pendingSidecars)
            } else {
              null
            }
          }
        }
      val syncedBefore = verified.size - pending.size
      if (pending.isEmpty()) {
        _state.update {
          it.copy(
            running = false,
            uploadedCount = syncedBefore,
            pendingCount = 0,
            error = null,
            message =
              if (verified.isEmpty()) "No verified clips to sync yet"
              else "All ${verified.size} verified clips and GPS/speed files are synced",
          )
        }
        return true
      }
      _state.update {
        it.copy(
          running = true,
          uploadedCount = syncedBefore,
          pendingCount = pending.size,
          error = null,
          message = "Syncing ${pending.size} clip${if (pending.size == 1) "" else "s"} and GPS/speed files…",
        )
      }
      var newlySynced = 0
      var unresolvedMetadata = 0
      var remaining = pending.size
      var paused = false
      for (item in pending) {
        if (cfg.wifiAndChargingOnly && !isWifiAndCharging()) {
          paused = true
          _state.update { it.copy(message = "Paused until Wi-Fi and charger return", pendingCount = remaining) }
          break
        }
        if (!item.file.isFile) {
          remaining--
          continue
        }
        val completed =
          when (cfg.provider) {
            SyncProvider.IMMICH -> syncImmichClip(cfg.serverUrl, secret, item, uploaded, ledgerFile)
            SyncProvider.WEBDAV -> syncWebDavClip(cfg.serverUrl, cfg.username, secret, item, uploaded, ledgerFile)
            SyncProvider.OFF -> break
          }
        if (completed) {
          newlySynced++
          remaining--
          _state.update {
            it.copy(
              uploadedCount = syncedBefore + newlySynced,
              pendingCount = remaining,
              message = "Synced $newlySynced of ${pending.size}…",
            )
          }
        } else {
          unresolvedMetadata++
        }
      }
      if (!paused) {
        val lookupError =
          if (unresolvedMetadata > 0) {
            "Could not find $unresolvedMetadata clip${if (unresolvedMetadata == 1) "" else "s"} on ${cfg.provider.label} to attach GPS/speed metadata"
          } else {
            null
          }
        _state.update {
          it.copy(
            running = false,
            uploadedCount = syncedBefore + newlySynced,
            pendingCount = remaining,
            error = lookupError,
            message =
              if (newlySynced > 0 || lookupError == null) {
                "Synced $newlySynced clip${if (newlySynced == 1) "" else "s"} to ${cfg.provider.label}"
              } else {
                null
              },
          )
        }
      }
      return unresolvedMetadata == 0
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

  private data class ClipSyncWork(
    val clip: LocalClip,
    val file: File,
    val needVideo: Boolean,
    val pendingSidecars: List<SidecarFile>,
  )

  private suspend fun syncImmichClip(
    serverUrl: String,
    apiKey: String,
    item: ClipSyncWork,
    uploaded: MutableSet<String>,
    ledgerFile: File,
  ): Boolean {
    var assetId: String? = null
    if (item.needVideo) {
      assetId = uploadImmichVideo(serverUrl, apiKey, item.clip, item.file)
      uploaded += SyncLedger.videoKey(SyncProvider.IMMICH, item.clip.dashcamName, item.clip.id)
      withContext(Dispatchers.IO) { SyncLedger.writeLedger(ledgerFile, uploaded) }
    }
    val presentSidecars = item.pendingSidecars.filter { it.file.isFile && it.file.length() > 0L }
    if (presentSidecars.isEmpty()) return true
    val summary =
      withContext(Dispatchers.IO) { SyncTelemetry.parseSummary(SyncTelemetry.findSidecars(item.file)) }
    if (summary == null) {
      presentSidecars.forEach { uploaded += SyncLedger.sidecarKey(SyncProvider.IMMICH, item.clip.dashcamName, item.clip.id, it.kind) }
      withContext(Dispatchers.IO) { SyncLedger.writeLedger(ledgerFile, uploaded) }
      return true
    }
    val targetId = assetId ?: lookupImmichAssetId(serverUrl, apiKey, item.clip, item.file) ?: return false
    updateImmichMetadata(serverUrl, apiKey, targetId, summary)
    presentSidecars.forEach { uploaded += SyncLedger.sidecarKey(SyncProvider.IMMICH, item.clip.dashcamName, item.clip.id, it.kind) }
    withContext(Dispatchers.IO) { SyncLedger.writeLedger(ledgerFile, uploaded) }
    return true
  }

  private suspend fun uploadImmichVideo(serverUrl: String, apiKey: String, clip: LocalClip, file: File): String? {
    val createdIso = ISO_UTC.format(Instant.ofEpochMilli(clip.startMs))
    val modifiedIso = ISO_UTC.format(Instant.ofEpochMilli(file.lastModified()))
    val resp =
      http.post("$serverUrl/api/assets") {
        header("x-api-key", apiKey)
        header(HttpHeaders.Accept, "application/json")
        setBody(
          MultiPartFormDataContent(
            formData {
              append("deviceAssetId", "dashlink-${LibraryNames.safe(clip.dashcamName)}-${clip.id}")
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
    return SyncTelemetry.parseImmichAssetId(resp.bodyAsText())
  }

  private suspend fun lookupImmichAssetId(serverUrl: String, apiKey: String, clip: LocalClip, file: File): String? {
    val sha1 = withContext(Dispatchers.IO) { SyncTelemetry.sha1Base64(file) }
    val resp =
      http.post("$serverUrl/api/assets/bulk-upload-check") {
        header("x-api-key", apiKey)
        header(HttpHeaders.Accept, "application/json")
        contentType(ContentType.Application.Json)
        setBody(SyncTelemetry.buildImmichBulkCheckBody(clip.id, sha1))
      }
    val code = resp.status.value
    if (code !in 200..299) {
      throw IllegalStateException("Immich lookup failed for ${file.name} (HTTP $code)")
    }
    return SyncTelemetry.parseBulkCheckAssetId(resp.bodyAsText(), clip.id)
  }

  private suspend fun updateImmichMetadata(
    serverUrl: String,
    apiKey: String,
    assetId: String,
    summary: TelemetrySummary,
  ) {
    val resp =
      http.put("$serverUrl/api/assets") {
        header("x-api-key", apiKey)
        header(HttpHeaders.Accept, "application/json")
        contentType(ContentType.Application.Json)
        setBody(SyncTelemetry.buildImmichUpdateBody(assetId, summary))
      }
    val code = resp.status.value
    if (code !in setOf(200, 204)) {
      throw IllegalStateException("Immich rejected GPS/speed metadata (HTTP $code)")
    }
  }

  private suspend fun syncWebDavClip(
    serverUrl: String,
    username: String,
    secret: String,
    item: ClipSyncWork,
    uploaded: MutableSet<String>,
    ledgerFile: File,
  ): Boolean {
    val camDir = SyncTelemetry.encodeSegment(LibraryNames.safe(item.clip.dashcamName))
    val dayDir = DAY_FMT.format(Instant.ofEpochMilli(item.clip.startMs).atZone(ZoneId.systemDefault()))
    val auth = SyncTelemetry.webDavAuthHeader(username, secret)
    val dirUrl = "$serverUrl/$camDir/$dayDir"
    mkcol("$serverUrl/$camDir", auth)
    mkcol(dirUrl, auth)
    if (item.needVideo) {
      uploadWebDavFile(dirUrl, auth, item.file, ContentType("video", "mp4"))
      uploaded += SyncLedger.videoKey(SyncProvider.WEBDAV, item.clip.dashcamName, item.clip.id)
      withContext(Dispatchers.IO) { SyncLedger.writeLedger(ledgerFile, uploaded) }
    }
    for (sc in item.pendingSidecars) {
      if (!sc.file.isFile || sc.file.length() <= 0L) continue
      uploadWebDavFile(dirUrl, auth, sc.file, SyncTelemetry.contentTypeFor(sc.kind))
      uploaded += SyncLedger.sidecarKey(SyncProvider.WEBDAV, item.clip.dashcamName, item.clip.id, sc.kind)
      withContext(Dispatchers.IO) { SyncLedger.writeLedger(ledgerFile, uploaded) }
    }
    return true
  }

  private suspend fun uploadWebDavFile(dirUrl: String, auth: String?, file: File, mimeType: ContentType) {
    val fileSeg = SyncTelemetry.encodeSegment(file.name)
    val resp =
      http.put("$dirUrl/$fileSeg") {
        if (auth != null) header(HttpHeaders.Authorization, auth)
        setBody(
          object : OutgoingContent.WriteChannelContent() {
            override val contentType: ContentType = mimeType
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
    runCatching { http.request(url) { method = HttpMethod("MKCOL"); if (auth != null) header(HttpHeaders.Authorization, auth) } }
  }

  private fun loadConfig(): SyncConfig {
    val prov = SyncProvider.entries.find { it.name == settings.getString(KEY_PROVIDER, SyncProvider.OFF.name) } ?: SyncProvider.OFF
    return SyncConfig(
      provider = prov,
      serverUrl = settings.getString(KEY_URL, ""),
      username = settings.getString(KEY_USER, ""),
      wifiAndChargingOnly = settings.getBoolean(KEY_WIFI_CHARGING, true),
      hasCredential = !secrets.get(SECRET_KEY).isNullOrBlank(),
    )
  }

  private companion object {
    const val KEY_PROVIDER = "sync_provider"
    const val KEY_LEGACY_PROVIDER = "sync_legacy_provider"
    const val KEY_URL = "sync_server_url"
    const val KEY_USER = "sync_username"
    const val KEY_WIFI_CHARGING = "sync_wifi_charging"
    const val SECRET_KEY = "self-hosted-sync-secret"
    val ISO_UTC: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC)
    val DAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
  }
}
