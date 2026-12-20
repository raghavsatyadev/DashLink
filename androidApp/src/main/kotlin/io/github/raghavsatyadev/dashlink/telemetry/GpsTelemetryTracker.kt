package io.github.raghavsatyadev.dashlink.telemetry

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One 1 Hz telemetry snapshot aligned to the video/audio `elapsedRealtime` PTS clock. */
data class TelemetrySample(
  val ptsUs: Long,
  val epochMs: Long,
  val lat: Double = Double.NaN,
  val lon: Double = Double.NaN,
  val speedMps: Float = 0f,
  val heading: Float = Float.NaN,
  val gPeak: Float = 0f,
  val hasFix: Boolean = false,
)

/**
 * Pure-Android 1 Hz GPS tracker (`LocationManager.GPS_PROVIDER`, zero Google Play Services).
 * Tracks GPS-vs-wall-clock offset so offline mounted phones keep accurate timestamps, captures
 * per-second peak G-force from `ImpactDetector`, and retains a rolling 5-minute history for
 * segment sidecars (`.srt` + `.jsonl`).
 */
class GpsTelemetryTracker(
  private val context: Context,
  private val scope: CoroutineScope,
  private val status: MutableStateFlow<RecordingStatus>,
) {
  private val locationManager = context.getSystemService(LocationManager::class.java)
  private val historyLock = Any()
  private val history = ArrayDeque<TelemetrySample>(HISTORY_CAPACITY)
  private val latestRef = AtomicReference(TelemetrySample(ptsUs = 0L, epochMs = System.currentTimeMillis()))

  @Volatile private var lastFix: Location? = null
  @Volatile private var lastFixElapsedMs: Long = 0L
  @Volatile private var gpsClockOffsetMs: Long = 0L
  @Volatile var lastKnownLat: Double = Double.NaN
    private set
  @Volatile var lastKnownLon: Double = Double.NaN
    private set

  private val gLock = Any()
  private var windowGPeak: Float = 0f

  private var registered = false
  private var failureLogged = false
  private var tickJob: Job? = null

  private val listener =
    object : LocationListener {
      override fun onLocationChanged(location: Location) {
        lastFix = location
        lastFixElapsedMs = SystemClock.elapsedRealtime()
        lastKnownLat = location.latitude
        lastKnownLon = location.longitude
        updateClockOffset(location)
      }

      @Deprecated("Deprecated in Android API 29")
      override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

      override fun onProviderEnabled(provider: String) = Unit

      override fun onProviderDisabled(provider: String) = Unit
    }

  /** Latest 1 Hz snapshot for the live overlay, car automation, and sun schedule. */
  fun snapshot(): TelemetrySample = latestRef.get()

  /** Wall-clock time adjusted by the observed GPS clock offset when offline. */
  fun correctedEpochMs(): Long = System.currentTimeMillis() + gpsClockOffsetMs

  /** Records the instantaneous G-force magnitude; latched as the max for the current 1 s sample. */
  fun recordG(g: Float) {
    if (g.isNaN() || g < 0f) return
    synchronized(gLock) { if (g > windowGPeak) windowGPeak = g }
  }

  /** Returns all samples overlapping `[startPtsUs, endPtsUs]`, sorted oldest first. */
  fun samplesFor(startPtsUs: Long, endPtsUs: Long): List<TelemetrySample> =
    synchronized(historyLock) {
      history.filter { it.ptsUs in (startPtsUs - SAMPLE_PAD_US)..(endPtsUs + SAMPLE_PAD_US) }
    }

  fun start() {
    if (tickJob != null) return
    if (!registerIfAllowed()) Log.i(TAG, "GPS unavailable or permission not granted; running clock/G-only telemetry")
    tickJob =
      scope.launch {
        while (isActive) {
          // Location may be granted while already recording.
          if (!registered) registerIfAllowed()
          recordTick()
          delay(UPDATE_INTERVAL_MS)
        }
      }
  }

  @SuppressLint("MissingPermission")
  private fun registerIfAllowed(): Boolean {
    val lm = locationManager
    if (lm != null && hasLocationPermission()) {
      runCatching {
        if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
          lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let {
            lastKnownLat = it.latitude
            lastKnownLon = it.longitude
          }
          lm.requestLocationUpdates(
            LocationManager.GPS_PROVIDER,
            UPDATE_INTERVAL_MS,
            0f,
            listener,
            Looper.getMainLooper(),
          )
          registered = true
        }
      }.onFailure {
        if (!failureLogged) Log.w(TAG, "GPS registration failed", it)
        failureLogged = true
      }
    }
    return registered
  }

  fun stop() {
    tickJob?.cancel()
    tickJob = null
    if (registered) {
      runCatching { locationManager?.removeUpdates(listener) }
      registered = false
    }
    status.update { it.copy(gpsFix = false, speedMps = 0f) }
  }

  private fun recordTick() {
    val nowElapsedMs = SystemClock.elapsedRealtime()
    val nowPtsUs = SystemClock.elapsedRealtimeNanos() / 1_000L
    val fix = lastFix
    val fresh = fix != null && (nowElapsedMs - lastFixElapsedMs) <= FIX_STALE_MS
    val gPeak = synchronized(gLock) { windowGPeak.also { windowGPeak = 0f } }
    val speed = if (fresh && fix != null && fix.hasSpeed()) fix.speed.coerceAtLeast(0f) else 0f
    val sample =
      TelemetrySample(
        ptsUs = nowPtsUs,
        epochMs = correctedEpochMs(),
        lat = if (fresh && fix != null) fix.latitude else Double.NaN,
        lon = if (fresh && fix != null) fix.longitude else Double.NaN,
        speedMps = speed,
        heading = if (fresh && fix != null && fix.hasBearing()) fix.bearing else Float.NaN,
        gPeak = gPeak,
        hasFix = fresh,
      )
    latestRef.set(sample)
    synchronized(historyLock) {
      history.addLast(sample)
      while (history.size > HISTORY_CAPACITY) history.removeFirst()
    }
    status.update {
      if (it.gpsFix == fresh && it.speedMps == speed) it else it.copy(gpsFix = fresh, speedMps = speed)
    }
  }

  private fun updateClockOffset(location: Location) {
    val gpsTime = location.time
    if (gpsTime < MIN_VALID_EPOCH_MS) return
    val delta = gpsTime - System.currentTimeMillis()
    if (abs(delta) > MAX_OFFSET_MS) return
    // Smooth small jitter, snap immediately if RTC drifted > 2 s while offline.
    gpsClockOffsetMs =
      if (abs(delta - gpsClockOffsetMs) > SNAP_OFFSET_MS) delta
      else (gpsClockOffsetMs * 4L + delta) / 5L
  }

  private fun hasLocationPermission(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
      PackageManager.PERMISSION_GRANTED

  private companion object {
    const val TAG = "GpsTelemetryTracker"
    const val UPDATE_INTERVAL_MS = 1_000L
    const val FIX_STALE_MS = 5_000L
    const val HISTORY_CAPACITY = 360
    const val SAMPLE_PAD_US = 1_000_000L
    const val MIN_VALID_EPOCH_MS = 1_577_836_800_000L // 2020-01-01T00:00:00Z
    const val MAX_OFFSET_MS = 315_360_000_000L // 10 years
    const val SNAP_OFFSET_MS = 2_000L
  }
}
