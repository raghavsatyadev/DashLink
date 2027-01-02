import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
  alias(appkit.plugins.kotlin.jvm)
  alias(appkit.plugins.compose.multiplatform)
  alias(appkit.plugins.compose.compiler)
  alias(appkit.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

// The openpnp jar carries native libraries for every platform (100 MB). Keep the Java bindings only:
// the Windows DLL is downloaded on first "Hide faces".
val opencv: Configuration by configurations.creating { isTransitive = false }
val opencvBindings by
  tasks.registering(Jar::class) {
    archiveBaseName.set("opencv-bindings")
    from({ zipTree(opencv.singleFile) }) { include("org/opencv/**") }
  }

dependencies {
  opencv(libs.opencv.desktop)
  implementation(files(opencvBindings))
  implementation(projects.shared)
  implementation(compose.desktop.currentOs)
  implementation(appkit.bundles.compose.mp)
  implementation(appkit.bundles.lifecycle.mp)
  implementation(appkit.bundles.navigation.mp)
  implementation(appkit.navigationevent.compose)
  implementation(appkit.filekit.dialogs)
  implementation(appkit.kotlinx.coroutines.swing)
  implementation(appkit.jna.platform)
  implementation(appkit.bundles.appkit.desktop)
}

// -PappVariant=dev builds "DashLink [D]" side by side with the prod install.
val isDevVariant = providers.gradleProperty("appVariant").orNull.equals("dev", ignoreCase = true)

compose.desktop {
  application {
    mainClass = "io.github.raghavsatyadev.dashlink.desktop.MainKt"
    // `packageReleaseMsi`: ProGuard only shrinks. No optimization (JVM 21+ VerifyError) and no
    // obfuscation (libraries load classes by name; see proguard-rules.pro).
    buildTypes.release.proguard {
      version.set("7.10.0")
      configurationFiles.from(project.file("proguard-rules.pro"))
      obfuscate.set(false)
      optimize.set(false)
    }
    jvmArgs +=
      listOf(
        "-Ddashlink.variant=${if (isDevVariant) "dev" else "prod"}",
        "-Ddashlink.version=${libs.versions.versionName.get()}",
      )
    nativeDistributions {
      targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Deb)
      packageName = if (isDevVariant) "DashLink [D]" else "DashLink"
      // MSI needs MAJOR > 0, so the desktop installer has its own version line.
      packageVersion = libs.versions.desktopPackageVersion.get()
      // java.management: the startup-time log (AppKit StartupLog).
      modules("java.management")
      macOS {
        bundleID =
          if (isDevVariant) "${libs.versions.appId.get()}.debug" else libs.versions.appId.get()
      }
      linux { packageName = if (isDevVariant) "dashlink-debug" else "dashlink" }
      windows {
        menuGroup = if (isDevVariant) "DashLink [D]" else "DashLink"
        iconFile.set(project.file("icons/app.ico"))
        shortcut = true
        perUserInstall = true
        upgradeUuid =
          if (isDevVariant) "7d2e9c41-5b8a-4f3e-a6d1-0c94e2b7f158"
          else "c3a85f12-9e4d-4b71-8f2a-6d19b0e4a7c3"
      }
    }
  }
}

/**
 * ProGuard cannot read the Kotlin 2.5 stdlib's metadata yet. It only reads metadata when
 * `kotlin.Metadata` is kept, and Compose's default rules keep all of `kotlin.**`, so the release
 * build uses a copy of those rules without it.
 */
val composeRulesWithoutMetadata by tasks.registering {
  val unpacked =
    tasks.named("unpackDefaultComposeDesktopJvmApplicationResources").map {
      it.outputs.files.asFileTree.matching { include("**/default-compose-desktop-rules.pro") }
    }
  val out = layout.buildDirectory.file("compose/proguard/compose-rules.pro")
  inputs.files(unpacked)
  outputs.file(out)
  doLast {
    val original = unpacked.get().singleFile
    val text = original.readText()
    val keepKotlin = "-keep class kotlin.** { *; }"
    check(keepKotlin in text) { "Compose's ProGuard rules changed: recheck $original" }
    out.get().asFile.writeText(text.replace(keepKotlin, "-keep class !kotlin.Metadata,kotlin.** { *; }"))
  }
}

// After the Compose plugin, which sets its own rules file in afterEvaluate.
afterEvaluate {
  tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask>().configureEach {
    defaultComposeRulesFile.set(composeRulesWithoutMetadata.map { RegularFile { it.outputs.files.singleFile } })
  }
}

apply(from = "msi-ui.gradle.kts")
