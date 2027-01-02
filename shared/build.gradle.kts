import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
  alias(appkit.plugins.kotlin.multiplatform)
  alias(appkit.plugins.kotlin.multiplatform.library)
  alias(appkit.plugins.compose.multiplatform)
  alias(appkit.plugins.compose.compiler)
  alias(appkit.plugins.kotlin.serialization)
}

kotlin {
  android {
    namespace = libs.versions.sharedNameSpace.get()
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
    minSdk = libs.versions.minSdk.get().toInt()
    androidResources.enable = true
    compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
  }
  jvm("desktop") { compilerOptions { jvmTarget.set(JvmTarget.JVM_21) } }

  // `jvmCommonMain`: java.io/java.nio code shared by Android and Desktop (offload storage, fsync).
  @OptIn(ExperimentalKotlinGradlePluginApi::class)
  applyDefaultHierarchyTemplate {
    common {
      group("jvmCommon") {
        withJvm()
        withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
      }
    }
  }

  sourceSets {
    commonMain.dependencies {
      implementation(libs.nucleus.media.player)
      implementation(appkit.bundles.compose.mp)
      implementation(appkit.bundles.lifecycle.mp)
      implementation(appkit.navigationevent.compose)
      implementation(appkit.bundles.kotlin)
      implementation(appkit.kotlinx.collections.immutable)
      implementation(appkit.bundles.multiplatform.settings)
      // Pairing QR on the Companion (ShowPairQr).
      implementation(libs.qrose)
      // Phase 3 secure link: P-256 Noise + AES-GCM, CBOR frames, secrets and LAN discovery from AppKit,
      // and the Ktor CIO pairing listener / WebSocket client (both targets are JVM).
      implementation(appkit.cryptography.core)
      implementation(appkit.kotlinx.serialization.cbor)
      api(appkit.appkit.backup.crypto)
      api(appkit.appkit.lan.discovery)
      api(appkit.ktor.server.core)
      api(appkit.ktor.server.cio)
      api(appkit.ktor.server.websockets)
      api(appkit.ktor.client.core)
      api(appkit.ktor.client.websockets)
      api(libs.ktor.client.cio)
      // AppKit: theme (ExpressiveAppTheme + theme reveal), shared UI + ui-nav helpers, updater UI/core,
      // diagnostics and sample mode. api so the app modules can initialize and host them.
      api(appkit.bundles.appkit.theme)
      api(appkit.bundles.appkit.ui)
      api(appkit.bundles.appkit.energy)
      api(appkit.bundles.appkit.updater.play.clean)
      api(appkit.bundles.appkit.diagnostics)
      api(appkit.appkit.sample.mode)
      api(appkit.appkit.onboarding)
    }
    androidMain.dependencies {
      implementation(appkit.androidx.activity.compose)
      implementation(appkit.androidx.core.ktx)
      implementation(appkit.kotlinx.coroutines.android)
      // Pure Android Jetpack Compose Navigation 2.10.2 (SeekableTransitionState predictive back).
      implementation(appkit.androidx.navigation.compose)
      implementation(appkit.androidx.compose.animation)
      implementation(appkit.cryptography.provider.jdk)
    }
    val desktopMain by getting {
      dependencies {
        // Non-Android CMP Navigation scoped strictly to desktopMain.
        implementation(appkit.navigation.compose.mp)
        implementation(appkit.kotlinx.coroutines.swing)
        implementation(appkit.cryptography.provider.jdk)
      }
    }
    // The one approved unit test: P-256 Noise/AEAD test vectors (AGENTS.md exception).
    val desktopTest by getting {
      dependencies {
        implementation(appkit.kotlin.test)
        implementation(appkit.kotlinx.coroutines.test)
      }
    }
  }
}

compose.resources {
  publicResClass = false
  packageOfResClass = "io.github.raghavsatyadev.dashlink.shared.resources"
}

// The brief and CI call it `jvmTest`; the desktop JVM target is named `desktop`.
tasks.register("jvmTest") {
  group = "verification"
  dependsOn("desktopTest")
}
