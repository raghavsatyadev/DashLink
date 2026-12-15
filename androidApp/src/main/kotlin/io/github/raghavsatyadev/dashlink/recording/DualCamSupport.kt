package io.github.raghavsatyadev.dashlink.recording

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider

/** A verified Camera2 concurrent back + front pair on API 30+ hardware. */
data class ConcurrentCamPair(val backId: String, val frontId: String)

/**
 * Checks whether this phone's camera HAL supports concurrent back (road) + front (cabin) capture.
 * Returns null gracefully on Android 10 (API 29) or devices without `FEATURE_CAMERA_CONCURRENT`.
 */
@OptIn(ExperimentalCamera2Interop::class)
object DualCamSupport {
  private const val TAG = "DualCamSupport"

  fun isSupported(context: Context): Boolean = findPair(context) != null

  /** Returns a back + front Camera2 ID pair that can stream concurrently, or null if unsupported. */
  fun findPair(context: Context): ConcurrentCamPair? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT)) return null
    val manager = context.getSystemService(CameraManager::class.java) ?: return null
    return runCatching {
        for (group in manager.concurrentCameraIds) {
          var back: String? = null
          var front: String? = null
          for (id in group) {
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK && back == null) back = id
            if (facing == CameraCharacteristics.LENS_FACING_FRONT && front == null) front = id
          }
          if (back != null && front != null) return@runCatching ConcurrentCamPair(back, front)
        }
        null
      }
      .onFailure { Log.w(TAG, "concurrentCameraIds query failed", it) }
      .getOrNull()
  }

  /**
   * Resolves a CameraX concurrent pair of selectors (back first, front second) backed by
   * [ProcessCameraProvider.availableConcurrentCameraInfos], or null when CameraX cannot pair them.
   */
  fun selectorsFor(context: Context, provider: ProcessCameraProvider): Pair<CameraSelector, CameraSelector>? {
    val pair = findPair(context) ?: return null
    val groups = runCatching { provider.availableConcurrentCameraInfos }.getOrNull().orEmpty()
    for (group in groups) {
      val backInfo = group.firstOrNull { cameraIdOf(it) == pair.backId }
        ?: group.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_BACK }
      val frontInfo = group.firstOrNull { cameraIdOf(it) == pair.frontId }
        ?: group.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
      if (backInfo != null && frontInfo != null) {
        return backInfo.cameraSelector to frontInfo.cameraSelector
      }
    }
    return null
  }

  private fun cameraIdOf(info: CameraInfo): String? =
    runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull()
}
