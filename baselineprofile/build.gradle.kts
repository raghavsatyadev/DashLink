plugins {
  alias(appkit.plugins.android.test)
  alias(appkit.plugins.baselineprofile)
}

kotlin { jvmToolchain(21) }

android {
  namespace = "${libs.versions.nameSpace.get()}.baselineprofile"
  compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
  buildToolsVersion = libs.versions.buildTools.get()

  defaultConfig {
    // Profiles are generated on API 30+ devices; the app itself still supports minSdk 29.
    minSdk = 30
    targetSdk = libs.versions.targetSdk.get().toInt()
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] =
      "EMULATOR,LOW-BATTERY,NOT-PROFILEABLE"
  }

  targetProjectPath = ":androidApp"

  flavorDimensions += "isPlayStoreVersion"
  productFlavors {
    create("Prod") { dimension = "isPlayStoreVersion" }
    create("Git") { dimension = "isPlayStoreVersion" }
    create("Dev") { dimension = "isPlayStoreVersion" }
  }

  testOptions.managedDevices.localDevices {
    create("pixel6Api34") {
      device = "Pixel 6"
      apiLevel = 34
      systemImageSource = "aosp"
    }
  }
}

val useManagedDevice = providers.gradleProperty("baselineprofile.managedDevice").isPresent

baselineProfile {
  if (useManagedDevice) {
    managedDevices += "pixel6Api34"
    useConnectedDevices = false
  } else {
    useConnectedDevices = true
  }
}

dependencies {
  implementation(appkit.androidx.junit)
  implementation(appkit.androidx.test.core.java)
  implementation(appkit.bundles.benchmark)
  implementation(appkit.appkit.benchmark.support)
}

androidComponents {
  beforeVariants { v -> if (useManagedDevice && v.flavorName == "Git") v.enable = false }
  onVariants { v ->
    val artifactsLoader = v.artifacts.getBuiltArtifactsLoader()
    val targetAppIdProvider =
      v.testedApks.map { testedApk -> artifactsLoader.load(testedApk)?.applicationId ?: "" }
    v.instrumentationRunnerArguments.put("targetAppId", targetAppIdProvider)
  }
}
