@file:Suppress("UnstableApiUsage")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
  repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    // AppKit 0.2.0 is published to mavenLocal first (before the JitPack tag), so it wins.
    mavenLocal { content { includeGroup("com.github.raghavsatyadev.AppKit") } }
    google()
    mavenCentral()
    maven("https://jitpack.io") { content { includeGroup("com.github.raghavsatyadev.AppKit") } }
  }
  // Shared versions, plugins and AppKit modules; DashLink-only libraries live in gradle/libs.versions.toml.
  versionCatalogs { create("appkit") { from("com.github.raghavsatyadev.AppKit:catalog:0.2.11") } }
}

rootProject.name = "DashLink"

include(":shared", ":androidApp", ":desktopApp", ":baselineprofile")
