package io.github.raghavsatyadev.dashlink.update

import android.content.Context
import java.io.File

/**
 * Flavor-gated APK installer for Client-pushed updates.
 * - `Dev` and `Git` delegate to `AppKit:updater-android-installer` (`installLocalApk(..., silent = true)`).
 * - `Prod` is a no-op that never references `updater-android-installer`.
 */
interface DashcamUpdateInstaller {
  val supported: Boolean

  /** Installs [apkFile]; returns null on success or an error message on failure. */
  suspend fun install(context: Context, apkFile: File): String?
}
