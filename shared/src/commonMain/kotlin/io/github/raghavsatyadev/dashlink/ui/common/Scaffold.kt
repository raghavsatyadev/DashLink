@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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

/**
 * Every DashLink screen: a flexible M3E top bar (with back when [onBack] is set), a scrolling,
 * width-capped column, and an optional pinned [bottomBar] for the primary action.
 */
@Composable
fun DashScaffold(
  title: String,
  onBack: (() -> Unit)?,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  actions: @Composable RowScope.() -> Unit = {},
  bottomBar: @Composable () -> Unit = {},
  content: @Composable ColumnScope.() -> Unit,
) {
  val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
  Scaffold(
    modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
    topBar = {
      MediumFlexibleTopAppBar(
        title = { Text(title) },
        subtitle = subtitle?.let { { Text(it) } },
        navigationIcon = {
          if (onBack != null) {
            IconButton(onClick = onBack) { Icon(DashIcons.Back, contentDescription = "Back") }
          }
        },
        actions = actions,
        scrollBehavior = scroll,
      )
    },
    bottomBar = bottomBar,
  ) { padding ->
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
  actions: @Composable RowScope.() -> Unit = {},
  bottomBar: @Composable () -> Unit = {},
  content: LazyListScope.() -> Unit,
) {
  val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
  Scaffold(
    modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
    topBar = {
      MediumFlexibleTopAppBar(
        title = { Text(title) },
        subtitle = subtitle?.let { { Text(it) } },
        navigationIcon = {
          if (onBack != null) {
            IconButton(onClick = onBack) { Icon(DashIcons.Back, contentDescription = "Back") }
          }
        },
        actions = actions,
        scrollBehavior = scroll,
      )
    },
    bottomBar = bottomBar,
  ) { padding ->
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
  // Full-width surface; buttons stay over the 720 dp content column and clear the gesture bar.
  Surface(tonalElevation = 2.dp) {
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
      if (secondary != null) OutlinedButton(onClick = onSecondary) { Text(secondary) }
      Button(onClick = onPrimary, enabled = primaryEnabled) { Text(primary) }
    }
  }
}

/** "Step 2 of 6" with a wavy progress line, for the dashcam and companion setup flows. */
@Composable
fun StepProgress(step: Int, total: Int) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(
      "Step $step of $total",
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.primary,
    )
    LinearWavyProgressIndicator(progress = { step / total.toFloat() }, modifier = Modifier.fillMaxWidth())
  }
}

/** A titled card with an optional leading icon and trailing [content]. */
@Composable
fun InfoCard(
  title: String,
  body: String,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit = {},
) {
  val inner: @Composable ColumnScope.() -> Unit = {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      if (icon != null) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
      }
    }
  }
  if (onClick != null) {
    ElevatedCard(onClick = onClick, modifier = modifier.fillMaxWidth(), content = inner)
  } else {
    ElevatedCard(modifier = modifier.fillMaxWidth(), content = inner)
  }
}

@Composable
fun SectionHeader(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 8.dp),
  )
}

/** A rounded status pill (recording state, transport, verified). */
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier, dot: Color? = null) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
  ) {
    Row(
      Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (dot != null) Box(Modifier.size(8.dp).background(dot, RoundedCornerShape(50)))
      Text(text, style = MaterialTheme.typography.labelLarge)
    }
  }
}

/** Says which later phase fills in a shell, so a placeholder never looks like a bug. */
@Composable
fun PhaseNote(text: String) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer) {
      Text(
        sas,
        style = MaterialTheme.typography.displayMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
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
