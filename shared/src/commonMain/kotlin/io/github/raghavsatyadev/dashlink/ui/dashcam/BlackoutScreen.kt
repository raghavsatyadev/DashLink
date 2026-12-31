package io.github.raghavsatyadev.dashlink.ui.dashcam

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyButton
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.dashlink.recording.DashcamState
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.delay

/** How long a tap keeps the HUD up before the screen goes back to black. */
const val BLACKOUT_HUD_MS = 10_000L

/** Holding the screen this long opens re-pair (hidden: no visible control on the black screen). */
const val BLACKOUT_REPAIR_HOLD_MS = 10_000L

/** The REC dot jumps to a new spot this often so no OLED pixel stays lit. */
const val BLACKOUT_DOT_MOVE_MS = 60_000L

/** What the HUD shows over the black screen. */
data class BlackoutHud(
  val recording: Boolean,
  val elapsed: String,
  val state: String,
  val storage: String,
  val temperature: String,
  val link: String,
  /** Warning or fault to read out (no camera, storage full); blank when all is well. */
  val message: String = "",
)

/** HUD text for [status] at wall-clock [nowMs]. Phase 3 fills in the Companion link. */
fun blackoutHud(status: RecordingStatus, nowMs: Long, link: String = "Not paired yet"): BlackoutHud =
  BlackoutHud(
    recording = status.state.recording,
    elapsed = if (status.sessionStartEpochMs > 0) DashFormat.elapsed(nowMs - status.sessionStartEpochMs) else "--:--",
    state = status.state.label,
    storage = DashFormat.storage(status.storage),
    temperature = DashFormat.temperature(status.batteryTempC),
    link = link,
    message =
      status.message.ifBlank {
        if (status.storage.eventsOverCap) "Locked events are over their share: offload them" else ""
      },
  )

/**
 * The recording root: true #000000 (OLED pixels off) and a 4 dp REC dot at [dot] (fractions of the
 * screen; red while recording, grey while paused). A tap calls [onTap]; holding for
 * [BLACKOUT_REPAIR_HOLD_MS] calls [onLongHold]. [hudVisible] shows the status HUD.
 */
@Composable
fun BlackoutScreen(
  hudVisible: Boolean,
  hud: BlackoutHud,
  dot: Pair<Float, Float>,
  onTap: () -> Unit,
  onLongHold: () -> Unit,
  onOpenStatus: () -> Unit,
  modifier: Modifier = Modifier,
  showLauncherExit: Boolean = false,
  onOpenDefaultLauncher: () -> Unit = {},
) {
  val tap by rememberUpdatedState(onTap)
  val hold by rememberUpdatedState(onLongHold)
  val a11yDescription =
    if (hud.recording) "Dashcam recording, ${hud.state}" else "Dashcam ${hud.state}"
  BoxWithConstraints(
    modifier
      .fillMaxSize()
      .background(Color.Black)
      .semantics {
        contentDescription = a11yDescription
        onClick(label = "Show status") {
          tap()
          true
        }
        customActions =
          listOf(
            CustomAccessibilityAction(label = "Pair again") {
              hold()
              true
            }
          )
      }
      .pointerInput(Unit) {
      awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        // Released (or slid off) before the hold time is a tap; still down after it is a hold.
        var released = false
        val finished = withTimeoutOrNull(BLACKOUT_REPAIR_HOLD_MS) { waitForUpOrCancellation().also { released = true } }
        if (released) {
          if (finished != null) tap()
        } else {
          hold()
          waitForUpOrCancellation()
        }
      }
    }
  ) {
    Box(
      Modifier.offset(x = maxWidth * dot.first, y = maxHeight * dot.second)
        .size(4.dp)
        .background(if (hud.recording) RecRed else Color(0xFF5A5A5A), CircleShape)
    )
    AnimatedVisibility(
      visible = hudVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.Center),
    ) {
      BlackoutHudPanel(hud, onOpenStatus, showLauncherExit, onOpenDefaultLauncher)
    }
  }
}

@Composable
private fun BlackoutHudPanel(
  hud: BlackoutHud,
  onOpenStatus: () -> Unit,
  showLauncherExit: Boolean,
  onOpenDefaultLauncher: () -> Unit,
) {
  Column(
    Modifier.padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box(Modifier.size(12.dp).background(if (hud.recording) RecRed else Color.Gray, CircleShape))
      val title = if (hud.recording) "REC ${hud.elapsed}" else hud.state
      Text(title, color = Color.White, style = MaterialTheme.typography.headlineMedium)
    }
    Text(
      "${hud.storage} · ${hud.temperature} · ${hud.link}",
      color = Color.White.copy(alpha = 0.75f),
      style = MaterialTheme.typography.bodyLarge,
    )
    if (hud.message.isNotBlank()) {
      Text(hud.message, color = Color(0xFFFFB4A9), style = MaterialTheme.typography.bodyLarge)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      EnergyButton(onClick = onOpenStatus) { Text("Status") }
      if (showLauncherExit) {
        EnergySecondaryButton(onClick = onOpenDefaultLauncher) { Text("Phone home") }
      }
    }
  }
}

/**
 * Stateful shell: a tap wakes the HUD for [BLACKOUT_HUD_MS]; the dot jumps every
 * [BLACKOUT_DOT_MOVE_MS]; [setBlackoutWindow] dims the panel and keeps it on while shown.
 */
@Composable
fun BlackoutRoute(
  status: RecordingStatus,
  setBlackoutWindow: (Boolean) -> Unit,
  onOpenStatus: () -> Unit,
  onOpenRepair: () -> Unit,
  linkLabel: String = "Not paired yet",
  showLauncherExit: Boolean = false,
  onOpenDefaultLauncher: () -> Unit = {},
) {
  var wakes by remember { mutableIntStateOf(0) }
  var visible by remember { mutableStateOf(false) }
  var dot by remember { mutableStateOf(randomDot()) }
  var now by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
  DisposableEffect(Unit) {
    setBlackoutWindow(true)
    onDispose { setBlackoutWindow(false) }
  }
  LaunchedEffect(Unit) {
    while (true) {
      delay(BLACKOUT_DOT_MOVE_MS)
      dot = randomDot()
    }
  }
  LaunchedEffect(wakes) {
    if (wakes == 0) return@LaunchedEffect
    visible = true
    delay(BLACKOUT_HUD_MS)
    visible = false
  }
  // Tick the elapsed clock only while the HUD is up.
  LaunchedEffect(visible) {
    while (visible) {
      now = Clock.System.now().toEpochMilliseconds()
      delay(1_000)
    }
  }
  BlackoutScreen(
    hudVisible = visible,
    hud = blackoutHud(status, now, link = linkLabel),
    dot = dot,
    onTap = { wakes++ },
    onLongHold = onOpenRepair,
    onOpenStatus = onOpenStatus,
    showLauncherExit = showLauncherExit,
    onOpenDefaultLauncher = onOpenDefaultLauncher,
  )
}

private fun randomDot(): Pair<Float, Float> = Random.nextFloat() * 0.84f + 0.08f to Random.nextFloat() * 0.88f + 0.06f

private val previewStatus =
  RecordingStatus(state = DashcamState.DRIVING, sessionStartEpochMs = 1, batteryTempC = 41f, batteryPercent = 87)

private val sampleBlackoutHud = blackoutHud(previewStatus, nowMs = 1 + 5_047_000).copy(storage = "38.4 GB / 64.0 GB")

// Blackout is always black: the "light" preview proves the theme never leaks into it.
@Preview
@Composable
private fun BlackoutIdlePreview() =
  DashPreview(dark = false) { BlackoutScreen(false, sampleBlackoutHud, 0.5f to 0.5f, {}, {}, {}) }

@Preview
@Composable
private fun BlackoutHudPreview() =
  DashPreview(dark = true) { BlackoutScreen(true, sampleBlackoutHud, 0.3f to 0.7f, {}, {}, {}, showLauncherExit = true) }

@Preview
@Composable
private fun BlackoutPausedPreview() =
  DashPreview(dark = true) {
    val paused = previewStatus.copy(state = DashcamState.PAUSED_THERMAL, batteryTempC = 50f, message = "Cooling down")
    BlackoutScreen(true, blackoutHud(paused, 0), 0.7f to 0.2f, {}, {}, {})
  }
