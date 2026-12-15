package io.github.raghavsatyadev.dashlink.recording

/**
 * The user-facing [RecordingConfig] fields as flat string entries. Used three ways: the Dashcam
 * persists them, reports them in its status, and the Client sends edits as a signed `SetConfig`.
 * Unknown keys and bad values are ignored, so older and newer builds can talk to each other.
 */
object ConfigCodec {
  const val CODEC = "codec"
  const val PROFILE = "profile"
  const val SEGMENT_SECONDS = "segment_seconds"
  const val AUDIO = "audio"
  const val MIC_MUTED = "mic_muted"
  const val PRE_EVENT = "pre_event_s"
  const val POST_EVENT = "post_event_s"
  const val IMPACT = "impact"
  const val MOTION = "motion"
  const val MOTION_SENSITIVITY = "motion_sensitivity"
  const val MOTION_ZONES = "motion_zones"
  const val AUTO_PARKING = "auto_parking"
  const val PARKING_MODE = "parking_mode"
  const val CAR_BT = "car_bt"
  const val VOICE_CUES = "voice_cues"
  const val NIGHT_MODE = "night_mode"
  const val NIGHT_SCHEDULE = "night_schedule"
  const val NIGHT_SHUTTER_CAP = "night_shutter_cap"
  const val TELEMETRY = "telemetry"
  const val SPEED_UNIT = "speed_unit"
  const val PLATE = "plate"
  const val BURN_IN = "burn_in"
  const val DUAL_CAMERA = "dual_camera"

  val KEYS: Set<String> =
    setOf(
      CODEC, PROFILE, SEGMENT_SECONDS, AUDIO, MIC_MUTED, PRE_EVENT, POST_EVENT, IMPACT, MOTION,
      MOTION_SENSITIVITY, MOTION_ZONES, AUTO_PARKING, PARKING_MODE, CAR_BT, VOICE_CUES, NIGHT_MODE,
      NIGHT_SCHEDULE, NIGHT_SHUTTER_CAP, TELEMETRY, SPEED_UNIT, PLATE, BURN_IN, DUAL_CAMERA,
    )

  /** Longest plate/label kept; it is drawn on video and written into every `.srt` cue. */
  const val MAX_PLATE = 24

  fun encode(c: RecordingConfig): Map<String, String> =
    mapOf(
      CODEC to c.codec.name,
      PROFILE to c.profile.name,
      SEGMENT_SECONDS to c.segmentSeconds.toString(),
      AUDIO to c.audioEnabled.toString(),
      MIC_MUTED to c.micMuted.toString(),
      PRE_EVENT to c.preEventSeconds.toString(),
      POST_EVENT to c.postEventSeconds.toString(),
      IMPACT to c.impactEnabled.toString(),
      MOTION to c.motionEnabled.toString(),
      MOTION_SENSITIVITY to c.motionSensitivity.name,
      MOTION_ZONES to c.motionZoneMask.toString(),
      AUTO_PARKING to c.autoParking.toString(),
      PARKING_MODE to c.parkingMode.name,
      CAR_BT to c.carBluetoothAddress,
      VOICE_CUES to c.voiceCues.toString(),
      NIGHT_MODE to c.nightMode.name,
      NIGHT_SCHEDULE to c.nightSunsetSchedule.toString(),
      NIGHT_SHUTTER_CAP to c.nightShutterCap.toString(),
      TELEMETRY to c.telemetryEnabled.toString(),
      SPEED_UNIT to c.speedUnit.name,
      PLATE to c.vehiclePlate,
      BURN_IN to c.burnInOverlay.toString(),
      DUAL_CAMERA to c.dualCameraEnabled.toString(),
    )

  /** Applies whichever [entries] are known and valid on top of [base]; the rest are ignored. */
  fun apply(base: RecordingConfig, entries: Map<String, String>): RecordingConfig {
    var c = base
    fun bool(key: String, set: (Boolean) -> Unit) = entries[key]?.toBooleanStrictOrNull()?.let(set)
    fun int(key: String, set: (Int) -> Unit) = entries[key]?.toIntOrNull()?.let(set)
    entries[CODEC]?.let { v -> enumOrNull<VideoCodec>(v)?.let { c = c.copy(codec = it) } }
    entries[PROFILE]?.let { v -> enumOrNull<VideoProfile>(v)?.let { c = c.copy(profile = it) } }
    int(SEGMENT_SECONDS) { c = c.copy(segmentSeconds = it.coerceIn(30, 300)) }
    bool(AUDIO) { c = c.copy(audioEnabled = it) }
    bool(MIC_MUTED) { c = c.copy(micMuted = it) }
    int(PRE_EVENT) { c = c.copy(preEventSeconds = it.coerceIn(10, 15)) }
    int(POST_EVENT) { c = c.copy(postEventSeconds = it.coerceIn(20, 30)) }
    bool(IMPACT) { c = c.copy(impactEnabled = it) }
    bool(MOTION) { c = c.copy(motionEnabled = it) }
    entries[MOTION_SENSITIVITY]?.let { v -> enumOrNull<MotionSensitivity>(v)?.let { c = c.copy(motionSensitivity = it) } }
    int(MOTION_ZONES) { c = c.copy(motionZoneMask = it and RecordingConfig.ALL_ZONES) }
    bool(AUTO_PARKING) { c = c.copy(autoParking = it) }
    entries[PARKING_MODE]?.let { v -> enumOrNull<ParkingMode>(v)?.let { c = c.copy(parkingMode = it) } }
    entries[CAR_BT]?.let { v -> if (v.isEmpty() || MAC.matches(v)) c = c.copy(carBluetoothAddress = v.uppercase()) }
    bool(VOICE_CUES) { c = c.copy(voiceCues = it) }
    entries[NIGHT_MODE]?.let { v -> enumOrNull<NightModeSetting>(v)?.let { c = c.copy(nightMode = it) } }
    bool(NIGHT_SCHEDULE) { c = c.copy(nightSunsetSchedule = it) }
    bool(NIGHT_SHUTTER_CAP) { c = c.copy(nightShutterCap = it) }
    bool(TELEMETRY) { c = c.copy(telemetryEnabled = it) }
    entries[SPEED_UNIT]?.let { v -> enumOrNull<SpeedUnit>(v)?.let { c = c.copy(speedUnit = it) } }
    entries[PLATE]?.let { v -> c = c.copy(vehiclePlate = cleanPlate(v)) }
    bool(BURN_IN) { c = c.copy(burnInOverlay = it) }
    bool(DUAL_CAMERA) { c = c.copy(dualCameraEnabled = it) }
    return c
  }

  /** Printable characters only, trimmed and capped at [MAX_PLATE] (it ends up in subtitles). */
  fun cleanPlate(raw: String): String =
    raw.filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '·' }.trim().take(MAX_PLATE)

  /** Zone bitmask <-> the editor's set of cell indexes (row * 4 + col). */
  fun zonesOf(mask: Int): Set<Int> = (0 until 16).filter { mask and (1 shl it) != 0 }.toSet()

  fun maskOf(zones: Set<Int>): Int = zones.filter { it in 0 until 16 }.fold(0) { acc, i -> acc or (1 shl i) }

  private val MAC = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")

  private inline fun <reified E : Enum<E>> enumOrNull(name: String): E? = enumValues<E>().firstOrNull { it.name == name }
}
