package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey

/** The one back stack; screens get lambdas from the entry provider, never this object. */
@Stable
class AppNav(val backStack: NavBackStack<NavKey>) {
  val current: NavKey?
    get() = backStack.lastOrNull()

  /** Opens [key] on top unless it is already showing. */
  fun open(key: NavKey) {
    if (backStack.lastOrNull() != key) backStack.add(key)
  }

  /** Pops one screen; the root stays. */
  fun back() {
    if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
  }

  /** Replaces the top screen with [key]. */
  fun replace(key: NavKey) {
    if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex)
    backStack.add(key)
  }

  /** Clears the stack and starts again at [root] (role switch, pairing done, Blackout). */
  fun resetTo(root: NavKey) {
    backStack.clear()
    backStack.add(root)
  }
}

val LocalAppNav = staticCompositionLocalOf<AppNav> { error("No AppNav provided") }
