package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import io.github.raghavsatyadev.appkit.energy.EnergyGhostButton
import io.github.raghavsatyadev.appkit.energy.EnergyIconButton
import io.github.raghavsatyadev.appkit.energy.EnergyOpenRing
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.appkit.energy.EnergyTextField
import io.github.raghavsatyadev.dashlink.pairing.ClientPairStatus
import io.github.raghavsatyadev.dashlink.pairing.FakeLinkController
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.LivePreviewSurface
import io.github.raghavsatyadev.dashlink.ui.common.PhaseNote
import io.github.raghavsatyadev.dashlink.ui.common.SasCode
import io.github.raghavsatyadev.dashlink.ui.common.tnum
import kotlin.time.Clock
import kotlinx.coroutines.delay

@Composable
fun CompanionWelcomeScreen(
  onAddDashcam: () -> Unit,
  onTrySample: () -> Unit,
  onBack: (() -> Unit)?,
  onSettings: (() -> Unit)? = null,
) {
  DashScaffold(
    title = "DashLink",
    onBack = onBack,
    actions = {
      if (onSettings != null) {
        EnergyIconButton(onClick = onSettings, modifier = Modifier.padding(end = 8.dp)) {
          Icon(DashIcons.Settings, contentDescription = "Settings")
        }
      }
    },
    bottomBar = { ActionBar("Add a dashcam", onAddDashcam, "Try sample", onTrySample) },
  ) {
    HeroText(
      "Your dashcams, from here",
      "Watch live, download clips with checksums, and change settings without touching the mounted phone.",
    )
    InfoCard("One QR, once", "Pair by showing a QR code to the dashcam. It reconnects by itself after that.", icon = DashIcons.Shield)
    InfoCard("Verified downloads", "Every clip is checked before the dashcam is allowed to free its space.", icon = DashIcons.Download)
  }
}

@Preview
@Composable
private fun CompanionWelcomeLightPreview() = DashPreview(dark = false) { CompanionWelcomeScreen({}, {}, null) }

@Preview
@Composable
private fun CompanionWelcomeDarkPreview() = DashPreview(dark = true) { CompanionWelcomeScreen({}, {}, null) }

/** One-time pairing QR (Noise_KXpsk2 invite). Always drawn dark-on-white so any camera reads it. */
@Composable
fun ShowPairQrScreen(
  status: ClientPairStatus,
  onRetry: () -> Unit,
  onBack: () -> Unit,
  onRedeemInvite: ((String) -> Unit)? = null,
  onRefresh: () -> Unit = onRetry,
  nowMsProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
  var invite by remember { mutableStateOf("") }
  val failed = status is ClientPairStatus.Failed || status is ClientPairStatus.Expired
  DashScaffold(
    title = "Pairing code",
    onBack = onBack,
    bottomBar = { if (failed) ActionBar("Make a new code", onRetry, "Cancel", onBack) },
  ) {
    when (status) {
      is ClientPairStatus.ShowingCode -> {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
          Box(Modifier.background(Color.White, RoundedCornerShape(24.dp)).padding(20.dp)) {
            Image(rememberQrCodePainter(status.uri), contentDescription = "Pairing QR code", modifier = Modifier.size(240.dp))
          }
        }
        PairCodeTimer(status.expiresAtMs, nowMsProvider)
        PairCodeActions(status.uri, onRefresh)
        Text(
          "On the dashcam phone, choose Scan code in the setup guide, or Pair device on its home screen. " +
            "Keep this open until it reads a 6-digit code aloud. The code works once, for 10 minutes.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onRedeemInvite != null) {
          // A second Client joins with the owner's signed invite instead of the windshield QR.
          EnergyTextField(
            value = invite,
            onValueChange = { invite = it },
            label = "Have an invite? Paste it here",
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
              EnergyGhostButton(onClick = { onRedeemInvite(invite.trim()) }, enabled = invite.trim().startsWith("dashlink://enroll")) {
                Text("Join")
              }
            },
          )
        }
      }
      ClientPairStatus.Handshaking -> Waiting("Dashcam found", "Checking keys. Keep both devices close.")
      is ClientPairStatus.Failed -> HeroText("Pairing didn't finish", status.reason)
      ClientPairStatus.Expired -> HeroText("This code expired", "Make a new one and show it to the dashcam.")
      else -> Waiting("Preparing a code", "Starting a one-time listener on this device.")
    }
  }
}

/** "Expires in 09:58": ticks once a second; the listener swaps in a fresh code at 00:00. */
@Composable
private fun PairCodeTimer(expiresAtMs: Long, nowMsProvider: () -> Long) {
  var now by remember(expiresAtMs) { mutableLongStateOf(nowMsProvider()) }
  LaunchedEffect(expiresAtMs) {
    while (true) {
      now = nowMsProvider()
      delay(1_000)
    }
  }
  val seconds = ((expiresAtMs - now).coerceAtLeast(0L) + 999L) / 1_000L
  val clock = "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
  Text(
    "Expires in $clock · refreshes automatically",
    style = MaterialTheme.typography.titleSmall.tnum(),
    modifier = Modifier.fillMaxWidth(),
    textAlign = TextAlign.Center,
  )
}

/** Get a new code now, or copy the link to pair without a camera. */
@Composable
private fun PairCodeActions(uri: String, onRefresh: () -> Unit) {
  val clipboard = LocalClipboardManager.current
  var copied by remember { mutableStateOf(false) }
  LaunchedEffect(copied) {
    if (copied) {
      delay(2_000)
      copied = false
    }
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
    EnergySecondaryButton(onClick = onRefresh) {
      Icon(DashIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
      Text("New code")
    }
    EnergySecondaryButton(
      onClick = {
        clipboard.setText(AnnotatedString(uri))
        copied = true
      }
    ) {
      Icon(DashIcons.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
      Text(if (copied) "Copied" else "Copy link")
    }
  }
}

@Composable
private fun Waiting(title: String, body: String) {
  Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    EnergyOpenRing(size = 72.dp)
  }
  HeroText(title, body)
}

private const val PREVIEW_NOW_MS = 1_800_000_000_000L
private val sampleShowing = ClientPairStatus.ShowingCode(FakeLinkController.SAMPLE_URI, PREVIEW_NOW_MS + 598_000L)

@Preview
@Composable
private fun ShowPairQrLightPreview() = DashPreview(dark = false) { ShowPairQrScreen(sampleShowing, {}, {}, nowMsProvider = { PREVIEW_NOW_MS }) }

@Preview
@Composable
private fun ShowPairQrDarkPreview() = DashPreview(dark = true) { ShowPairQrScreen(sampleShowing, {}, {}, nowMsProvider = { PREVIEW_NOW_MS }) }

@Preview
@Composable
private fun ShowPairQrFailedPreview() =
  DashPreview(dark = false) { ShowPairQrScreen(ClientPairStatus.Failed("The dashcam couldn't reach this device."), {}, {}) }

/** After the codes matched: the Dashcam stores this Client and confirms. */
@Composable
fun PairWaitingScreen(failure: String?, onRetry: () -> Unit, onCancel: () -> Unit) {
  DashScaffold(
    title = "Connecting",
    onBack = onCancel,
    bottomBar = { if (failure != null) ActionBar("Try again", onRetry, "Cancel", onCancel) },
  ) {
    if (failure == null) {
      Waiting("Saving the pairing", "The dashcam is storing this device. This takes a second.")
    } else {
      HeroText("Pairing didn't finish", failure)
    }
  }
}

@Preview
@Composable
private fun PairWaitingLightPreview() = DashPreview(dark = false) { PairWaitingScreen(null, {}, {}) }

@Preview
@Composable
private fun PairWaitingDarkPreview() = DashPreview(dark = true) { PairWaitingScreen(null, {}, {}) }

@Preview
@Composable
private fun PairWaitingFailedPreview() =
  DashPreview(dark = false) { PairWaitingScreen("The dashcam didn't confirm in time.", {}, {}) }

@Composable
fun PairConfirmCodeScreen(sas: String, onMatch: () -> Unit, onMismatch: () -> Unit, onBack: () -> Unit) {
  DashScaffold(
    title = "Check the code",
    onBack = onBack,
    bottomBar = { ActionBar("Codes match", onMatch, "They differ", onMismatch) },
  ) {
    HeroText("Does the dashcam say the same code?", "Listen to it or look at its screen.")
    SasCode(sas, spoken = true)
  }
}

@Preview
@Composable
private fun PairConfirmCodeLightPreview() =
  DashPreview(dark = false) { PairConfirmCodeScreen(SampleData.SAMPLE_SAS, {}, {}, {}) }

@Preview
@Composable
private fun PairConfirmCodeDarkPreview() =
  DashPreview(dark = true) { PairConfirmCodeScreen(SampleData.SAMPLE_SAS, {}, {}, {}) }

/** Remote framing: the mounted phone's screen is hard to see, so align it from here. */
@Composable
fun MountAlignmentScreen(
  dashcamName: String,
  onDone: () -> Unit,
  onBack: () -> Unit,
  liveFrame: ImageBitmap? = null,
) {
  DashScaffold(
    title = "Line up the view",
    subtitle = dashcamName,
    onBack = onBack,
    bottomBar = { ActionBar("Looks good", onDone) },
  ) {
    LivePreviewSurface(liveFrame, "Live preview") { HorizonGrid(Modifier.matchParentSize()) }
    Text(
      "Keep the horizon on the middle line and the bonnet just out of view at the bottom.",
      style = MaterialTheme.typography.bodyLarge,
    )
    if (liveFrame == null) {
      PhaseNote("Waiting for live frames from $dashcamName.")
    }
  }
}

/** Horizon line plus thirds, drawn over the live preview. */
@Composable
fun HorizonGrid(modifier: Modifier = Modifier) {
  val line = MaterialTheme.colorScheme.primary
  Canvas(modifier) {
    val third = size.height / 3f
    drawLine(line, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 3f)
    drawLine(line.copy(alpha = 0.35f), Offset(0f, third), Offset(size.width, third), strokeWidth = 1.5f)
    drawLine(line.copy(alpha = 0.35f), Offset(0f, third * 2), Offset(size.width, third * 2), strokeWidth = 1.5f)
  }
}

@Preview
@Composable
private fun MountAlignmentLightPreview() =
  DashPreview(dark = false) { MountAlignmentScreen("Front windshield", {}, {}) }

@Preview
@Composable
private fun MountAlignmentDarkPreview() =
  DashPreview(dark = true) { MountAlignmentScreen("Front windshield", {}, {}) }
