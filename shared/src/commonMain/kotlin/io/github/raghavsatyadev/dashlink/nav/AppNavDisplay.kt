package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable

/**
 * Platform-native `NavHost` for DashLink (`androidx.navigation:navigation-compose:2.10.2` on
 * Android with `SeekableTransitionState` predictive back; `org.jetbrains.androidx.navigation`
 * `2.10.0` strictly on Desktop).
 */
@Composable
expect fun AppNavDisplay(
  nav: AppNav,
  env: AppEnv,
  startRoute: AppRoute,
)
