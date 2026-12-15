package io.github.raghavsatyadev.dashlink.recording

/**
 * What the dashcam does once the car is parked (power lost for 30 s, car Bluetooth gone, or no
 * movement for 5 min). Every mode still saves a full-rate event clip when motion or a bump is seen.
 */
enum class ParkingMode(val label: String, val hint: String) {
  BUFFERED("Motion watch", "Keeps the last seconds in memory only; saves a clip when something happens"),
  TIMELAPSE("Time-lapse", "One frame a second, plus a full clip when something happens"),
  LOW_BITRATE("Low bitrate", "Keeps recording at 720p with a small bitrate"),
  OFF("Off", "Stops recording until the car is powered again"),
}

/** How easily parked motion saves an event; Low is the default (fewest false alarms). */
enum class MotionSensitivity(val label: String, val areaPercent: Float, val pixelDelta: Int) {
  LOW("Low", 1.5f, 30),
  MEDIUM("Medium", 1.0f, 22),
  HIGH("High", 0.6f, 15),
}

/** Night mode policy the user picks. */
enum class NightModeSetting(val label: String) {
  AUTO("Auto"),
  ALWAYS("Always on"),
  OFF("Off"),
}

/** Which rung of the OS-gated night ladder is active (null in status = day). */
enum class NightLadder(val label: String) {
  /** Tier A: hardware low-light boost (Android 15+ cameras that report it). */
  BOOST("Low-light boost"),
  /** Tier B: slower AE frame rate, +EV, high-quality noise reduction, +35% bitrate. */
  EXPOSURE("Long exposure"),
  /** Tier C: Tier B with the shutter capped at about 1/24-1/30 s (MANUAL_SENSOR cameras). */
  CAPPED("Capped shutter"),
}

/** Speed unit in the `.srt` sidecar and the burned-in overlay. */
enum class SpeedUnit(val label: String) {
  KMH("km/h"),
  MPH("mph"),
}

/** Why an event clip was saved. */
enum class EventReason(val tag: String, val label: String) {
  IMPACT("impact", "Impact"),
  MOTION("motion", "Parked motion"),
  MANUAL("manual", "Saved by hand"),
  WAKE("wake", "Car moved while parked"),
}
