package io.github.raghavsatyadev.dashlink.ui.onboarding

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
private fun rememberPhase(durationMs: Int, label: String, reverse: Boolean = false): Float {
  if (!animationsEnabled()) return 0.4f
  val transition = rememberInfiniteTransition(label = label)
  val value by
    transition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = durationMs, easing = LinearEasing),
          repeatMode = if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
        ),
      label = "${label}_val",
    )
  return value
}

/**
 * Animated car windshield + dashcam lens graphic with sweeping road horizon lines and pulsing REC
 * indicator for the role-selection step.
 */
@Composable
fun DashcamWindshieldGraphic(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val primary = colors.primary
  val secondary = colors.secondary
  val amber = instrumentAmber()
  val sweep = rememberPhase(durationMs = 3400, label = "windshieldSweep")
  val pulse = rememberPhase(durationMs = 1500, label = "recPulse", reverse = true)

  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val cy = h * 0.52f
    val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

    // Windshield trapezoid frame
    val topW = w * 0.56f
    val botW = w * 0.78f
    val frameH = h * 0.62f
    val topY = cy - frameH * 0.52f
    val botY = cy + frameH * 0.48f
    val glass =
      Path().apply {
        moveTo(cx - topW / 2f, topY)
        lineTo(cx + topW / 2f, topY)
        lineTo(cx + botW / 2f, botY)
        lineTo(cx - botW / 2f, botY)
        close()
      }
    drawPath(
      path = glass,
      brush =
        Brush.verticalGradient(
          colors = listOf(primary.copy(alpha = 0.16f), secondary.copy(alpha = 0.08f)),
          startY = topY,
          endY = botY,
        ),
    )
    drawPath(path = glass, color = primary.copy(alpha = 0.55f), style = stroke)

    // Horizon & perspective road lines inside windshield
    val horizonY = topY + frameH * 0.48f
    drawLine(
      color = secondary.copy(alpha = 0.35f),
      start = Offset(cx - topW * 0.46f, horizonY),
      end = Offset(cx + topW * 0.46f, horizonY),
      strokeWidth = 1.5.dp.toPx(),
      cap = StrokeCap.Round,
    )
    // Left and right lane edges
    drawLine(
      color = primary.copy(alpha = 0.42f),
      start = Offset(cx - w * 0.04f, horizonY),
      end = Offset(cx - botW * 0.28f, botY - 4.dp.toPx()),
      strokeWidth = 2.dp.toPx(),
      cap = StrokeCap.Round,
    )
    drawLine(
      color = primary.copy(alpha = 0.42f),
      start = Offset(cx + w * 0.04f, horizonY),
      end = Offset(cx + botW * 0.28f, botY - 4.dp.toPx()),
      strokeWidth = 2.dp.toPx(),
      cap = StrokeCap.Round,
    )
    // Animated center dashed road markers flowing toward the viewer
    for (i in 0 until 3) {
      val t = (sweep + i / 3f) % 1f
      val y0 = horizonY + (botY - horizonY) * (t * t)
      val y1 = horizonY + (botY - horizonY) * ((t + 0.14f).coerceAtMost(1f)).let { it * it }
      drawLine(
        color = amber.copy(alpha = (1f - t) * 0.85f),
        start = Offset(cx, y0),
        end = Offset(cx, y1),
        strokeWidth = (1.8f + t * 2.4f).dp.toPx(),
        cap = StrokeCap.Round,
      )
    }

    // Mounted dashcam body at top-center of windshield
    val camW = w * 0.22f
    val camH = h * 0.19f
    val camLeft = cx - camW / 2f
    val camTop = topY + 8.dp.toPx()
    drawRoundRect(
      color = colors.surfaceContainerHighest,
      topLeft = Offset(camLeft, camTop),
      size = Size(camW, camH),
      cornerRadius = CornerRadius(10.dp.toPx()),
    )
    drawRoundRect(
      color = primary,
      topLeft = Offset(camLeft, camTop),
      size = Size(camW, camH),
      cornerRadius = CornerRadius(10.dp.toPx()),
      style = stroke,
    )

    // Lens aperture + pulsing REC dot
    val lensCenter = Offset(cx, camTop + camH / 2f)
    val lensR = min(camW, camH) * 0.32f
    drawCircle(color = primary.copy(alpha = 0.25f), radius = lensR * 1.35f, center = lensCenter)
    drawCircle(color = primary, radius = lensR, center = lensCenter, style = Stroke(2.dp.toPx()))
    drawCircle(
      color = RecRed.copy(alpha = 0.45f + 0.55f * pulse),
      radius = 3.5.dp.toPx(),
      center = Offset(camLeft + camW - 9.dp.toPx(), camTop + 8.dp.toPx()),
    )
  }
}

/**
 * Animated loop-recording storage ring with traveling crash-safe fMP4 segments and a locked event
 * shield arc.
 */
@Composable
fun LoopRecordingGraphic(modifier: Modifier = Modifier) {
  val primary = MaterialTheme.colorScheme.primary
  val emerald = nominalEmerald()
  val amber = instrumentAmber()
  val phase = rememberPhase(durationMs = 3600, label = "loopRing")
  val breath = rememberPhase(durationMs = 2000, label = "loopBreath", reverse = true)

  Canvas(modifier = modifier) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val radius = min(size.width, size.height) * 0.36f
    val topLeft = Offset(cx - radius, cy - radius)
    val arcSize = Size(radius * 2f, radius * 2f)
    val ringStroke = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)

    // Base storage loop track
    drawCircle(
      color = primary.copy(alpha = 0.14f),
      radius = radius,
      center = Offset(cx, cy),
      style = ringStroke,
    )

    // Rotating loop-recording active arc
    drawArc(
      color = primary,
      startAngle = phase * 360f,
      sweepAngle = 150f,
      useCenter = false,
      topLeft = topLeft,
      size = arcSize,
      style = ringStroke,
    )

    // Protected locked-event sector
    drawArc(
      color = amber,
      startAngle = 215f,
      sweepAngle = 62f,
      useCenter = false,
      topLeft = topLeft,
      size = arcSize,
      style = ringStroke,
    )

    // Traveling segment dot along the ring
    val angleRad = (phase * 360f + 150f) * PI.toFloat() / 180f
    val dotPos = Offset(cx + cos(angleRad) * radius, cy + sin(angleRad) * radius)
    drawCircle(color = emerald, radius = 6.dp.toPx(), center = dotPos)

    // Center blackout / recording badge
    drawCircle(
      color = primary.copy(alpha = 0.12f + 0.08f * breath),
      radius = radius * 0.56f,
      center = Offset(cx, cy),
    )
    drawCircle(
      color = RecRed.copy(alpha = 0.55f + 0.45f * breath),
      radius = 8.dp.toPx(),
      center = Offset(cx, cy),
    )
  }
}

@Preview(name = "Onboarding graphics light", showBackground = true)
@Composable
private fun DashLinkOnboardingGraphicsLightPreview() =
  DashPreview(dark = false) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      DashcamWindshieldGraphic(Modifier.size(160.dp, 120.dp))
      LoopRecordingGraphic(Modifier.size(120.dp))
    }
  }

@Preview(name = "Onboarding graphics dark", showBackground = true)
@Composable
private fun DashLinkOnboardingGraphicsDarkPreview() =
  DashPreview(dark = true) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      DashcamWindshieldGraphic(Modifier.size(160.dp, 120.dp))
      LoopRecordingGraphic(Modifier.size(120.dp))
    }
  }
