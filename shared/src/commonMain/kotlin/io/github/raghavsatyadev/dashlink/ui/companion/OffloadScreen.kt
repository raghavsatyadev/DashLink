@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.components.CelebrationKind
import io.github.raghavsatyadev.appkit.components.CelebrationOverlay
import io.github.raghavsatyadev.appkit.motion.AppMotion
import io.github.raghavsatyadev.appkit.motion.FlyToTargetHost
import io.github.raghavsatyadev.appkit.motion.animateCountUp
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.appkit.motion.flySource
import io.github.raghavsatyadev.appkit.motion.flyTarget
import io.github.raghavsatyadev.appkit.motion.rememberFlyToTargetState
import io.github.raghavsatyadev.dashlink.offload.OffloadEntry
import io.github.raghavsatyadev.dashlink.offload.OffloadState
import io.github.raghavsatyadev.dashlink.offload.OffloadStatus
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashLazyScaffold
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import io.github.raghavsatyadev.dashlink.ui.common.tnum
import kotlin.math.abs
import kotlin.math.roundToInt

private const val SAVED_COUNTER_TARGET = "offload-saved-counter"
private const val MAX_FLIGHTS_PER_UPDATE = 3

private val DONE_STATUSES = setOf(OffloadStatus.Verified, OffloadStatus.Cleared, OffloadStatus.KeptOnDashcam)
private val PENDING_STATUSES = setOf(OffloadStatus.Queued, OffloadStatus.Downloading, OffloadStatus.Failed)

private fun OffloadEntry.isVerifiedDone(): Boolean = status in DONE_STATUSES

/** Download All & Clear: resumable, checksum-verified, and only then deleted on the Dashcam. */
@Composable
fun OffloadQueueScreen(
  state: OffloadState,
  keepLocked: Boolean,
  onKeepLocked: (Boolean) -> Unit,
  onStartAll: () -> Unit,
  onPause: () -> Unit,
  onBack: () -> Unit,
  dashcamName: String? = null,
) {
  var origin by remember { mutableStateOf(Offset.Zero) }
  val flyState = rememberFlyToTargetState()
  var lastStatuses by remember(state.dashcamId) { mutableStateOf(state.entries.associate { it.segment.id to it.status }) }
  var inFlightIds by remember(state.dashcamId) { mutableStateOf(emptySet<String>()) }

  val baseCelebrations = remember(state.dashcamId) { state.celebrations }
  val statusSnapshot = state.entries.map { it.segment.id to it.status }
  LaunchedEffect(state.dashcamId, statusSnapshot) {
    val currentDoneIds = state.entries.filter { it.isVerifiedDone() }.map { it.segment.id }.toSet()
    val newlyCompleted =
      state.entries.filter { entry ->
        entry.isVerifiedDone() && lastStatuses[entry.segment.id] in PENDING_STATUSES
      }
    lastStatuses = state.entries.associate { it.segment.id to it.status }
    inFlightIds = inFlightIds.intersect(currentDoneIds)
    newlyCompleted.take(MAX_FLIGHTS_PER_UPDATE).forEach { entry ->
      val id = entry.segment.id
      val locked = entry.segment.locked
      inFlightIds = inFlightIds + id
      flyState.launch(
        sourceKey = id,
        targetKey = SAVED_COUNTER_TARGET,
        arcHeightFraction = 0.22f,
        maxDurationMillis = 480,
        onLand = { inFlightIds = inFlightIds - id },
      ) {
        ClipFlightBadge(isLocked = locked)
      }
    }
  }

  val pendingFlightIds =
    state.entries
      .asSequence()
      .filter { it.isVerifiedDone() && lastStatuses[it.segment.id] in PENDING_STATUSES }
      .take(MAX_FLIGHTS_PER_UPDATE)
      .map { it.segment.id }
      .toSet()
  val displayedDone = (state.done - (inFlightIds + pendingFlightIds).size).coerceAtLeast(0)
  val overallProgress = remember(state.entries) { computeOverallProgress(state.entries) }

  FlyToTargetHost(state = flyState, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().onSizeChanged { origin = Offset(it.width / 2f, it.height / 3f) }) {
      DashLazyScaffold(
        title = "Download all & clear",
        subtitle = dashcamName,
        onBack = onBack,
        bottomBar = {
          if (state.running) {
            ActionBar("Pause", onPause)
          } else {
            val actionLabel =
              when {
                state.entries.isEmpty() -> "Download all"
                state.done == state.entries.size -> "Check for new clips"
                else -> "Resume"
              }
            ActionBar(actionLabel, onStartAll)
          }
        },
      ) {
        if (state.entries.isNotEmpty()) {
          stickyHeader(key = "summary") {
            Box(
              modifier =
                Modifier.fillMaxWidth()
                  .background(MaterialTheme.colorScheme.surface)
                  .padding(bottom = 4.dp),
            ) {
              TransferSummaryCard(
                savedCount = displayedDone,
                totalCount = state.entries.size,
                freedBytes = state.freedBytes,
                progress = overallProgress,
                running = state.running,
              )
            }
          }
        }
        item(key = "keep-locked") { KeepLockedToggle(keepLocked, onKeepLocked) }
        state.message?.let { msg -> item(key = "status-message") { InfoCard("Status", msg) } }
        if (state.entries.isEmpty() && !state.running) {
          item(key = "empty-hero") {
            HeroText("Ready when you are", "Copies every clip, checks its SHA-256, then frees space on the Dashcam.")
          }
        }
        items(state.entries, key = { it.segment.id }) { entry -> OffloadRow(entry = entry, running = state.running) }
      }
      CelebrationOverlay(
        trigger = (state.celebrations - baseCelebrations).coerceAtLeast(0),
        kind = CelebrationKind.Burst,
        label = "${formatBytes(state.freedBytes)} freed",
        origin = origin,
      )
    }
  }
}

@Composable
private fun TransferSummaryCard(
  savedCount: Int,
  totalCount: Int,
  freedBytes: Long,
  progress: Float,
  running: Boolean,
) {
  val motionOn = animationsEnabled()
  val animatedProgress by
    animateFloatAsState(
      targetValue = progress.coerceIn(0f, 1f),
      animationSpec = AppMotion.effectsOrSnap(motionOn),
      label = "overallTransferProgress",
    )
  val animatedSaved by animateCountUp(target = savedCount)
  val animatedFreed by animateCountUp(target = freedBytes.toDouble())
  val shownSaved = animatedSaved.roundToInt().coerceIn(0, totalCount)
  val shownFreed =
    if (abs(animatedFreed - freedBytes.toFloat()) < 1f) freedBytes else animatedFreed.toLong().coerceAtLeast(0L)
  val allDone = totalCount > 0 && savedCount >= totalCount
  val rawPercent = (animatedProgress * 100f).roundToInt().coerceIn(0, 100)
  val percent = if (allDone) rawPercent else rawPercent.coerceAtMost(99)
  val largeFont = LocalDensity.current.fontScale > 1.3f

  InstrumentCard {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Box(modifier = Modifier.size(56.dp), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier.fillMaxSize(),
            color = if (allDone) nominalEmerald() else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeWidth = 5.dp,
            strokeCap = StrokeCap.Round,
          )
          if (!largeFont) {
            Text(
              text = "$percent%",
              style = MaterialTheme.typography.labelLarge.tnum(),
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          if (largeFont) {
            Text(
              text = "$percent%",
              style = MaterialTheme.typography.labelLarge.tnum(),
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              softWrap = false,
            )
          }
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Surface(
              modifier = Modifier.flyTarget(SAVED_COUNTER_TARGET, pulseScale = 0.06f),
              shape = RoundedCornerShape(50),
              color = MaterialTheme.colorScheme.primaryContainer,
              contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
              ) {
                Icon(DashIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                Text(
                  text = "$shownSaved / $totalCount saved",
                  style = MaterialTheme.typography.labelLarge.tnum(),
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
          }
          Text(
            text = "${formatBytes(shownFreed)} freed",
            style = MaterialTheme.typography.bodyMedium.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
        if (running && animatedProgress < 1f) {
          LinearWavyProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxWidth())
        } else {
          LinearProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier.fillMaxWidth(),
            color = if (allDone) nominalEmerald() else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          )
        }
      }
    }
  }
}

/** "Keep locked clips on dashcam" (default) vs "Also move & clear locked clips". */
@Composable
fun KeepLockedToggle(keepLocked: Boolean, onKeepLocked: (Boolean) -> Unit) {
  ListItem(
    headlineContent = { Text(if (keepLocked) "Keep locked clips on dashcam" else "Also move & clear locked clips") },
    supportingContent = {
      Text(
        if (keepLocked) "Locked events are copied here too, but stay on the Dashcam."
        else "Locked events are copied, verified, then cleared like every other clip."
      )
    },
    trailingContent = { Switch(checked = keepLocked, onCheckedChange = null) },
    modifier = Modifier.toggleable(value = keepLocked, role = Role.Switch, onValueChange = onKeepLocked),
  )
}

@Composable
private fun OffloadRow(entry: OffloadEntry, running: Boolean) {
  val seg = entry.segment
  val done = entry.isVerifiedDone()
  val kept = entry.status == OffloadStatus.KeptOnDashcam
  val motionOn = animationsEnabled()
  val animatedProgress by
    animateFloatAsState(
      targetValue = entry.progress.coerceIn(0f, 1f),
      animationSpec = AppMotion.effectsOrSnap(motionOn),
      label = "rowProgress_${seg.id}",
    )
  val badgeContainer by
    animateColorAsState(
      targetValue =
        when {
          kept -> MaterialTheme.colorScheme.tertiaryContainer
          done -> MaterialTheme.colorScheme.primaryContainer
          else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
      animationSpec = AppMotion.effectsOrSnap(motionOn),
      label = "badgeContainer_${seg.id}",
    )
  val badgeTint by
    animateColorAsState(
      targetValue =
        when {
          kept -> instrumentAmber()
          done -> nominalEmerald()
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
      animationSpec = AppMotion.effectsOrSnap(motionOn),
      label = "badgeTint_${seg.id}",
    )
  ListItem(
    leadingContent = {
      Box(
        modifier =
          Modifier.flySource(seg.id)
            .size(36.dp)
            .background(badgeContainer, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (seg.locked) DashIcons.Lock else DashIcons.Videocam,
          contentDescription = null,
          tint = badgeTint,
          modifier = Modifier.size(18.dp),
        )
      }
    },
    overlineContent = {
      Text(if (seg.locked) "Locked ${seg.category.lowercase()}" else seg.category.lowercase().replaceFirstChar { it.uppercase() })
    },
    headlineContent = { Text(seg.id) },
    supportingContent = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(statusText(entry), style = MaterialTheme.typography.bodyMedium.tnum())
        when (entry.status) {
          OffloadStatus.Downloading ->
            Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
              if (running) {
                LinearWavyProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxWidth())
              } else {
                LinearProgressIndicator(
                  progress = { animatedProgress },
                  modifier = Modifier.fillMaxWidth(),
                  trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
              }
            }
          OffloadStatus.Queued ->
            Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
              LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
              )
            }
          else -> Unit
        }
      }
    },
    trailingContent = {
      AnimatedVisibility(
        visible = done,
        enter = scaleIn(AppMotion.spatialOrSnap(motionOn, fast = true)) + fadeIn(AppMotion.effectsOrSnap(motionOn)),
        exit = scaleOut(AppMotion.spatialOrSnap(motionOn, fast = true)) + fadeOut(AppMotion.effectsOrSnap(motionOn)),
      ) {
        Icon(
          imageVector = DashIcons.Check,
          contentDescription = if (kept) "Saved and kept on Dashcam" else "Verified",
          tint = if (kept) instrumentAmber() else nominalEmerald(),
          modifier = Modifier.size(22.dp),
        )
      }
    },
  )
}

/** Lightweight non-interactive token flown from a verified row to the saved counter. */
@Composable
private fun ClipFlightBadge(isLocked: Boolean) {
  val bg = if (isLocked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
  val fg = if (isLocked) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onPrimary
  val ring = MaterialTheme.colorScheme.surface
  Box(
    modifier = Modifier.size(28.dp).background(bg, CircleShape).border(1.5.dp, ring, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = if (isLocked) DashIcons.Lock else DashIcons.Check,
      contentDescription = null,
      tint = fg,
      modifier = Modifier.size(16.dp),
    )
  }
}

internal fun computeOverallProgress(entries: List<OffloadEntry>): Float {
  if (entries.isEmpty()) return 0f
  val totalBytes = entries.sumOf { it.segment.sizeBytes.coerceAtLeast(0L) }
  if (totalBytes <= 0L) {
    val sum = entries.sumOf { if (it.isVerifiedDone()) 1.0 else it.progress.coerceIn(0f, 1f).toDouble() }
    return (sum / entries.size).toFloat().coerceIn(0f, 1f)
  }
  val doneBytes =
    entries.sumOf { entry ->
      val frac = if (entry.isVerifiedDone()) 1f else entry.progress.coerceIn(0f, 1f)
      (entry.segment.sizeBytes.coerceAtLeast(0L) * frac).toDouble()
    }
  return (doneBytes / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
}

private fun statusText(e: OffloadEntry): String =
  when (e.status) {
    OffloadStatus.Queued -> "Waiting · ${formatBytes(e.segment.sizeBytes)}"
    OffloadStatus.Downloading -> "${(e.progress * 100).toInt()}% of ${formatBytes(e.segment.sizeBytes)}"
    OffloadStatus.Verified -> "Verified · clearing on the Dashcam"
    OffloadStatus.Cleared -> "Verified and cleared on the Dashcam"
    OffloadStatus.KeptOnDashcam ->
      if (e.segment.sha256Hex.isBlank()) "Saved · kept on the Dashcam (no checksum to verify)" else "Verified · kept on the Dashcam (locked)"
    OffloadStatus.Failed -> "Couldn't finish: ${e.error ?: "link dropped"} · resumes next time"
  }

fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1L shl 30 -> "${(bytes * 10 / (1L shl 30)) / 10.0} GB"
    bytes >= 1L shl 20 -> "${bytes / (1L shl 20)} MB"
    bytes >= 1L shl 10 -> "${bytes / (1L shl 10)} KB"
    else -> "$bytes B"
  }

@Preview
@Composable
private fun OffloadLightPreview() = DashPreview(dark = false) { OffloadQueueScreen(SampleData.offloadState, true, {}, {}, {}, {}) }

@Preview
@Composable
private fun OffloadDarkPreview() =
  DashPreview(dark = true) { OffloadQueueScreen(SampleData.offloadState.copy(running = false), false, {}, {}, {}, {}) }

@Preview
@Composable
private fun OffloadEmptyLightPreview() = DashPreview(dark = false) { OffloadQueueScreen(OffloadState(), true, {}, {}, {}, {}) }

@Preview
@Composable
private fun OffloadEmptyPreview() = DashPreview(dark = true) { OffloadQueueScreen(OffloadState(), true, {}, {}, {}, {}) }
