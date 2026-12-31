package io.github.raghavsatyadev.dashlink.ui.dashcam

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyCheckbox
import io.github.raghavsatyadev.appkit.energy.EnergyChip
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.appkit.energy.OnEnergy
import io.github.raghavsatyadev.appkit.energy.fill
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import io.github.raghavsatyadev.dashlink.ui.common.SectionHeader
import io.github.raghavsatyadev.dashlink.ui.common.StatusPill
import io.github.raghavsatyadev.dashlink.ui.common.StepProgress
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber

@Composable
fun DashOemSurvivalScreen(
  vendor: String,
  batteryUnrestricted: Boolean,
  onRequestBatteryUnrestricted: () -> Unit,
  onOpenOemSettings: () -> Unit,
  onOpenAppSettings: () -> Unit,
  onNext: () -> Unit,
  onBack: () -> Unit,
) {
  val detected = remember(vendor) { OemBrand.detect(vendor) }
  var selectedName by rememberSaveable(detected.name) { mutableStateOf(detected.name) }
  val selected = remember(selectedName) { OemBrand.entries.firstOrNull { it.name == selectedName } ?: detected }
  var openedOemSettings by rememberSaveable { mutableStateOf(false) }
  var doneSteps by rememberSaveable { mutableStateOf(emptyList<String>()) }

  DashScaffold(
    title = "Keep it alive",
    subtitle = "${selected.label} · ${selected.skin}",
    onBack = onBack,
    bottomBar = {
      when {
        !batteryUnrestricted ->
          ActionBar(
            primary = "Allow unrestricted",
            onPrimary = onRequestBatteryUnrestricted,
            secondary = "Continue",
            onSecondary = onNext,
          )
        selected.hasOemAutostart && !openedOemSettings ->
          ActionBar(
            primary = "Open OEM settings",
            onPrimary = {
              openedOemSettings = true
              onOpenOemSettings()
            },
            secondary = "Continue",
            onSecondary = onNext,
          )
        else ->
          ActionBar(
            primary = "Continue",
            onPrimary = onNext,
            secondary = "App settings",
            onSecondary = onOpenAppSettings,
          )
      }
    },
  ) {
    StepProgress(2, DASH_SETUP_STEPS)

    BatteryStatusCard(
      unrestricted = batteryUnrestricted,
      onFix = onRequestBatteryUnrestricted,
    )

    SectionHeader("Brand-specific steps")
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OemBrand.entries.forEach { brand ->
        val chipLabel = if (brand == detected) "${brand.label} · Yours" else brand.label
        EnergyChip(
          selected = selected == brand,
          onClick = { selectedName = brand.name },
        ) { Text(chipLabel) }
      }
    }

    Text(
      selected.summary,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      if (selected.hasOemAutostart) {
        EnergySecondaryButton(
          onClick = {
            openedOemSettings = true
            onOpenOemSettings()
          },
          modifier = Modifier.weight(1f),
        ) {
          Text("Autostart / Battery")
        }
      }
      EnergySecondaryButton(onClick = onOpenAppSettings, modifier = Modifier.weight(1f)) {
        Text("DashLink App Info")
      }
    }

    selected.steps.forEachIndexed { index, step ->
      val stepKey = "${selected.name}:$index"
      val checked = stepKey in doneSteps
      OemStepCard(
        number = index + 1,
        step = step,
        checked = checked,
        onToggle = { doneSteps = if (checked) doneSteps - stepKey else doneSteps + stepKey },
      )
    }
  }
}

@Preview
@Composable
private fun DashOemSurvivalRestrictedLightPreview() =
  DashPreview(dark = false) { DashOemSurvivalScreen("Xiaomi (POCO)", false, {}, {}, {}, {}, {}) }

@Preview
@Composable
private fun DashOemSurvivalUnrestrictedDarkPreview() =
  DashPreview(dark = true) { DashOemSurvivalScreen("Samsung", true, {}, {}, {}, {}, {}) }

@Composable
private fun BatteryStatusCard(unrestricted: Boolean, onFix: () -> Unit) {
  InstrumentCard(
    onClick = if (unrestricted) null else onFix,
    hue = if (unrestricted) EnergyHue.Emerald else EnergyHue.Gold,
    glow = { 0.40f },
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Battery optimization", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        StatusPill(
          text = if (unrestricted) "Unrestricted" else "Restricted",
          dot = if (unrestricted) nominalEmerald() else instrumentAmber(),
          hue = if (unrestricted) EnergyHue.Emerald else EnergyHue.Gold,
        )
      }
      Text(
        if (unrestricted) {
          "Android won't throttle or doze DashLink while the screen is black."
        } else {
          "Required first: tap Allow unrestricted below so Android doesn't stop recording in the background."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun OemStepCard(number: Int, step: OemStep, checked: Boolean, onToggle: () -> Unit) {
  InstrumentCard(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.padding(14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Box(
        modifier =
          Modifier.padding(top = 2.dp)
            .size(28.dp)
            .clip(CircleShape)
            .then(
              if (checked) Modifier.background(Brush.linearGradient(EnergyHue.Emerald.fill()))
              else Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
            ),
        contentAlignment = Alignment.Center,
      ) {
        if (checked) {
          Icon(
            DashIcons.Check,
            contentDescription = "Done",
            tint = OnEnergy,
            modifier = Modifier.size(16.dp),
          )
        } else {
          Text(
            "$number",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(step.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        GlassPanel(
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            step.path,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          )
        }
        Text(
          step.why,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      EnergyCheckbox(checked = checked, onCheckedChange = { onToggle() })
    }
  }
}
