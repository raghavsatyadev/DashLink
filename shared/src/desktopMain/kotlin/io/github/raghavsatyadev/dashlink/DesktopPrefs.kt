package io.github.raghavsatyadev.dashlink

import com.russhwolf.settings.PreferencesSettings
import java.util.prefs.Preferences

/** Desktop prefs in their own node per variant, so a dev build never touches the installed app's. */
fun desktopPrefs(dev: Boolean): AppPrefs =
  AppPrefs(PreferencesSettings(Preferences.userRoot().node(if (dev) "dashlink-dev" else "dashlink")))
