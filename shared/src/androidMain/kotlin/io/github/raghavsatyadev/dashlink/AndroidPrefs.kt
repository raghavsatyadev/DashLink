package io.github.raghavsatyadev.dashlink

import android.content.Context
import com.russhwolf.settings.SharedPreferencesSettings

/**
 * Device-protected prefs so Direct Boot (`LOCKED_BOOT_COMPLETED` / HOME launcher before unlock)
 * can read the role and dash-ready flag without crashing on credential-encrypted storage.
 */
fun androidPrefs(context: Context): AppPrefs {
  val storage = context.createDeviceProtectedStorageContext()
  return AppPrefs(SharedPreferencesSettings(storage.getSharedPreferences("dashlink_prefs", Context.MODE_PRIVATE)))
}
