package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.reflect.KClass

/**
 * Platform-backed navigation handle wrapping `NavHostController` (Google `navigation-compose:2.10.2`
 * on Android, `org.jetbrains.androidx.navigation:navigation-compose:2.10.0` on Desktop).
 */
@Stable
interface AppNav {
  /** Reactive Compose check: true when the active top destination matches [routeClass]. */
  @Composable fun isCurrent(routeClass: KClass<out AppRoute>): Boolean

  /** Non-composable snapshot check of the active top destination. */
  fun isCurrentNow(routeClass: KClass<out AppRoute>): Boolean

  /** Reactive Compose check: true when [routeClass] is anywhere on the active back stack. */
  @Composable fun hasRouteInStack(routeClass: KClass<out AppRoute>): Boolean

  /** Non-composable snapshot check for whether any of [routeClasses] is currently on the stack. */
  fun hasAnyRouteNow(vararg routeClasses: KClass<out AppRoute>): Boolean

  /** Opens [route] on top (`launchSingleTop = true`). */
  fun open(route: AppRoute)

  /** Pops one screen when there is a previous entry; root stays so OS handles back-to-home. */
  fun back()

  /** Replaces the current top screen with [route]. */
  fun replace(route: AppRoute)

  /** Pops down to [popUpToClass] (inclusive) and pushes [route]. */
  fun replaceFrom(popUpToClass: KClass<out AppRoute>, route: AppRoute)

  /** Pops back to [routeClass] without removing it (unless [inclusive] is true). */
  fun popBackTo(routeClass: KClass<out AppRoute>, inclusive: Boolean = false)

  /** Clears the stack and starts again at [root] (role switch, pairing done, Blackout). */
  fun resetTo(root: AppRoute)
}

@Composable expect fun rememberAppNav(): AppNav

val LocalAppNav = staticCompositionLocalOf<AppNav> { error("No AppNav provided") }
