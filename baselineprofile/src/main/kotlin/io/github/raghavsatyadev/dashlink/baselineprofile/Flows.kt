package io.github.raghavsatyadev.dashlink.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import io.github.raghavsatyadev.appkit.benchmark.startAndWait

/** The live view and players never go fully idle, so waits are capped. */
private const val IDLE_MS = 2_000L

/**
 * Cold start as the Companion, past the first-run screens and into sample mode: in-memory dashcams,
 * no pairing and no network. Sample mode ends with the process, so every start turns it on again.
 */
fun MacrobenchmarkScope.startInSampleMode() {
  pressHome()
  startAndWait()
  // The guide shows on the first launch, the logs prompt on the one after it.
  tapIfShown(By.text("Skip"), 4_000)
  tapIfShown(By.text("Not now"), 4_000)
  tapIfShown(By.text("Explore with sample dashcams"), 4_000)
  check(device.wait(Until.hasObject(By.text("Open Live View")), 8_000)) {
    "The sample dashcams never appeared on Home"
  }
}

/** Home, a dashcam's tabs (shared-element grow from its card) and its remote settings. */
fun MacrobenchmarkScope.dashcamJourney() {
  scrollScreen(repeats = 1)
  tap(By.text("Details"))
  tap(By.text("Clips"))
  scrollScreen(repeats = 1)
  tap(By.textStartsWith("Events"))
  tap(By.text("Overview"))
  tap(By.desc("Dashcam settings"))
  scrollScreen()
  goBack()
  goBack()
}

/** Live view, the clip player and the download queue. */
fun MacrobenchmarkScope.liveAndClipsJourney() {
  tap(By.text("Open Live View"))
  goBack()
  tap(By.text("Highway NH48"))
  scrollScreen(repeats = 1)
  goBack()
  tap(By.text("Sync Clips"))
  goBack()
}

fun MacrobenchmarkScope.settingsJourney() {
  tap(By.desc("Settings"))
  scrollScreen(repeats = 3)
  goBack()
}

/**
 * Taps [selector] once it shows up, finding it afresh for every try: a transition between the find
 * and the tap leaves a held object stale. Fails when it never appears, so a blocked run doesn't
 * ship a profile without the main screens.
 */
fun MacrobenchmarkScope.tap(selector: BySelector) {
  check(tapIfShown(selector, 8_000)) { "Not on screen: $selector" }
}

/** Taps [selector] if it appears within [timeoutMs]; returns whether it did. */
fun MacrobenchmarkScope.tapIfShown(selector: BySelector, timeoutMs: Long): Boolean {
  if (!device.wait(Until.hasObject(selector), timeoutMs)) return false
  repeat(3) {
    val target = device.findObject(selector) ?: return false
    try {
      target.click()
      device.waitForIdle(IDLE_MS)
      return true
    } catch (_: StaleObjectException) {
      device.waitForIdle(IDLE_MS)
    }
  }
  return false
}

/** Swipes the middle of the screen up and back down. */
fun MacrobenchmarkScope.scrollScreen(repeats: Int = 2) {
  val x = device.displayWidth / 2
  val top = device.displayHeight / 3
  val bottom = device.displayHeight * 2 / 3
  repeat(repeats) {
    device.swipe(x, bottom, x, top, 15)
    device.waitForIdle(IDLE_MS)
  }
  repeat(repeats) {
    device.swipe(x, top, x, bottom, 15)
    device.waitForIdle(IDLE_MS)
  }
}

fun MacrobenchmarkScope.goBack() {
  device.pressBack()
  device.waitForIdle(IDLE_MS)
}
