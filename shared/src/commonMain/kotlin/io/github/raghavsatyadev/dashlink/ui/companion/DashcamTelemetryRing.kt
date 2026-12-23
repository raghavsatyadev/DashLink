package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.ViewfinderBg

/**
 * Live REC & Noise-pairing telemetry ring overlaid on the hero viewfinder. Draws corner framing
 * brackets, a rotating luminous telemetry sweep, and a subtle sonar pulse while recording.
 */
@Composable
internal fun ViewfinderReticle(recording: Boolean, modifier: Modifier = Modifier) {
  val motionOn = animationsEnabled()
  val accent = MaterialTheme.colorScheme.primary
  val spinDeg =
    if (recording && motionOn) {
      rememberInfiniteTransition(label = "telemetryRing")
        .animateFloat(
          initialValue = 0f,
          targetValue = 360f,
          animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
          label = "telemetrySpin",
        )
        .value
    } else 0f
  val pulse =
    if (recording && motionOn) {
      rememberInfiniteTransition(label = "telemetryPulse")
        .animateFloat(
          initialValue = 0f,
          targetValue = 1f,
          animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Restart),
          label = "telemetryWave",
        )
        .value
    } else 0f

  Canvas(modifier) {
    val inset = 10.dp.toPx()
    val arm = 12.dp.toPx()
    val stroke = 1.5.dp.toPx()
    val bracketColor = Color.White.copy(alpha = 0.28f)
    val tickColor = Color.White.copy(alpha = 0.16f)
    val w = size.width
    val h = size.height

    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
      drawLine(bracketColor, Offset(x, y), Offset(x + dx, y), stroke, StrokeCap.Round)
      drawLine(bracketColor, Offset(x, y), Offset(x, y + dy), stroke, StrokeCap.Round)
    }
    corner(inset, inset, arm, arm)
    corner(w - inset, inset, -arm, arm)
    corner(inset, h - inset, arm, -arm)
    corner(w - inset, h - inset, -arm, -arm)

    val midY = h * 0.5f
    val midX = w * 0.5f
    val center = Offset(midX, midY)
    val ringR = minOf(w, h) * 0.24f

    drawCircle(
      color = (if (recording) RecRed else accent).copy(alpha = 0.18f),
      radius = ringR,
      center = center,
      style = Stroke(width = 1.25.dp.toPx()),
    )
    if (recording && pulse > 0f) {
      drawCircle(
        color = RecRed.copy(alpha = (1f - pulse) * 0.36f),
        radius = ringR * (0.88f + pulse * 0.45f),
        center = center,
        style = Stroke(width = 1.5.dp.toPx()),
      )
    }
    rotate(degrees = spinDeg, pivot = center) {
      val topLeft = Offset(midX - ringR, midY - ringR)
      val arcSize = Size(ringR * 2f, ringR * 2f)
      drawArc(
        brush =
          Brush.sweepGradient(
            0.0f to Color.Transparent,
            0.70f to (if (recording) RecRed else accent).copy(alpha = 0.42f),
            1.0f to Color.White.copy(alpha = 0.65f),
            center = center,
          ),
        startAngle = 0f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
      )
    }

    val tick = 5.dp.toPx()
    drawLine(tickColor, Offset(inset, midY), Offset(inset + tick, midY), stroke, StrokeCap.Round)
    drawLine(tickColor, Offset(w - inset - tick, midY), Offset(w - inset, midY), stroke, StrokeCap.Round)
    drawLine(tickColor, Offset(midX - 8.dp.toPx(), midY), Offset(midX + 8.dp.toPx(), midY), stroke, StrokeCap.Round)
    drawLine(tickColor, Offset(midX, midY - 8.dp.toPx()), Offset(midX, midY + 8.dp.toPx()), stroke, StrokeCap.Round)
  }
}

@Preview
@Composable
private fun ViewfinderReticleRecordingPreview() {
  DashPreview(dark = true) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(ViewfinderBg)) {
      ViewfinderReticle(recording = true, modifier = Modifier.matchParentSize())
    }
  }
}

@Preview
@Composable
private fun ViewfinderReticleIdlePreview() {
  DashPreview(dark = false) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(ViewfinderBg)) {
      ViewfinderReticle(recording = false, modifier = Modifier.matchParentSize())
    }
  }
}
