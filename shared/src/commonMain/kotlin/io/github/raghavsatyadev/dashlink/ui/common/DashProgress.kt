package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.raghavsatyadev.appkit.energy.EnergyBar
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.LocalAppEnergyHue
import io.github.raghavsatyadev.appkit.energy.rememberContinuousEnergyTime
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import kotlin.math.sin

/** Full-width Borealis energy progress bar. A null [progress] breathes continuously while running. */
@Composable
internal fun DashProgress(
  hue: EnergyHue? = null,
  progress: (() -> Float)? = null,
) {
  val resolvedHue = hue ?: LocalAppEnergyHue.current
  val motionOn = animationsEnabled()
  if (progress != null) {
    EnergyBar(
      progress = { progress().coerceIn(0f, 1f) },
      hue = resolvedHue,
      modifier = Modifier.fillMaxWidth(),
    )
  } else {
    val t = rememberContinuousEnergyTime(active = motionOn, periodSeconds = 1.8f, maxFps = 60)
    EnergyBar(
      progress = {
        if (!motionOn) 0.45f
        else 0.25f + 0.50f * ((sin(t.floatValue * 3.49f) + 1f) * 0.5f)
      },
      hue = resolvedHue,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
