package io.github.raghavsatyadev.dashlink.sample

import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import io.github.raghavsatyadev.dashlink.nav.CameraLens
import io.github.raghavsatyadev.dashlink.offload.OffloadEntry
import io.github.raghavsatyadev.dashlink.offload.OffloadState
import io.github.raghavsatyadev.dashlink.offload.OffloadStatus

/** How a dashcam reaches the Companion right now (best first). */
enum class LinkTransport(val label: String) {
  Lan("Same Wi-Fi"),
  Hotspot("Dashcam hotspot"),
  Ble("Bluetooth LE"),
  Offline("Offline"),
}

/** Connection status for a paired dashcam, independent of transport. */
enum class DashcamLinkState(val label: String) {
  Connected("Connected"),
  Connecting("Connecting…"),
  Offline("Offline"),
}

enum class RecordingState(val label: String) {
  Recording("Recording"),
  Parked("Parked · motion watch"),
  Paused("Paused"),
  Overheated("Cooling down"),
}

data class Dashcam(
  val id: String,
  val name: String,
  val model: String,
  val state: RecordingState?,
  val transport: LinkTransport,
  val batteryPercent: Int?,
  val temperatureC: Int?,
  val storageUsedGb: Float?,
  val storageTotalGb: Float?,
  val lenses: List<CameraLens>,
  val lastSeen: String?,
  val link: DashcamLinkState = if (transport == LinkTransport.Offline) DashcamLinkState.Offline else DashcamLinkState.Connected,
  /** In parking mode; null when it isn't recording or can't be parked remotely (hides the control). */
  val parked: Boolean? = null,
  /** What the Dashcam says it is doing, e.g. "Parked · motion watch". */
  val stateLabel: String = "",
  /** Stable clip folder name, used to disambiguate tabs when two dashcams share a display name. */
  val folderName: String = name,
)

enum class ClipKind(val label: String) {
  Loop("Loop"),
  Event("Event"),
  Motion("Motion"),
  Manual("Saved"),
}

data class Clip(
  val id: String,
  val dashcamId: String,
  val title: String,
  val startedAt: String,
  val durationSec: Int,
  val sizeMb: Int,
  val kind: ClipKind,
  val lens: CameraLens,
  val offloaded: Boolean,
  val sha256: String,
  /** The local `.mp4` once offloaded; null for sample clips and clips still on the Dashcam. */
  val localPath: String? = null,
  /** Sibling telemetry `.srt`, when it exists. */
  val srtPath: String? = null,
)

data class PairedPeer(val name: String, val kind: String, val addedOn: String, val owner: Boolean, val id: String = name)

/** Realistic made-up data for previews and sample mode (AppKit sample-mode). */
object SampleData {
  val dashcams: List<Dashcam> =
    listOf(
      Dashcam(
        id = "dc-redmi-note8",
        name = "Front windshield",
        model = "Redmi Note 8 · Android 11",
        state = RecordingState.Recording,
        transport = LinkTransport.Lan,
        batteryPercent = 100,
        temperatureC = 41,
        storageUsedGb = 38.4f,
        storageTotalGb = 64f,
        lenses = listOf(CameraLens.Front, CameraLens.Cabin),
        lastSeen = "Now",
        parked = false,
        stateLabel = "Recording",
      ),
      Dashcam(
        id = "dc-galaxy-a50",
        name = "Rear window",
        model = "Galaxy A50 · Android 11",
        state = RecordingState.Parked,
        transport = LinkTransport.Ble,
        batteryPercent = 82,
        temperatureC = 33,
        storageUsedGb = 12.9f,
        storageTotalGb = 32f,
        lenses = listOf(CameraLens.Front),
        lastSeen = "4 min ago",
        link = DashcamLinkState.Connected,
        parked = true,
        stateLabel = "Parked · motion watch",
      ),
    )

  val offlineDashcam: Dashcam =
    Dashcam(
      id = "dc-offline",
      name = "Trunk cam",
      model = "Paired dashcam",
      state = null,
      transport = LinkTransport.Offline,
      batteryPercent = null,
      temperatureC = null,
      storageUsedGb = null,
      storageTotalGb = null,
      lenses = listOf(CameraLens.Front),
      lastSeen = null,
      link = DashcamLinkState.Offline,
      parked = null,
      stateLabel = "",
    )

  val clips: List<Clip> =
    listOf(
      clip("seg-0412", "dc-redmi-note8", "Highway NH48", "Today 08:42", 60, 92, ClipKind.Loop, false),
      clip("seg-0411", "dc-redmi-note8", "Hard brake · 0.6 g", "Today 08:41", 45, 70, ClipKind.Event, false),
      clip("seg-0398", "dc-redmi-note8", "Office parking", "Yesterday 18:10", 30, 41, ClipKind.Motion, true),
      clip("seg-0377", "dc-redmi-note8", "Saved by voice", "Yesterday 09:02", 60, 95, ClipKind.Manual, true),
      clip("seg-0102", "dc-galaxy-a50", "Night motion", "Mon 23:17", 25, 33, ClipKind.Motion, false),
    )

  /** Sample "Download All & Clear" run: one clearing, one downloading, one kept (locked). */
  val offloadState: OffloadState =
    OffloadState(
      running = true,
      entries =
        listOf(
          OffloadEntry(segment(clips[2], locked = false), OffloadStatus.Cleared, 1f),
          OffloadEntry(segment(clips[1], locked = true), OffloadStatus.KeptOnDashcam, 1f),
          OffloadEntry(segment(clips[0], locked = false), OffloadStatus.Downloading, 0.64f),
          OffloadEntry(segment(clips[3], locked = false), OffloadStatus.Queued),
        ),
      freedBytes = 41L * 1024 * 1024,
    )

  fun segment(clip: Clip, locked: Boolean = clip.kind == ClipKind.Event): SegmentInfo =
    SegmentInfo(
      id = clip.id,
      startMs = 0,
      durationMs = clip.durationSec * 1000L,
      sizeBytes = clip.sizeMb * 1024L * 1024,
      locked = locked,
      sha256Hex = clip.sha256,
      category = if (clip.kind == ClipKind.Loop) "LOOP" else "EVENT",
    )

  val peers: List<PairedPeer> =
    listOf(
      PairedPeer("Pixel 9 Pro XL", "Phone", "15 Dec 2026", owner = true),
      PairedPeer("Work PC", "Windows", "15 Dec 2026", owner = false),
      PairedPeer("Android Auto", "Car display", "15 Dec 2026", owner = false),
    )

  const val SAMPLE_SAS = "482 913"

  fun dashcam(id: String): Dashcam = dashcams.find { it.id == id } ?: dashcams.first()

  fun clip(id: String): Clip = clips.find { it.id == id } ?: clips.first()

  fun clipsFor(dashcamId: String): List<Clip> = clips.filter { it.dashcamId == dashcamId }

  private fun clip(
    id: String,
    dashcamId: String,
    title: String,
    startedAt: String,
    durationSec: Int,
    sizeMb: Int,
    kind: ClipKind,
    offloaded: Boolean,
  ) =
    Clip(
      id = id,
      dashcamId = dashcamId,
      title = title,
      startedAt = startedAt,
      durationSec = durationSec,
      sizeMb = sizeMb,
      kind = kind,
      lens = CameraLens.Front,
      offloaded = offloaded,
      sha256 = "9f2c41e0b7d35a18${id.takeLast(4)}c0ffee52a1d9",
    )
}
