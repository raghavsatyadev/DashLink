package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.appkit.updater.AppUpdate
import io.github.raghavsatyadev.appkit.updater.AppUpdateState
import io.github.raghavsatyadev.appkit.updater.AppUpdates
import io.github.raghavsatyadev.appkit.updater.AssetSelectors
import io.github.raghavsatyadev.appkit.updater.GitHubReleasesClient
import io.github.raghavsatyadev.appkit.updater.ReleaseAsset
import io.github.raghavsatyadev.appkit.updater.SemVer
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * GitHub Releases self-updater for DashLink Desktop (`raghavsatyadev/DashLink`).
 * Downloads the OS-matched installer (`.msi`/`.exe` on Windows, `.dmg` on macOS, `.deb` on Linux)
 * with SHA-256 verification via [GitHubReleasesClient] and opens it via the OS shell.
 */
class DesktopGitHubUpdater(
  override val currentVersion: String,
  private val cacheDir: File,
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AppUpdates {
  private val client =
    GitHubReleasesClient(
      owner = "raghavsatyadev",
      repo = "DashLink",
      userAgent = "DashLink-Desktop/$currentVersion",
      assetSelector = desktopAssetSelector(),
    )

  private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
  override val state: StateFlow<AppUpdateState> = _state.asStateFlow()

  private var offer: AppUpdate? = null
  private var job: Job? = null
  @Volatile private var showResult = false

  override fun check(manual: Boolean) {
    val busy = job?.isActive == true
    if (manual) {
      showResult = true
      _state.value = AppUpdateState.Checking
    }
    if (busy) return
    job =
      scope.launch {
        val result = runCatching { client.latestRelease() }
        val err = result.exceptionOrNull()
        if (err is CancellationException) throw err
        if (err != null) {
          DiagnosticsManager.log(LogLevel.WARN, "DesktopUpdater", "Release check failed", err)
        }
        coroutineContext.ensureActive()
        val latest = result.getOrNull()
        val isNewer = latest != null && SemVer.isNewerVersion(latest.tag, currentVersion)
        val newer = latest?.takeIf { isNewer && it.hasAsset }
        offer = newer
        val wasManual = showResult
        showResult = false
        _state.value =
          when {
            newer != null -> AppUpdateState.Available(newer.version, newer.releaseNotes, newer)
            !wasManual -> AppUpdateState.Idle
            result.isFailure -> AppUpdateState.Failed(err?.message)
            isNewer -> AppUpdateState.Failed("No installer for this desktop platform was attached to ${latest.tag}")
            else -> AppUpdateState.UpToDate(currentVersion)
          }
      }
  }

  override fun install() {
    val update = offer ?: return
    if (job?.isActive == true) return
    job =
      scope.launch {
        try {
          cacheDir.mkdirs()
          val fileName = update.assetName ?: "DashLink-${update.version}${defaultSuffix()}"
          val target = File(cacheDir, fileName)
          _state.value = AppUpdateState.Downloading(update.version, null)
          client.download(update, target.absolutePath) { progress ->
            _state.update {
              if (it is AppUpdateState.Downloading) AppUpdateState.Downloading(update.version, progress)
              else it
            }
          }
          coroutineContext.ensureActive()
          launchInstaller(target, update.tag)
          _state.value = AppUpdateState.Idle
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          DiagnosticsManager.log(LogLevel.WARN, "DesktopUpdater", "Update download/launch failed", e)
          _state.value = AppUpdateState.Failed(e.message)
        }
      }
  }

  override fun dismiss() {
    showResult = false
    job?.cancel()
    job = null
    _state.value = AppUpdateState.Idle
  }

  private fun launchInstaller(file: File, tag: String) {
    if (Desktop.isDesktopSupported()) {
      val desktop = Desktop.getDesktop()
      if (desktop.isSupported(Desktop.Action.OPEN)) {
        desktop.open(file)
        return
      }
      if (desktop.isSupported(Desktop.Action.BROWSE)) {
        desktop.browse(URI("https://github.com/raghavsatyadev/DashLink/releases/tag/$tag"))
        return
      }
    }
    error("Installer saved to ${file.absolutePath}; open it to finish updating.")
  }

  private companion object {
    fun desktopAssetSelector(): (List<ReleaseAsset>) -> ReleaseAsset? {
      val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
      return when {
        "win" in os -> AssetSelectors.bySuffix(".msi", ".exe")
        "mac" in os || "darwin" in os -> AssetSelectors.bySuffix(".dmg", ".pkg")
        else -> AssetSelectors.bySuffix(".deb", ".AppImage")
      }
    }

    fun defaultSuffix(): String {
      val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
      return when {
        "win" in os -> ".msi"
        "mac" in os || "darwin" in os -> ".dmg"
        else -> ".deb"
      }
    }
  }
}
