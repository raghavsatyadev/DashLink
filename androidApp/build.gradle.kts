import java.util.Properties

plugins {
  alias(appkit.plugins.android.application)
  alias(appkit.plugins.baselineprofile)
  alias(appkit.plugins.compose.multiplatform)
  alias(appkit.plugins.compose.compiler)
  alias(appkit.plugins.ksp)
  alias(appkit.plugins.room3)
}

// Compose HotSwan hot reload is opt-in (-Photswan=true), so release and baseline-profile builds never
// carry its bytecode instrumentation.
if (providers.gradleProperty("hotswan").orNull == "true") {
  apply(plugin = "com.github.skydoves.compose.hotswan.compiler")
}

kotlin { jvmToolchain(21) }

// Segment index (SegmentIndexDb) schema history.
room3 { schemaDirectory("$projectDir/schemas") }

// One APK per ABI. Off for app bundles (Play splits those itself); -PenableAbiSplits overrides.
val enableAbiSplits =
  providers
    .gradleProperty("enableAbiSplits")
    .map { it.toBoolean() }
    .orElse(gradle.startParameter.taskNames.none { it.contains("bundle", ignoreCase = true) })
    .get()

android {
  namespace = libs.versions.nameSpace.get()
  compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
  buildToolsVersion = libs.versions.buildTools.get()

  defaultConfig {
    minSdk = libs.versions.minSdk.get().toInt()
    targetSdk = libs.versions.targetSdk.get().toInt()
    versionCode = libs.versions.versionCode.get().toInt()
    versionName = libs.versions.versionName.get()
  }
  flavorDimensions += "isPlayStoreVersion"
  productFlavors {
    // DashLink ships on GitHub Releases only; Prod is the clean build without the self-updater.
    create("Prod") {
      dimension = "isPlayStoreVersion"
      applicationId = libs.versions.appId.get()
      resValue("string", "app_name", libs.versions.appName.get())
      buildConfigField("boolean", "SELF_UPDATE_ENABLED", "false")
    }
    create("Git") {
      dimension = "isPlayStoreVersion"
      applicationId = libs.versions.appId.get()
      resValue("string", "app_name", libs.versions.appName.get())
      buildConfigField("boolean", "SELF_UPDATE_ENABLED", "true")
    }
    create("Dev") {
      dimension = "isPlayStoreVersion"
      applicationId = "${libs.versions.appId.get()}.debug"
      resValue("string", "app_name", "${libs.versions.appName.get()} [D]")
      buildConfigField("boolean", "SELF_UPDATE_ENABLED", "true")
    }
  }
  // Release key lives outside the repo: secret.properties (local) or ~/.gradle/gradle.properties (CI).
  // Without either, release APKs build unsigned.
  val secretProps = Properties().apply {
    val secretFile =
      listOf(rootProject.file("secret.properties"), rootProject.file("../secret.properties"))
        .firstOrNull { it.isFile }
    if (secretFile != null) secretFile.inputStream().use(::load)
  }
  val storeFilePath =
    secretProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
      ?: providers.gradleProperty("DASHLINK_STORE_FILE").orNull
  if (storeFilePath != null) {
    signingConfigs {
      create("release") {
        storeFile = file(storeFilePath)
        storePassword =
          secretProps.getProperty("storePassword")
            ?: providers.gradleProperty("DASHLINK_STORE_PASSWORD").get()
        keyAlias =
          secretProps.getProperty("keyAlias") ?: providers.gradleProperty("DASHLINK_KEY_ALIAS").get()
        keyPassword =
          secretProps.getProperty("keyPassword")
            ?: providers.gradleProperty("DASHLINK_KEY_PASSWORD").get()
      }
    }
    buildTypes { getByName("release") { signingConfig = signingConfigs.getByName("release") } }
  }
  buildTypes {
    getByName("release") {
      isMinifyEnabled = true
      isShrinkResources = true
      vcsInfo { include = false }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  androidResources { localeFilters += listOf("en") }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }
  buildFeatures {
    buildConfig = true
    resValues = true
  }
  packaging {
    resources {
      excludes +=
        listOf(
          "/META-INF/{AL2.0,LGPL2.1,INDEX.LIST}",
          "DebugProbesKt.bin",
          "kotlin-tooling-metadata.json",
          "META-INF/native-image/**",
          "META-INF/third_party_licenses/**",
        )
    }
    // OpenCV's native libraries are downloaded on first "Hide faces". libc++_shared comes from the
    // same AAR and nothing else here needs it; a new library that does must remove that exclude.
    jniLibs { excludes += listOf("**/libopencv_java4.so", "**/libc++_shared.so") }
  }
  splits {
    abi {
      isEnable = enableAbiSplits
      reset()
      if (enableAbiSplits) {
        include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        isUniversalApk = false
      }
    }
  }
}

androidComponents {
  val profilingOnCi = providers.gradleProperty("baselineprofile.managedDevice").isPresent
  beforeVariants { variant ->
    if (
      (variant.flavorName == "Dev" && variant.buildType != "debug") ||
        (variant.flavorName == "Prod" && variant.buildType == "debug") ||
        (variant.flavorName == "Git" && (variant.buildType == "debug" || profilingOnCi))
    ) {
      variant.enable = false
    }
  }
}

baselineProfile {
  automaticGenerationDuringBuild = false
  saveInSrc = true
  mergeIntoMain = true
  dexLayoutOptimization = true
}

dependencies {
  implementation(projects.shared)
  implementation(appkit.androidx.profileinstaller)
  "baselineProfile"(project(":baselineprofile"))
  implementation(appkit.androidx.activity.compose)
  implementation(appkit.androidx.core.ktx)
  implementation(appkit.androidx.splashscreen)
  implementation(appkit.bundles.compose.mp)
  implementation(appkit.bundles.lifecycle.mp)
  implementation(appkit.bundles.navigation.mp)
  implementation(appkit.navigationevent.compose)
  implementation(appkit.kotlinx.coroutines.android)
  // Phase 2 recording engine: CameraX capture, fMP4 muxer, LifecycleService, Room 3 segment index.
  implementation(libs.bundles.camerax)
  implementation(appkit.androidx.media3.muxer)
  implementation(appkit.androidx.media3.transformer)
  implementation(libs.androidx.media3.effect)
  implementation(appkit.androidx.work.runtime)
  implementation(libs.androidx.lifecycle.service)
  implementation(appkit.appkit.encrypted.database)
  implementation(appkit.room3.runtime.mp)
  ksp(appkit.room3.compiler.mp)
  // Phase 3 link: offline QR decode (ZXing) for DashScanPair; Ktor, crypto and lan-discovery come via :shared.
  implementation(libs.zxing.core)
  // Face detection Java bindings only (see packaging.jniLibs above).
  implementation(libs.opencv.android)
  implementation(libs.androidx.camera.view)
  implementation(appkit.cryptography.core)
  implementation(appkit.kotlinx.serialization.cbor)
  // Phase 6 Android Auto: CarAppService, NavigationTemplate + SurfaceCallback, CarHardwareManager.
  implementation(libs.bundles.car.app)
  debugImplementation(appkit.androidx.compose.ui.tooling)
  // Every build type, release included, keeps foundation on the same version as ui (ComposeUiFlags).
  implementation(appkit.androidx.compose.foundation)
  // GitHub self-update installer: Dev and Git flavors only, never Prod.
  "DevImplementation"(appkit.appkit.updater.android.installer)
  "GitImplementation"(appkit.appkit.updater.android.installer)
}
