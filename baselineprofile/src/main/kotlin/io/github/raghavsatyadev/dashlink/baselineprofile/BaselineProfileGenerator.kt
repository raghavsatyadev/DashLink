package io.github.raghavsatyadev.dashlink.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.raghavsatyadev.appkit.benchmark.BenchmarkEnvironment
import io.github.raghavsatyadev.appkit.benchmark.settle
import io.github.raghavsatyadev.appkit.benchmark.startAndWait
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Startup profile (also drives the DEX layout): cold start to the first screen. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
  @get:Rule val rule = BaselineProfileRule()

  @Test
  fun generateStartupProfile() {
    val packageName = BenchmarkEnvironment.targetPackage(default = "io.github.raghavsatyadev.dashlink")
    rule.collect(
      packageName = packageName,
      includeInStartupProfile = true,
      maxIterations = 1,
      stableIterations = 1,
    ) {
      pressHome()
      startAndWait()
      settle()
    }
  }
}
