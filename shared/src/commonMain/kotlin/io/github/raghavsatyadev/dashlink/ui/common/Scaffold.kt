@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyBadge
import io.github.raghavsatyadev.appkit.energy.EnergyButton
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.EnergyIconButton
import io.github.raghavsatyadev.appkit.energy.EnergyScaffold
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.appkit.energy.EnergySectionHeader
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.appkit.energy.LocalAppEnergyHue
import io.github.raghavsatyadev.appkit.energy.StageLight
import io.github.raghavsatyadev.appkit.energy.energyTopBarColors
import io.github.raghavsatyadev.appkit.energy.isDarkEnergy

/**
 * Every DashLink screen: pure-canvas [EnergyScaffold] + [StageLight], transparent top bar (with
 * glass back button when [onBack] is set), a scrolling width-capped column, and an optional
 * pinned [bottomBar] for the primary action.
 */
@Composable
fun DashScaffold(
  title: String,
  onBack: (() -> Unit)?,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  stageHue: EnergyHue? = null,
  actions: @Composable RowScope.() -> Unit = {},
  bottomBar: @Composable () -> Unit = {},
  content: @Composable ColumnScope.() -> Unit,
) {
  val scroll = TopAppBarDefaults.pinnedScrollBehavior()
  val resolvedHue = stageHue ?: LocalAppEnergyHue.current
  EnergyScaffold(
    modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
    topBar = {
      TopAppBar(
        colors = energyTopBarColors(),
        title = {
          Column {
            Text(title, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
              Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        navigationIcon = {
          if (onBack != null) {
            EnergyIconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) {
              Icon(DashIcons.Back, contentDescription = "Back")
            }
          }
        },
        actions = actions,
        scrollBehavior = scroll,
      )
    },
    bottomBar = bottomBar,
  ) { padding ->
    StageLight(hue = { resolvedHue }, gain = { 0.30f })
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
      Column(
        modifier =
          Modifier.widthIn(max = 720.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
      )
    }
  }
}

/** Lazy-list variant of [DashScaffold] for screens with potentially hundreds of items. */
@Composable
fun DashLazyScaffold(
  title: String,
  onBack: (() -> Unit)?,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  stageHue: EnergyHue? = null,
  actions: @Composable RowScope.() -> Unit = {},
  bottomBar: @Composable () -> Unit = {},
  content: LazyListScope.() -> Unit,
) {
  val scroll = TopAppBarDefaults.pinnedScrollBehavior()
  val resolvedHue = stageHue ?: LocalAppEnergyHue.current
  EnergyScaffold(
    modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
    topBar = {
      TopAppBar(
        colors = energyTopBarColors(),
        title = {
          Column {
            Text(title, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
              Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        navigationIcon = {
          if (onBack != null) {
            EnergyIconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) {
              Icon(DashIcons.Back, contentDescription = "Back")
            }
          }
        },
        actions = actions,
        scrollBehavior = scroll,
      )
    },
    bottomBar = bottomBar,
  ) { padding ->
    StageLight(hue = { resolvedHue }, gain = { 0.30f })
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
      LazyColumn(
        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
      )
    }
  }
}

/** Pinned primary (and optional secondary) action at the bottom of a step. */
@Composable
fun ActionBar(
  primary: String,
  onPrimary: () -> Unit,
  secondary: String? = null,
  onSecondary: () -> Unit = {},
  primaryEnabled: Boolean = true,
) {
  GlassPanel(
    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      Modifier.fillMaxWidth()
        .wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = 720.dp)
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (secondary != null) EnergySecondaryButton(onClick = onSecondary) { Text(secondary) }
      EnergyButton(onClick = onPrimary, enabled = primaryEnabled) { Text(primary) }
    }
  }
}

/** "Step 2 of 6" with a luminous energy progress line, for the dashcam and companion setup flows. */
@Composable
fun StepProgress(step: Int, total: Int) {
  val hue = LocalAppEnergyHue.current
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(
      "Step $step of $total",
      style = MaterialTheme.typography.labelLarge,
      color = if (isDarkEnergy) hue.darkInk else hue.ink,
    )
    DashProgress { step / total.toFloat() }
  }
}

/** A titled glass card with an optional leading icon and trailing [content]. */
@Composable
fun InfoCard(
  title: String,
  body: String,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit = {},
) {
  val hue = LocalAppEnergyHue.current
  val iconTint = if (isDarkEnergy) hue.darkInk else hue.ink
  val shape = RoundedCornerShape(22.dp)
  GlassPanel(
    shape = shape,
    modifier =
      modifier
        .fillMaxWidth()
        .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
  ) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      if (icon != null) {
        Icon(icon, contentDescription = null, tint = iconTint)
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
      }
    }
  }
}

@Composable
fun SectionHeader(text: String) {
  EnergySectionHeader(
    title = text,
    modifier = Modifier.padding(top = 8.dp),
  )
}

/** A rounded Borealis status badge (recording state, transport, verified). */
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier, dot: Color? = null, hue: EnergyHue? = null) {
  val resolvedHue =
    hue
      ?: when (dot) {
        RecRed -> EnergyHue.Coral
        else -> LocalAppEnergyHue.current
      }
  EnergyBadge(
    hue = resolvedHue,
    shape = CircleShape,
    modifier = modifier,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
      Text(text, style = MaterialTheme.typography.labelLarge)
    }
  }
}

/** Quiet neutral glass note. */
@Composable
fun PhaseNote(text: String) {
  GlassPanel(
    shape = RoundedCornerShape(16.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Text(
      text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(12.dp),
    )
  }
}

/** Black 16:9 stand-in for a camera or video surface. */
@Composable
fun VideoPlaceholder(label: String, modifier: Modifier = Modifier, overlay: @Composable BoxScope.() -> Unit = {}) {
  val shape = RoundedCornerShape(20.dp)
  val border =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
      Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), shape)
    } else {
      Modifier
    }
  Box(
    modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Color.Black).then(border),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge)
    overlay()
  }
}

/** Big centered headline + body, for welcome and result steps. */
@Composable
fun HeroText(title: String, body: String) {
  Column(
    Modifier.fillMaxWidth().padding(vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      title,
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.Center,
    )
    Text(
      body,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

/** The SAS both devices show; [spoken] notes that the dashcam also reads it aloud. */
@Composable
fun SasCode(sas: String, spoken: Boolean) {
  Column(
    Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    GlassPanel(
      shape = RoundedCornerShape(28.dp),
      hue = EnergyHue.Coral,
      glow = { 0.55f },
    ) {
      Text(
        sas,
        style = MaterialTheme.typography.displayMedium.tnum(),
        fontWeight = FontWeight.Bold,
        color = if (isDarkEnergy) EnergyHue.Coral.darkInk else EnergyHue.Coral.ink,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
      )
    }
    if (spoken) {
      Text(
        "The dashcam reads this code aloud",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(Modifier.height(4.dp))
  }
}

@Composable
private fun ScaffoldSample() {
  DashScaffold(
    title = "Shell",
    onBack = {},
    subtitle = "Placeholder",
    bottomBar = { ActionBar("Continue", {}, "Skip", {}) },
  ) {
    StepProgress(2, 5)
    HeroText("Headline", "Supporting body text for a step.")
    InfoCard("Card", "Body", icon = DashIcons.Shield)
    StatusPill("Recording", dot = RecRed)
    SasCode("482 913", spoken = true)
    PhaseNote("Phase 2 wires this.")
  }
}

@Preview
@Composable
private fun ScaffoldLightPreview() = DashPreview(dark = false) { ScaffoldSample() }

@Preview
@Composable
private fun ScaffoldDarkPreview() = DashPreview(dark = true) { ScaffoldSample() }
