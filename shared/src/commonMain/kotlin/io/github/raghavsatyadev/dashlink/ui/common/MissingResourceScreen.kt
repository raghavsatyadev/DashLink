package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyButton

/** Shown when a restored or open screen refers to a dashcam or clip that no longer exists. */
@Composable
fun MissingResourceScreen(
  title: String,
  message: String,
  onBack: () -> Unit,
) {
  DashScaffold(title = title, onBack = onBack) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
        message,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      EnergyButton(onClick = onBack) { Text("Back") }
    }
  }
}

@Preview
@Composable
private fun MissingClipLightPreview() =
  DashPreview(dark = false) {
    MissingResourceScreen("Clip unavailable", "This clip is no longer on this device.", onBack = {})
  }

@Preview
@Composable
private fun MissingDashcamDarkPreview() =
  DashPreview(dark = true) {
    MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = {})
  }
