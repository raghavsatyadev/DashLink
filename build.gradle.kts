plugins {
  alias(appkit.plugins.android.application) apply false
  alias(appkit.plugins.android.test) apply false
  alias(appkit.plugins.baselineprofile) apply false
  alias(appkit.plugins.kotlin.multiplatform) apply false
  alias(appkit.plugins.kotlin.jvm) apply false
  alias(appkit.plugins.kotlin.multiplatform.library) apply false
  alias(appkit.plugins.compose.multiplatform) apply false
  alias(appkit.plugins.compose.compiler) apply false
  alias(appkit.plugins.hotswan.compiler) apply false
  alias(appkit.plugins.kotlin.serialization) apply false
  alias(appkit.plugins.ksp) apply false
  alias(appkit.plugins.room3) apply false
}

// The androidx tooling libs (compose-ui) run ahead of Compose Multiplatform, which maps animation,
// foundation, runtime and ui to an older androidx release on Android. Mixed Compose versions crash
// R8 builds at runtime (NoClassDefFoundError: ComposeUiFlags), so Android pins every androidx
// Compose core group to compose-ui. Desktop (desktop*/jvm*/common*/metadata*) stays on CMP.
val composeUi: String = appkit.versions.compose.ui.get()
val alignedComposeGroups =
  setOf("androidx.compose.animation", "androidx.compose.foundation", "androidx.compose.runtime", "androidx.compose.ui")

fun Configuration.alignAndroidCompose() =
  resolutionStrategy.eachDependency {
    val ripple = requested.group == "androidx.compose.material" && requested.name.startsWith("material-ripple")
    if (requested.group in alignedComposeGroups || ripple) {
      useVersion(composeUi)
      because("one androidx Compose version on Android")
    }
  }

subprojects {
  // Android app and baseline-profile test modules: every configuration is Android.
  listOf("com.android.application", "com.android.test").forEach { id ->
    plugins.withId(id) { configurations.configureEach { alignAndroidCompose() } }
  }
  // KMP shared module: only its android* configurations, never desktop/jvm/common/metadata.
  plugins.withId("com.android.kotlin.multiplatform.library") {
    configurations.matching { it.name.startsWith("android", ignoreCase = true) }.configureEach { alignAndroidCompose() }
  }
}
