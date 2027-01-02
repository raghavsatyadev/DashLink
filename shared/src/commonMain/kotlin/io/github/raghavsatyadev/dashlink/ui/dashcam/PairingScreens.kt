package io.github.raghavsatyadev.dashlink.ui.dashcam

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyButton
import io.github.raghavsatyadev.appkit.energy.EnergyGhostButton
import io.github.raghavsatyadev.appkit.energy.EnergyOpenRing
import io.github.raghavsatyadev.appkit.energy.EnergyTextField
import io.github.raghavsatyadev.dashlink.nav.QrScanner
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.SasCode

/** Scans the Client's one-time QR (ZXing via CameraX, works offline), then runs the handshake. */
@Composable
fun DashScanPairScreen(
  status: DashPairStatus,
  scanner: QrScanner?,
  onScanned: (uri: String) -> Unit,
  onRetry: () -> Unit,
  onBack: () -> Unit,
  cameraGranted: Boolean = true,
  onAllowCamera: () -> Unit = {},
) {
  var pasted by remember { mutableStateOf("") }
  var manual by remember { mutableStateOf(false) }
  var cameraUnavailable by remember { mutableStateOf(false) }
  val showPaste = scanner == null || manual || cameraUnavailable
  DashScaffold(
    title = "Pair with your phone",
    onBack = onBack,
    bottomBar = {
      when {
        status is DashPairStatus.Failed -> ActionBar("Scan again", onRetry, "Back", onBack)
        status is DashPairStatus.Idle && showPaste ->
          ActionBar("Pair", { onScanned(pasted.trim()) }, primaryEnabled = pasted.trim().startsWith("dashlink://"))
      }
    },
  ) {
    when (status) {
      DashPairStatus.Connecting -> {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
          EnergyOpenRing(size = 72.dp)
        }
        HeroText("Connecting to your phone", "Keep the QR code on screen until the dashcam reads a code aloud.")
      }
      is DashPairStatus.Failed -> HeroText("Pairing didn't finish", status.reason)
      else -> {
        Text(
          "On your everyday phone or PC, open DashLink, tap Show code (or Pair Dashcam), and point this camera at the QR code.",
          style = MaterialTheme.typography.bodyLarge,
        )
        if (scanner != null && !cameraGranted) {
          InfoCard(
            "Camera permission needed",
            "DashLink needs the camera to read the QR code on your other phone.",
            icon = DashIcons.Videocam,
          ) {
            EnergyButton(onClick = onAllowCamera) { Text("Allow camera") }
          }
        } else if (scanner != null && cameraUnavailable) {
          InfoCard(
            "Camera unavailable",
            "No back camera available — paste the pairing link below.",
            icon = DashIcons.Videocam,
          )
        } else if (scanner != null) {
          Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp))) {
            scanner(Modifier.matchParentSize(), onScanned) { cameraUnavailable = true }
          }
        }
        if (scanner != null && !cameraUnavailable) {
          EnergyGhostButton(onClick = { manual = !manual }) {
            Text(if (manual) "Hide pairing link" else "Enter pairing link manually")
          }
        }
        if (showPaste) {
          EnergyTextField(
            value = pasted,
            onValueChange = { pasted = it },
            label = "Pairing link",
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }
}

@Preview
@Composable
private fun DashScanPairLightPreview() =
  DashPreview(dark = false) { DashScanPairScreen(DashPairStatus.Idle, null, {}, {}, {}) }

@Preview
@Composable
private fun DashScanPairDarkPreview() =
  DashPreview(dark = true) { DashScanPairScreen(DashPairStatus.Connecting, null, {}, {}, {}) }

@Preview
@Composable
private fun DashScanPairNoCameraPreview() =
  DashPreview(dark = false) {
    DashScanPairScreen(DashPairStatus.Idle, { _, _, _ -> }, {}, {}, {}, cameraGranted = false)
  }

@Preview
@Composable
private fun DashScanPairFailedPreview() =
  DashPreview(dark = false) {
    DashScanPairScreen(DashPairStatus.Failed("Couldn't reach the phone. Put both on the same Wi-Fi."), null, {}, {}, {})
  }

/**
 * The dashcam speaks [sas] (its screen may be hard to see); the owner compares it on the Client,
 * which decides. This screen only waits, or cancels.
 */
@Composable
fun DashConfirmCodeScreen(sas: String, clientName: String, onCancel: () -> Unit) {
  DashScaffold(
    title = "Check the code",
    onBack = onCancel,
    bottomBar = { ActionBar("Cancel pairing", onCancel) },
  ) {
    HeroText(
      "Same code on $clientName?",
      "Tap Codes match on your phone. If the codes differ, someone may be in the middle: cancel and try again.",
    )
    SasCode(sas, spoken = true)
  }
}

@Preview
@Composable
private fun DashConfirmCodeLightPreview() =
  DashPreview(dark = false) { DashConfirmCodeScreen(SampleData.SAMPLE_SAS, "Pixel 9 Pro XL", {}) }

@Preview
@Composable
private fun DashConfirmCodeDarkPreview() =
  DashPreview(dark = true) { DashConfirmCodeScreen(SampleData.SAMPLE_SAS, "Pixel 9 Pro XL", {}) }

@Composable
fun DashReadyScreen(companionName: String, onStartRecording: () -> Unit) {
  DashScaffold(
    title = "Ready",
    onBack = null,
    bottomBar = { ActionBar("Start recording", onStartRecording) },
  ) {
    HeroText(
      "Paired with $companionName",
      "From now on the dashcam records by itself. The screen goes black to save power; tap it to see status.",
    )
    InfoCard("Re-pair without looking", "Hold Volume Down for 10 seconds. The dashcam talks you through it.", icon = DashIcons.Shield)
  }
}

@Preview
@Composable
private fun DashReadyLightPreview() = DashPreview(dark = false) { DashReadyScreen("Pixel 9 Pro XL", {}) }

@Preview
@Composable
private fun DashReadyDarkPreview() = DashPreview(dark = true) { DashReadyScreen("Pixel 9 Pro XL", {}) }
