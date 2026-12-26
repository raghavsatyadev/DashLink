package io.github.raghavsatyadev.dashlink.ui.role

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.raghavsatyadev.appkit.sample.SampleModeEntry
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.ViewfinderBg
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.recRedText

/** Android first run: pick what this phone does. Can be changed later in Settings. */
@Composable
fun RoleSelectScreen(onPick: (AppRole) -> Unit, onTrySample: () -> Unit) {
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  DashScaffold(title = "DashLink", onBack = null) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      RoleEmblem()
      Text(
        "What is this phone for?",
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
      )
      Text(
        "One app, two roles. Pair an old windshield phone once, then control everything from your everyday device.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    RoleCard(
      tag = "WINDSHIELD · HANDS-FREE",
      tagColor = recRedText(),
      title = "Dashcam",
      body = "An old phone mounted on the glass. Records continuously, survives reboots and heat, and needs no touch after pairing.",
      icon = DashIcons.Videocam,
      iconTint = if (isDark) Color(0xFFFF7A73) else recRedText(),
      iconContainer = RecRed.copy(alpha = if (isDark) 0.16f else 0.11f),
      borderColor = RecRed.copy(alpha = if (isDark) 0.30f else 0.22f),
      onClick = { onPick(AppRole.Dashcam) },
    )

    RoleCard(
      tag = "LIVE · OFFLOAD · SETTINGS",
      tagColor = MaterialTheme.colorScheme.primary,
      title = "Companion",
      body = "Your everyday phone. Watch live road or cabin video, download SHA-256 verified clips, and tune dashcam settings.",
      icon = DashIcons.Phone,
      iconTint = MaterialTheme.colorScheme.primary,
      iconContainer = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.45f else 0.75f),
      borderColor = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.34f else 0.24f),
      onClick = { onPick(AppRole.Companion) },
    )

    Spacer(Modifier.height(4.dp))
    SampleModeEntry(onStart = onTrySample)
  }
}

@Composable
private fun RoleEmblem() {
  val amber = instrumentAmber()
  Box(
    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(ViewfinderBg),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(Modifier.size(48.dp)) {
      val inset = 9.dp.toPx()
      val arm = 8.dp.toPx()
      val stroke = 2.dp.toPx()
      val frameColor = Color.White.copy(alpha = 0.72f)
      val w = size.width
      val h = size.height
      fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        drawLine(frameColor, Offset(x, y), Offset(x + dx, y), stroke, StrokeCap.Round)
        drawLine(frameColor, Offset(x, y), Offset(x, y + dy), stroke, StrokeCap.Round)
      }
      corner(inset, inset, arm, arm)
      corner(w - inset, inset, -arm, arm)
      corner(inset, h - inset, arm, -arm)
      corner(w - inset, h - inset, -arm, -arm)
      drawCircle(color = RecRed, radius = 4.dp.toPx(), center = Offset(w * 0.5f, h * 0.5f))
      drawCircle(color = amber.copy(alpha = 0.45f), radius = 8.5.dp.toPx(), center = Offset(w * 0.5f, h * 0.5f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
    }
  }
}

@Composable
private fun RoleCard(
  tag: String,
  tagColor: Color,
  title: String,
  body: String,
  icon: ImageVector,
  iconTint: Color,
  iconContainer: Color,
  borderColor: Color,
  onClick: () -> Unit,
) {
  InstrumentCard(onClick = onClick, borderColor = borderColor) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(18.dp),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Box(
        modifier = Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(iconContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          tag,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          letterSpacing = 0.8.sp,
          color = tagColor,
          maxLines = 1,
          softWrap = false,
        )
        Text(
          title,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
        )
        Text(
          body,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        DashIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.padding(top = 4.dp).size(22.dp),
      )
    }
  }
}

@Preview
@Composable
private fun RoleSelectLightPreview() = DashPreview(dark = false) { RoleSelectScreen({}, {}) }

@Preview
@Composable
private fun RoleSelectDarkPreview() = DashPreview(dark = true) { RoleSelectScreen({}, {}) }
