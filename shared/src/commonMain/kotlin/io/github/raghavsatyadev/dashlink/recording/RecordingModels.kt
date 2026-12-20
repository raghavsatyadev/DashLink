package io.github.raghavsatyadev.dashlink.recording

/** What the dashcam engine is doing right now. */
enum class DashcamState(val label: String, val recording: Boolean) {
  DRIVING("Recording", true),
  PARKING_BUFFERED("Parked · motion watch", true),
  PARKING_TIMELAPSE("Parked · time-lapse", true),
  PARKING_LOW_BITRATE("Parked · low bitrate", true),
  /** Parked with parking mode Off: the camera is released until the car is powered again. */
  PARKED_OFF("Parked · recording off", false),
  PAUSED_THERMAL("Cooling down", false),
  PAUSED_BATTERY("Paused · low battery", false),
  IDLE("Idle", false),
}

/**
 * Thermal step-down tier. T0 full quality; T1 -30% bitrate and 5 fps analysis; T2 24 fps, analysis
 * off, 720p from the next segment; T3 finalize and pause until cooled.
 */
enum class ThermalTier(val label: String) {
  T0("Normal"),
  T1("Warm"),
  T2("Hot"),
  T3("Critical"),
}

/** Video codec the user picks; H.264 is the safe default on every encoder. */
enum class VideoCodec(val label: String) {
  H264("H.264"),
  H265("H.265 (HEVC)"),
}

/** Which folder a clip lives in; only [LOOP] (then unlocked [PARKING]) is ever evicted. */
enum class SegmentCategory(val dirName: String) {
  LOOP("loop"),
  EVENT("events"),
  PARKING("parking"),
}

/** One encode profile; the engine falls back from [FHD] to [HD] if the encoder can't do it. */
enum class VideoProfile(val width: Int, val height: Int, val fps: Int, val bitrate: Int) {
  FHD(1920, 1080, 30, 10_000_000),
  HD(1280, 720, 30, 6_000_000);

  val label: String
    get() = "${height}p$fps"
}

/** User-tunable recording settings (Companion pushes these in Phase 3). */
data class RecordingConfig(
  val codec: VideoCodec = VideoCodec.H264,
  val profile: VideoProfile = VideoProfile.FHD,
  val segmentSeconds: Int = 60,
  val audioEnabled: Boolean = true,
  val micMuted: Boolean = false,
  val audioBitrate: Int = 64_000,
  /** Fragment length inside each fMP4 segment; also bounds what a power cut can lose. */
  val fragmentMs: Long = 1_000,
  val drivingBatteryCutoffPercent: Int = 15,
  val parkingBatteryCutoffPercent: Int = 40,
  /** Free space kept for the OS: the larger of this and [minFreePercent] of the volume. */
  val minFreeBytes: Long = 2L * 1024 * 1024 * 1024,
  val minFreePercent: Int = 10,
  /** Share of the volume that locked events may use before a warning is raised (never deleted). */
  val eventsCapPercent: Int = 30,
  // ---- Events (pre-event ring + triggers) ----
  /** Seconds kept in memory before an event (10-15). */
  val preEventSeconds: Int = 12,
  /** Seconds recorded after an event (20-30). */
  val postEventSeconds: Int = 25,
  val impactEnabled: Boolean = true,
  val motionEnabled: Boolean = true,
  val motionSensitivity: MotionSensitivity = MotionSensitivity.LOW,
  /** 4x4 motion zones, bit `row * 4 + col` of the upright view; all 16 watched by default. */
  val motionZoneMask: Int = ALL_ZONES,
  // ---- Car automation ----
  val autoParking: Boolean = true,
  val parkingMode: ParkingMode = ParkingMode.BUFFERED,
  /** Car Bluetooth MAC; blank = any hands-free/car-audio device counts as the car. */
  val carBluetoothAddress: String = "",
  val voiceCues: Boolean = true,
  // ---- Night mode ----
  val nightMode: NightModeSetting = NightModeSetting.AUTO,
  /** Also switch at local sunset/sunrise (needs a GPS fix once). */
  val nightSunsetSchedule: Boolean = false,
  /** Tier C: cap the shutter at ~1/30 s on cameras with manual sensor control. */
  val nightShutterCap: Boolean = false,
  // ---- Telemetry ----
  val telemetryEnabled: Boolean = true,
  val speedUnit: SpeedUnit = SpeedUnit.KMH,
  /** Optional registration plate or car label written into the `.srt` and overlay. */
  val vehiclePlate: String = "",
  /** Burn time/speed/plate into the video itself (off at thermal T1+). */
  val burnInOverlay: Boolean = false,
  /** Concurrent front + 720p24 cabin recording on API 30+ devices (auto-off at thermal T2+). */
  val dualCameraEnabled: Boolean = false,
) {
  companion object {
    const val ALL_ZONES = 0xFFFF
  }
}

/** A finished (or recovered) clip on disk, as indexed by the segment database. */
data class SegmentRecord(
  val id: String,
  val path: String,
  val category: SegmentCategory,
  val startEpochMs: Long,
  val durationMs: Long,
  val sizeBytes: Long,
  val sha256Hex: String,
  val locked: Boolean,
  val cameraId: String,
  val codec: VideoCodec,
  val recovered: Boolean,
  /** Shared across sibling front + cabin segments recorded in the same session; blank for single-cam. */
  val sessionGroupId: String = "",
)

/** Volume usage as the quota manager sees it. */
data class StorageStats(
  val volumeLabel: String = "",
  val removable: Boolean = false,
  val totalBytes: Long = 0,
  val freeBytes: Long = 0,
  val loopBytes: Long = 0,
  val eventBytes: Long = 0,
  val parkingBytes: Long = 0,
  val segmentCount: Int = 0,
  /** Locked events passed [RecordingConfig.eventsCapPercent]; the user must offload them. */
  val eventsOverCap: Boolean = false,
  /** Nothing evictable is left and free space is below headroom. */
  val lowSpace: Boolean = false,
) {
  val usedBytes: Long
    get() = (totalBytes - freeBytes).coerceAtLeast(0)
}

/** Live engine state for the UI (Blackout HUD, status overlay) and later the Companion link. */
data class RecordingStatus(
  val state: DashcamState = DashcamState.IDLE,
  val tier: ThermalTier = ThermalTier.T0,
  /** Wall-clock start of the current recording run; 0 when idle. */
  val sessionStartEpochMs: Long = 0,
  val activeProfile: VideoProfile? = null,
  val activeCodec: VideoCodec? = null,
  /** Size CameraX actually granted the encoder ("1920x1080"); blank until the camera streams. */
  val videoSize: String = "",
  val encoderName: String = "",
  val cameraId: String = "",
  val segmentsWritten: Int = 0,
  val recoveredSegments: Int = 0,
  val batteryPercent: Int = -1,
  val batteryTempC: Float = Float.NaN,
  val charging: Boolean = false,
  val carBluetooth: Boolean = false,
  /** This run is in parking mode, also while a thermal or battery pause hides that in [state]. */
  val parked: Boolean = false,
  val micMuted: Boolean = false,
  val storage: StorageStats = StorageStats(),
  /** Last non-fatal problem (no camera, codec fallback, storage full); blank when fine. */
  val message: String = "",
  /** Active night-ladder rung; null in daylight. */
  val night: NightLadder? = null,
  /** Event clips saved this run, and the last one's reason and wall-clock time. */
  val eventsSaved: Int = 0,
  val lastEvent: EventReason? = null,
  val lastEventEpochMs: Long = 0,
  /** An event clip is being written right now (pre-event flushed, post-event running). */
  val eventRecording: Boolean = false,
  /** GPS: a fix newer than a few seconds, and the latest speed in m/s. */
  val gpsFix: Boolean = false,
  val speedMps: Float = 0f,
  /** True when the concurrent cabin camera is actively recording alongside the front camera. */
  val dualCameraActive: Boolean = false,
)
