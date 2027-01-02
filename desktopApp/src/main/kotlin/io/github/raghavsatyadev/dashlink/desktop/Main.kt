package io.github.raghavsatyadev.dashlink.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import io.github.raghavsatyadev.appkit.desktop.tray.TrayFlyoutIcons
import io.github.raghavsatyadev.appkit.desktop.tray.TrayFlyoutWindow
import io.github.raghavsatyadev.appkit.desktop.tray.TrayIcon
import io.github.raghavsatyadev.appkit.desktop.tray.TrayMenuItem
import io.github.raghavsatyadev.appkit.desktop.tray.enableWindowsDarkAppMode
import io.github.raghavsatyadev.appkit.desktop.window.AppWindowFrame
import io.github.raghavsatyadev.appkit.desktop.window.SingleInstance
import io.github.raghavsatyadev.appkit.desktop.window.StartupLog
import io.github.raghavsatyadev.appkit.diagnostics.DesktopDiagnosticsPlatform
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsConfig
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.dashlink.App
import io.github.raghavsatyadev.dashlink.AppPlatform
import io.github.raghavsatyadev.dashlink.desktop.editor.FfmpegExporter
import io.github.raghavsatyadev.dashlink.desktop.editor.YuNetFaceDetector
import io.github.raghavsatyadev.dashlink.desktopPrefs
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashLinkTheme
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * DashLink for the PC: always a Client. Closing the window keeps it in the tray so offloads can
 * finish; Quit in the tray menu stops it. `-Ddashlink.variant=dev` runs beside the
 * installed app with its own name, prefs and single-instance lock.
 */
fun main() {
  enableWindowsDarkAppMode()
  val dev = System.getProperty("dashlink.variant") != "prod"
  val name = if (dev) "DashLink [D]" else "DashLink"
  val visible = MutableStateFlow(true)
  val dataDir = File(System.getProperty("user.home"), if (dev) ".dashlink-dev" else ".dashlink")
  if (!SingleInstance(File(dataDir, "instance")).acquire(onShow = { visible.value = true })) exitProcess(0)
  // jpackage sets the version in the installed app; a Gradle run reads -Ddashlink.version.
  val version =
    System.getProperty("jpackage.app-version")
      ?: System.getProperty("dashlink.version")
      ?: "0.1.12"
  DiagnosticsManager.initialize(
    DiagnosticsConfig("DashLink", version, "raghavsatyadev/DashLink"),
    DesktopDiagnosticsPlatform(name),
  )
  val prefs = desktopPrefs(dev)
  val link = desktopLink(dataDir, dev)
  val quits = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  var notify: (String, String) -> Unit = { _, _ -> }
  val offload = desktopOffload(link, dev) { title, body -> notify(title, body) }
  val sync = desktopSync(dataDir, dev, link, offload)
  val apkPush = DesktopApkPusher(link)
  val updates = DesktopGitHubUpdater(currentVersion = version, cacheDir = File(dataDir, "updates"))
  val exporter = FfmpegExporter()
  val faceDetector = YuNetFaceDetector.create()
  val tray =
    TrayIcon.create(
      tooltip = name,
      menu =
        listOf(
          TrayMenuItem("Open $name", TrayFlyoutIcons.OpenWindow) { visible.value = true },
          TrayMenuItem("Download clips now", DashIcons.Download) { offload.startAll() },
          TrayMenuItem("Quit", TrayFlyoutIcons.Quit, dividerBefore = true) { quits.tryEmit(Unit) },
        ),
      windowClass = if (dev) "dashlink.dev.tray" else "dashlink.tray",
      onOpen = { visible.value = true },
    )
  if (!tray.available) visible.value = true
  notify = { title, body -> if (tray.available) tray.notify(title, body, sound = false) }
  val icon = appIcon()
  try {
    application(exitProcessOnExit = false) {
      val shown by visible.collectAsState()
      val menuRequest by tray.menuRequests.collectAsState()
      val theme by prefs.theme.collectAsState()
      var toldAboutTray by remember { mutableStateOf(false) }
      LaunchedEffect(Unit) { quits.collect { exitApplication() } }

      menuRequest?.let { request ->
        TrayFlyoutWindow(
          request = request,
          items = tray.menuItems,
          onDismiss = tray::dismissMenu,
          title = name,
          theme = { content -> DashLinkTheme(mode = theme, content = content) },
        )
      }

      Window(
        onCloseRequest = {
          if (tray.available) {
            visible.value = false
            if (!toldAboutTray) {
              toldAboutTray = true
              tray.notify("$name is still running", "Quit from the tray icon.", sound = false)
            }
          } else {
            exitApplication()
          }
        },
        visible = shown,
        title = name,
        icon = icon,
        state = rememberWindowState(size = remember { initialWindowSize(1100, 800) }),
      ) {
        LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(900, 620) }
        LaunchedEffect(shown) {
          if (shown) {
            window.isMinimized = false
            window.toFront()
            window.requestFocus()
          }
        }
        // AppKit's title bar reads the surrounding MaterialTheme, so it needs the app theme too.
        DashLinkTheme(mode = theme) {
          AppWindowFrame(title = name, icon = icon, dark = theme.isDark) {
            App(
              platform = AppPlatform.Desktop,
              prefs = prefs,
              versionName = version,
              updates = updates,
              onFirstContent = { StartupLog.firstContentDrawn() },
              wrapTheme = false,
              link = link,
              offloadHub = offload,
              exporter = exporter,
              faceDetector = faceDetector,
              sync = sync,
              apkPush = apkPush,
            )
          }
        }
      }
    }
  } finally {
    tray.close()
  }
  exitProcess(0)
}

private fun initialWindowSize(preferredWidth: Int, preferredHeight: Int): DpSize {
  val usable =
    runCatching {
        val gc = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val bounds = gc.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        (bounds.width - insets.left - insets.right) to (bounds.height - insets.top - insets.bottom)
      }
      .getOrNull()
  if (usable == null || usable.first <= 0 || usable.second <= 0) {
    return DpSize(preferredWidth.dp, preferredHeight.dp)
  }
  return DpSize(
    width = preferredWidth.coerceAtMost(usable.first).dp,
    height = preferredHeight.coerceAtMost(usable.second).dp,
  )
}

private fun appIcon(): Painter? =
  Thread.currentThread().contextClassLoader.getResourceAsStream("app_icon.png")?.use {
    BitmapPainter(loadImageBitmap(it))
  }
