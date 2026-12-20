package io.github.raghavsatyadev.dashlink.recording

/**
 * Everything one pipeline build is fixed to: what state it reports, the encode size/rate/bitrate,
 * what the loop writer keeps, and whether the telemetry overlay is drawn. Computed in one place
 * from the drive mode, thermal tier and night mode, so bitrate rules never drift apart.
 */
data class PipelinePlan(
  val state: DashcamState,
  val profile: VideoProfile,
  val fps: Int,
  val bitrate: Int,
  val writeMode: WriteMode,
  val overlay: Boolean,
  /** Concurrent front + cabin stream: driving only, enabled in config, thermal tier < T2. */
  val dualCamera: Boolean = false,
) {
  /** Two plans need a rebuild (not just a live retune) when any of these differ. */
  fun shape(): List<Any> = listOf(state, profile, writeMode, overlay, dualCamera)

  companion object {
    private const val HOT_FPS = 24
    private const val PARKED_FPS = 15
    private const val PARKED_BITRATE = 3_000_000
    private const val LOW_BITRATE = 2_500_000
    private const val LOW_BITRATE_MAX = 3_000_000

    /**
     * Null when nothing should record (parked with [ParkingMode.OFF]). [forced] is the encoder
     * fallback (FHD failed -> HD). T1+: -30% bitrate; T2+: 720p, 24 fps, no overlay; night: +35% bitrate.
     */
    fun of(
      config: RecordingConfig,
      parked: Boolean,
      tier: ThermalTier,
      night: Boolean,
      forced: VideoProfile?,
    ): PipelinePlan? {
      val tierFactor = if (tier >= ThermalTier.T1) 0.7 else 1.0
      val nightFactor = if (night) 1.35 else 1.0
      if (!parked) {
        val profile = forced ?: if (tier >= ThermalTier.T2) VideoProfile.HD else config.profile
        val fps = if (tier >= ThermalTier.T2) HOT_FPS else profile.fps
        return PipelinePlan(
          state = DashcamState.DRIVING,
          profile = profile,
          fps = fps,
          bitrate = (profile.bitrate * tierFactor * nightFactor).toInt(),
          writeMode = WriteMode.ALL,
          overlay = config.burnInOverlay && config.telemetryEnabled && tier < ThermalTier.T2,
          dualCamera = config.dualCameraEnabled && tier < ThermalTier.T2,
        )
      }
      val (state, mode, bitrate) =
        when (config.parkingMode) {
          ParkingMode.OFF -> return null
          ParkingMode.BUFFERED -> Triple(DashcamState.PARKING_BUFFERED, WriteMode.NONE, PARKED_BITRATE)
          ParkingMode.TIMELAPSE -> Triple(DashcamState.PARKING_TIMELAPSE, WriteMode.KEYFRAMES, PARKED_BITRATE)
          ParkingMode.LOW_BITRATE -> Triple(DashcamState.PARKING_LOW_BITRATE, WriteMode.ALL, LOW_BITRATE)
        }
      val scaled = (bitrate * tierFactor * nightFactor).toInt()
      return PipelinePlan(
        state = state,
        profile = VideoProfile.HD,
        fps = PARKED_FPS,
        bitrate = if (state == DashcamState.PARKING_LOW_BITRATE) scaled.coerceAtMost(LOW_BITRATE_MAX) else scaled,
        writeMode = mode,
        // Parked clips stay plain: the overlay costs GPU time the parked battery can't spare.
        overlay = false,
      )
    }
  }
}
