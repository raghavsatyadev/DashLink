package io.github.raghavsatyadev.dashlink.update

import android.content.Context
import io.github.raghavsatyadev.appkit.updater.android.installLocalApk
import java.io.File

/** Git flavor installer: silent PackageInstaller session via AppKit. */
fun platformUpdateInstaller(): DashcamUpdateInstaller =
  object : DashcamUpdateInstaller {
    override val supported: Boolean = true

    override suspend fun install(context: Context, apkFile: File): String? =
      installLocalApk(context, apkFile, silent = true)
  }
