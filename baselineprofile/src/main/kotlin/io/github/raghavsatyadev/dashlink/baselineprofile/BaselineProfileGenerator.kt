package io.github.raghavsatyadev.dashlink.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.raghavsatyadev.appkit.benchmark.BenchmarkEnvironment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup profile (also drives the DEX layout) plus the Companion's main screens, all on sample
 * data. The Dashcam role needs a camera and permissions, so it isn't covered.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
  @get:Rule val rule = BaselineProfileRule()

  @Test fun startup() = collect(startup = true) {}

  @Test fun dashcam() = collect { dashcamJourney() }

  @Test fun liveAndClips() = collect { liveAndClipsJourney() }

  @Test fun settings() = collect { settingsJourney() }

  private fun collect(startup: Boolean = false, journey: MacrobenchmarkScope.() -> Unit) =
    rule.collect(
      packageName =
        BenchmarkEnvironment.targetPackage(default = "io.github.raghavsatyadev.dashlink"),
      includeInStartupProfile = startup,
      maxIterations = 1,
      stableIterations = 1,
    ) {
      startInSampleMode()
      journey()
    }
}
