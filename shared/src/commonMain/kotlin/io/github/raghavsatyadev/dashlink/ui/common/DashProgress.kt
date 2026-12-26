@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.raghavsatyadev.appkit.motion.animationsEnabled

/** Full-width wavy progress, flat when animations are off. A null [progress] is indeterminate. */
@Composable
internal fun DashProgress(progress: (() -> Float)? = null) {
  val modifier = Modifier.fillMaxWidth()
  val motionOn = animationsEnabled()
  when {
    progress == null && motionOn -> LinearWavyProgressIndicator(modifier = modifier)
    progress == null -> LinearProgressIndicator(modifier = modifier)
    motionOn -> LinearWavyProgressIndicator(progress = progress, modifier = modifier)
    else -> LinearProgressIndicator(progress = progress, modifier = modifier)
  }
}
