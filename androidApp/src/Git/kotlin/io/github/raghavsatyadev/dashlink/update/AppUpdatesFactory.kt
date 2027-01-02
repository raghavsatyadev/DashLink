package io.github.raghavsatyadev.dashlink.update

import android.app.Activity
import android.content.Context
import io.github.raghavsatyadev.appkit.updater.AppUpdates
import io.github.raghavsatyadev.appkit.updater.GitHubReleasesClient
import io.github.raghavsatyadev.appkit.updater.android.AndroidGitHubUpdater
import io.github.raghavsatyadev.dashlink.BuildConfig

/** Git flavor self-updater from GitHub Releases (`raghavsatyadev/DashLink`). */
fun createAppUpdates(context: Context, currentActivity: () -> Activity?): AppUpdates =
  AndroidGitHubUpdater(
    context = context,
    client =
      GitHubReleasesClient(
        owner = "raghavsatyadev",
        repo = "DashLink",
        userAgent = "DashLink-Android/${BuildConfig.VERSION_NAME}",
      ),
    currentVersion = BuildConfig.VERSION_NAME,
    currentActivity = currentActivity,
  )
