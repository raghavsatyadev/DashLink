@file:OptIn(ExperimentalSharedTransitionApi::class)

package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.appkit.nav.AppNavTransitions
import io.github.raghavsatyadev.appkit.nav.LocalSharedTransitionScope
import io.github.raghavsatyadev.appkit.nav.ProvideNavVisibility
import io.github.raghavsatyadev.appkit.nav.serializableNavType
import kotlin.reflect.KClass
import kotlin.reflect.typeOf

internal class AndroidAppNav(val controller: NavHostController) : AppNav {
  @Composable
  override fun isCurrent(routeClass: KClass<out AppRoute>): Boolean {
    val entry by controller.currentBackStackEntryAsState()
    return entry?.destination?.hasRoute(routeClass) == true
  }

  override fun isCurrentNow(routeClass: KClass<out AppRoute>): Boolean =
    controller.currentBackStackEntry?.destination?.hasRoute(routeClass) == true

  @Composable
  override fun hasRouteInStack(routeClass: KClass<out AppRoute>): Boolean {
    val entry by controller.currentBackStackEntryAsState()
    return entry?.destination?.hasRoute(routeClass) == true ||
      runCatching { controller.getBackStackEntry(routeClass) }.isSuccess
  }

  override fun hasAnyRouteNow(vararg routeClasses: KClass<out AppRoute>): Boolean =
    routeClasses.any { cls ->
      controller.currentBackStackEntry?.destination?.hasRoute(cls) == true ||
        runCatching { controller.getBackStackEntry(cls) }.isSuccess
    }

  override fun open(route: AppRoute) {
    controller.navigate(route) { launchSingleTop = true }
  }

  override fun back() {
    if (controller.previousBackStackEntry != null) {
      controller.popBackStack()
    }
  }

  override fun replace(route: AppRoute) {
    val cur = controller.currentBackStackEntry?.destination
    val curRoute = cur?.route
    controller.navigate(route) {
      if (curRoute != null) {
        popUpTo(curRoute) { inclusive = true }
      } else if (cur != null) {
        popUpTo(cur.id) { inclusive = true }
      }
      launchSingleTop = true
    }
  }

  override fun replaceFrom(popUpToClass: KClass<out AppRoute>, route: AppRoute) {
    controller.navigate(route) {
      popUpTo(popUpToClass) { inclusive = true }
      launchSingleTop = true
    }
  }

  override fun popBackTo(routeClass: KClass<out AppRoute>, inclusive: Boolean) {
    controller.popBackStack(routeClass, inclusive)
  }

  override fun resetTo(root: AppRoute) {
    controller.navigate(root) {
      popUpTo(controller.graph.id) { inclusive = true }
      launchSingleTop = true
    }
  }
}

@Composable
actual fun rememberAppNav(): AppNav {
  val controller = rememberNavController()
  return remember(controller) { AndroidAppNav(controller) }
}

@Composable
actual fun AppNavDisplay(
  nav: AppNav,
  env: AppEnv,
  startRoute: AppRoute,
) {
  val controller = (nav as AndroidAppNav).controller
  val motionOn = animationsEnabled()
  val initialStart = remember { startRoute }
  SharedTransitionLayout {
    CompositionLocalProvider(
      LocalAppNav provides nav,
      LocalSharedTransitionScope provides if (motionOn) this else null,
    ) {
      NavHost(
        navController = controller,
        startDestination = initialStart,
        enterTransition = { AppNavTransitions.pushEnter(motionOn) },
        exitTransition = { AppNavTransitions.pushExit(motionOn) },
        popEnterTransition = { AppNavTransitions.popEnter(motionOn) },
        popExitTransition = { AppNavTransitions.popExit(motionOn) },
        predictivePopEnterTransition = {
          if (initialState.destination.hasRoute<DashcamDetail>() && targetState.destination.hasRoute<Home>()) {
            AppNavTransitions.containerPopEnter
          } else {
            AppNavTransitions.predictivePopEnter(motionOn)
          }
        },
        predictivePopExitTransition = {
          if (initialState.destination.hasRoute<DashcamDetail>() && targetState.destination.hasRoute<Home>()) {
            AppNavTransitions.containerPopExit(enabled = motionOn)
          } else {
            AppNavTransitions.predictivePopExit(motionOn)
          }
        },
      ) {
        registerDashLinkGraph(nav, env, motionOn)
      }
    }
  }
}

private fun NavGraphBuilder.registerDashLinkGraph(
  nav: AppNav,
  env: AppEnv,
  motionOn: Boolean,
) {
  composable<Onboarding> { ProvideNavVisibility(this) { OnboardingEntry(nav, env) } }
  composable<Settings> { ProvideNavVisibility(this) { SettingsEntry(nav, env) } }
  composable<Diagnostics> { ProvideNavVisibility(this) { DiagnosticsEntry(nav) } }
  composable<About> { ProvideNavVisibility(this) { AboutEntry(nav, env) } }

  composable<DashOemSurvival> { ProvideNavVisibility(this) { DashOemSurvivalEntry(nav, env) } }
  composable<DashScanPair> { ProvideNavVisibility(this) { DashScanPairEntry(nav, env) } }
  composable<DashConfirmCode> { entry ->
    ProvideNavVisibility(this) { DashConfirmCodeEntry(entry.toRoute(), nav, env) }
  }
  composable<DashReady> { ProvideNavVisibility(this) { DashReadyEntry(nav, env) } }
  composable<DashcamHome> { ProvideNavVisibility(this) { DashcamHomeEntry(nav, env) } }
  composable<Blackout> { ProvideNavVisibility(this) { BlackoutEntry(nav, env) } }
  composable<DashStatusOverlay> { ProvideNavVisibility(this) { DashStatusOverlayEntry(nav, env) } }
  composable<DashRepair> { ProvideNavVisibility(this) { DashRepairEntry(nav) } }

  composable<ShowPairQr> { ProvideNavVisibility(this) { ShowPairQrEntry(nav, env) } }
  composable<PairConfirmCode> { entry ->
    ProvideNavVisibility(this) { PairConfirmCodeEntry(entry.toRoute(), nav, env) }
  }
  composable<PairWaiting> { ProvideNavVisibility(this) { PairWaitingEntry(nav, env) } }
  composable<MountAlignment> { entry ->
    ProvideNavVisibility(this) { MountAlignmentEntry(entry.toRoute(), nav, env) }
  }

  composable<Home>(
    exitTransition = {
      if (targetState.destination.hasRoute<DashcamDetail>()) {
        AppNavTransitions.containerExit(enabled = motionOn)
      } else {
        AppNavTransitions.pushExit(motionOn)
      }
    },
    popEnterTransition = {
      if (initialState.destination.hasRoute<DashcamDetail>()) {
        AppNavTransitions.containerPopEnter
      } else {
        AppNavTransitions.popEnter(motionOn)
      }
    },
  ) {
    ProvideNavVisibility(this) { HomeEntry(nav, env) }
  }

  composable<DashcamDetail>(
    typeMap = mapOf(typeOf<DetailTab>() to serializableNavType<DetailTab>()),
    enterTransition = { AppNavTransitions.containerEnter(motionOn) },
    exitTransition = { AppNavTransitions.pushExit(motionOn) },
    popEnterTransition = { AppNavTransitions.popEnter(motionOn) },
    popExitTransition = {
      if (targetState.destination.hasRoute<Home>()) {
        AppNavTransitions.containerPopExit(enabled = motionOn)
      } else {
        AppNavTransitions.popExit(motionOn)
      }
    },
  ) { entry ->
    ProvideNavVisibility(this) { DashcamDetailEntry(entry.toRoute(), nav, env) }
  }

  composable<LiveView>(
    typeMap = mapOf(typeOf<CameraLens>() to serializableNavType<CameraLens>()),
  ) { entry ->
    ProvideNavVisibility(this) { LiveViewEntry(entry.toRoute(), nav, env) }
  }
  composable<ClipPlayer> { entry ->
    ProvideNavVisibility(this) { ClipPlayerEntry(entry.toRoute(), nav, env) }
  }
  composable<ClipEditor> { entry ->
    ProvideNavVisibility(this) { ClipEditorEntry(entry.toRoute(), nav, env) }
  }
  composable<OffloadQueue> { entry ->
    ProvideNavVisibility(this) { OffloadQueueEntry(entry.toRoute(), nav, env) }
  }
  composable<MotionZoneEditor> { entry ->
    ProvideNavVisibility(this) { MotionZoneEditorEntry(entry.toRoute(), nav, env) }
  }
  composable<RemoteSettings>(
    typeMap = mapOf(typeOf<SettingsSection>() to serializableNavType<SettingsSection>()),
  ) { entry ->
    ProvideNavVisibility(this) { RemoteSettingsEntry(entry.toRoute(), nav, env) }
  }
  composable<PairedDevices> { entry ->
    ProvideNavVisibility(this) { PairedDevicesEntry(entry.toRoute(), nav, env) }
  }
  composable<EnrollCompanion> { entry ->
    ProvideNavVisibility(this) { EnrollCompanionEntry(entry.toRoute(), nav, env) }
  }
}
