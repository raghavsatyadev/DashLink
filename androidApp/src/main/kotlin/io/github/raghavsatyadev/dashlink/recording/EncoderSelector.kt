package io.github.raghavsatyadev.dashlink.recording

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log

/** The encoder the session will run: codec name, mime and the profile it can actually sustain. */
data class EncoderChoice(val codecName: String, val codec: VideoCodec, val profile: VideoProfile, val hardware: Boolean) {
  val mime: String
    get() = codec.mime
}

val VideoCodec.mime: String
  get() =
    when (this) {
      VideoCodec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
      VideoCodec.H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC
    }

/**
 * Picks the best encoder for the requested codec and profile, falling back 1080p30 -> 720p30 and
 * H.265 -> H.264 (e.g. emulators and old SoCs without an HEVC encoder). Hardware encoders win.
 */
object EncoderSelector {
  private const val TAG = "EncoderSelector"

  fun select(codec: VideoCodec, profile: VideoProfile): EncoderChoice? {
    val codecs = if (codec == VideoCodec.H265) listOf(VideoCodec.H265, VideoCodec.H264) else listOf(VideoCodec.H264)
    val profiles = VideoProfile.entries.filter { it.ordinal >= profile.ordinal }
    for (c in codecs) for (p in profiles) find(c, p)?.let { return it }
    Log.e(TAG, "no encoder for $codec at any profile")
    return null
  }

  /** An encoder for [codec] that supports [width]x[height] at [fps] (the size CameraX granted). */
  fun supports(choice: EncoderChoice, width: Int, height: Int, fps: Int): Boolean =
    infos()
      .firstOrNull { it.name == choice.codecName }
      ?.getCapabilitiesForType(choice.mime)
      ?.videoCapabilities
      ?.let { caps -> runCatching { caps.areSizeAndRateSupported(width, height, fps.toDouble()) }.getOrDefault(false) }
      ?: false

  private fun find(codec: VideoCodec, profile: VideoProfile): EncoderChoice? {
    val candidates =
      infos().filter { info ->
        info.isEncoder &&
          info.supportedTypes.any { it.equals(codec.mime, ignoreCase = true) } &&
          info.getCapabilitiesForType(codec.mime).let { caps ->
            caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) &&
              caps.videoCapabilities?.areSizeAndRateSupported(profile.width, profile.height, profile.fps.toDouble()) == true
          }
      }
    val best = candidates.firstOrNull { it.isHardwareAccelerated } ?: candidates.firstOrNull() ?: return null
    return EncoderChoice(best.name, codec, profile, best.isHardwareAccelerated)
  }

  private fun infos(): List<MediaCodecInfo> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
}
