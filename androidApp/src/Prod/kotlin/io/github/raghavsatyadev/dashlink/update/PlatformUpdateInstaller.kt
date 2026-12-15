package io.github.raghavsatyadev.dashlink.update

import android.content.Context
import java.io.File

/** Prod flavor installer: intentionally disabled (never links updater-android-installer). */
fun platformUpdateInstaller(): DashcamUpdateInstaller =
  object : DashcamUpdateInstaller {
    override val supported: Boolean = false

    override suspend fun install(context: Context, apkFile: File): String =
      "Self-update is not enabled in Prod builds"
  }
