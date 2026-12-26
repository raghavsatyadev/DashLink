@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.motion.AppMotion
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.appkit.nav3.DefaultCardCorner
import io.github.raghavsatyadev.appkit.onboarding.DeviceLinkGraphic
import io.github.raghavsatyadev.dashlink.offload.OffloadState
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.ClipKind
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import io.github.raghavsatyadev.dashlink.ui.common.recRedText
import io.github.raghavsatyadev.dashlink.ui.common.tnum

@Composable
internal fun HomeOffloadBanner(
  state: OffloadState,
  onOpenQueue: () -> Unit,
  onPause: (() -> Unit)?,
) {
  val total = state.entries.size
  val progress = remember(state.entries) { computeOverallProgress(state.entries) }
  val animatedProgress by
    animateFloatAsState(
      targetValue = progress.coerceIn(0f, 1f),
      animationSpec = AppMotion.effectsOrSnap(animationsEnabled()),
      label = "homeOffloadProgress",
    )
  val subtitle =
    when {
      state.waiting -> "Waiting for another dashcam's download…"
      total > 0 -> "${state.done} of $total clips saved"
      else -> state.message ?: "Checking clips…"
    }
  InstrumentCard(onClick = onOpenQueue) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text("Downloading clips", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onPause != null) {
          TextButton(onClick = onPause) { Text("Pause") }
        }
      }
      if (total > 0 && !state.waiting) {
        LinearWavyProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxWidth())
      } else {
        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
      }
    }
  }
}

@Composable
internal fun UnpairedHeroCard(onAdd: () -> Unit, onTrySample: (() -> Unit)?) {
  InstrumentCard(shape = RoundedCornerShape(DefaultCardCorner)) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      DeviceLinkGraphic(Modifier.fillMaxWidth().height(132.dp))
      Text(
        "Pair your windshield dashcam",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
      )
      Text(
        "Pair once with a code. After that it connects by itself over Wi-Fi or Bluetooth.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Button(
        onClick = onAdd,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
      ) {
        Icon(DashIcons.Add, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Pair Dashcam", style = MaterialTheme.typography.titleSmall)
      }
      if (onTrySample != null) {
        TextButton(onClick = onTrySample, shapes = ButtonDefaults.shapes()) {
          Text("Explore with sample dashcams")
        }
      }
    }
  }
}

@Composable
internal fun LatestClipsStrip(clips: List<Clip>, onClip: (Clip) -> Unit, onAllClips: () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        "Latest clips",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      TextButton(onClick = onAllClips, shapes = ButtonDefaults.shapes()) {
        Text("All clips")
      }
    }
    LazyRow(
      contentPadding = PaddingValues(end = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(clips, key = { it.localPath ?: it.id }) { clip ->
        LatestClipCard(clip = clip, onClick = { onClip(clip) })
      }
    }
  }
}

@Composable
private fun LatestClipCard(clip: Clip, onClick: () -> Unit) {
  val badgeColor =
    when (clip.kind) {
      ClipKind.Event -> recRedText()
      ClipKind.Motion -> instrumentAmber()
      ClipKind.Manual -> MaterialTheme.colorScheme.primary
      ClipKind.Loop -> MaterialTheme.colorScheme.onSurfaceVariant
    }
  InstrumentCard(onClick = onClick, modifier = Modifier.width(176.dp)) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = badgeColor.copy(alpha = 0.14f),
        ) {
          Text(
            clip.kind.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
          )
        }
        if (clip.offloaded) {
          Icon(
            DashIcons.Check,
            contentDescription = "Downloaded",
            tint = nominalEmerald(),
            modifier = Modifier.size(16.dp),
          )
        }
      }
      Text(
        clip.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        "${clip.startedAt} · ${clip.sizeMb} MB",
        style = MaterialTheme.typography.labelSmall.tnum(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
