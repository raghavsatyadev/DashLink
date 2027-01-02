package io.github.raghavsatyadev.dashlink.update

import android.app.Activity
import android.content.Context
import io.github.raghavsatyadev.appkit.updater.AppUpdates
import io.github.raghavsatyadev.appkit.updater.NoOpAppUpdates
import io.github.raghavsatyadev.dashlink.BuildConfig

/** Prod flavor self-updater: no-op so ProdRelease never ships GitHub self-update controls. */
fun createAppUpdates(context: Context, currentActivity: () -> Activity?): AppUpdates =
  NoOpAppUpdates(BuildConfig.VERSION_NAME)
