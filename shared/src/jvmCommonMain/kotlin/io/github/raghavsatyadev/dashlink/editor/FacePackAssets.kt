package io.github.raghavsatyadev.dashlink.editor

/**
 * One release asset and the file it becomes. [asset] is unpacked when it ends in `.gz`.
 * [downloadBytes] and [sha256] are of the asset as downloaded, [bytes] of the unpacked file.
 */
class FacePackFile(val asset: String, val name: String, val downloadBytes: Long, val sha256: String, val bytes: Long)

/**
 * The assets of the `face-detect-v1` GitHub release, pinned: OpenCV 4.14.0 (Android), OpenCV 4.9.0
 * (Windows) and YuNet 2023mar. The Java bindings in each app must match these native versions.
 * A changed file needs a new release tag and new pins.
 */
object FacePackAssets {
  const val BASE_URL = "https://github.com/raghavsatyadev/DashLink/releases/download/face-detect-v1"
  const val MODEL = "face_detection_yunet_2023mar.onnx"

  private val model =
    FacePackFile(MODEL, MODEL, 232_589, "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4", 232_589)

  private fun libcxx(abi: String, download: Long, sha256: String, bytes: Long) =
    FacePackFile("libcxx_shared-$abi.so.gz", "libc++_shared.so", download, sha256, bytes)

  private fun opencv(abi: String, download: Long, sha256: String, bytes: Long) =
    FacePackFile("libopencv_java4-$abi.so.gz", "libopencv_java4.so", download, sha256, bytes)

  /** Files for one Android ABI, libraries in load order; null when there is none for [abi]. */
  fun android(abi: String): List<FacePackFile>? =
    when (abi) {
      "arm64-v8a" ->
        listOf(
          libcxx(abi, 404_250, "41037079469f40cb50864effd5e9675894fb8b7052a542a1a1df445d67228d5d", 1_292_904),
          opencv(abi, 9_751_742, "ef0b5320041e8b10be3ae1b7a4f3997da858cb0f046ad0ea51a864bfa0c25f79", 24_657_160),
          model,
        )
      "armeabi-v7a" ->
        listOf(
          libcxx(abi, 346_038, "aa9071ce7f86d92a026452501a84e1a9ac7ce930a6b864dcaebd6291328beb70", 872_872),
          opencv(abi, 7_982_403, "f788aae577eb0a1b48f979d6b29a15418640eba2c3657331b0110efeffda5991", 16_050_808),
          model,
        )
      "x86_64" ->
        listOf(
          libcxx(abi, 412_547, "c2513719688444b09adf914a4e02cad37a53f6b798feeba97316fd5fce1522ca", 1_252_080),
          opencv(abi, 24_266_289, "d7fdec4711e54105872a34853e74e59fa9f1f1597dcf3efe48194f30705443ee", 60_525_192),
          model,
        )
      "x86" ->
        listOf(
          libcxx(abi, 433_557, "157dbb1038c57d2fde389b01dec67a0826b0b3152acaebf9769794c8247d9769", 1_254_988),
          opencv(abi, 17_727_792, "00992f1066264bd15259f7d7c751e5643f2ef31adc9a7bb2da78f02da82a0bfc", 45_338_344),
          model,
        )
      else -> null
    }

  val windowsX64: List<FacePackFile> =
    listOf(
      FacePackFile(
        "opencv_java490-windows-x64.dll.gz",
        "opencv_java490.dll",
        19_304_989,
        "4bfae3c8dbec7f9cca9d20931d40e6dd861077a6ddef9752bce7239fb3db0578",
        52_015_616,
      ),
      model,
    )
}
