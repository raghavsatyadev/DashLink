@file:OptIn(ExperimentalSharedTransitionApi::class)

package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.appkit.nav3.LocalSharedTransitionScope
import io.github.raghavsatyadev.appkit.nav3.NavTransitions

/**
 * The one NavDisplay for both roles and both platforms. One hoisted scene state drives every back
 * (edge swipe, back key, toolbar arrow), so predictive back and the card-to-detail container
 * transform follow the finger without a hand-off.
 */
@Composable
fun AppNavDisplay(nav: AppNav, env: AppEnv) {
  val backStack = nav.backStack
  val provider =
    remember(nav, env) {
      entryProvider<NavKey> {
        commonEntries(nav, env)
        dashcamEntries(nav, env)
        companionEntries(nav, env)
      }
    }
  val motionOn = animationsEnabled()
  val push = NavTransitions.push<NavKey>()
  val pop = NavTransitions.pop<NavKey>()
  val predictivePop = NavTransitions.predictivePop<NavKey>()
  val snap = EnterTransition.None togetherWith ExitTransition.None
  SharedTransitionLayout {
    // Without a shared scope the card-to-detail bounds are off as well.
    CompositionLocalProvider(
      LocalAppNav provides nav,
      LocalSharedTransitionScope provides if (motionOn) this else null,
    ) {
      val onBack: () -> Unit = nav::back
      val entries =
        rememberDecoratedNavEntries(
          backStack = backStack,
          entryDecorators =
            listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
          entryProvider = provider,
        )
      val sceneState =
        rememberSceneState(
          entries = entries,
          sceneStrategies = listOf(SinglePaneSceneStrategy()),
          sharedTransitionScope = this,
          onBack = onBack,
        )
      val backEventState = rememberNavigationEventState(sceneState)
      NavigationBackHandler(sceneState, backEventState, onBackCompleted = onBack)
      NavDisplay(
        sceneState = sceneState,
        navigationEventState = backEventState,
        transitionSpec = { if (motionOn) push() else snap },
        popTransitionSpec = { if (motionOn) pop() else snap },
        predictivePopTransitionSpec = { edge -> if (motionOn) predictivePop(edge) else snap },
      )
    }
  }
}
