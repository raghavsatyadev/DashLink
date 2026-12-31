package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyChip
import io.github.raghavsatyadev.appkit.energy.EnergyGhostButton
import io.github.raghavsatyadev.appkit.energy.EnergySwitch
import io.github.raghavsatyadev.appkit.energy.EnergyTextField
import io.github.raghavsatyadev.dashlink.ui.common.tnum
import io.github.raghavsatyadev.dashlink.nav.SettingsSection
import io.github.raghavsatyadev.dashlink.recording.ConfigCodec as K
import io.github.raghavsatyadev.dashlink.recording.MotionSensitivity
import io.github.raghavsatyadev.dashlink.recording.NightModeSetting
import io.github.raghavsatyadev.dashlink.recording.ParkingMode
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.recording.SpeedUnit
import io.github.raghavsatyadev.dashlink.recording.VideoCodec
import io.github.raghavsatyadev.dashlink.recording.VideoProfile

/** One remote setting row, bound to a `ConfigCodec` key. Edits are sent as `key -> value`. */
sealed interface RemoteRow {
  val key: String
  val title: String
  val hint: String
}

data class ToggleRow(
  override val key: String,
  override val title: String,
  override val hint: String,
  val on: Boolean,
  /** Codec values for on/off; booleans by default (codec and profile use enum names). */
  val onValue: String = "true",
  val offValue: String = "false",
) : RemoteRow

data class ChoiceRow(
  override val key: String,
  override val title: String,
  override val hint: String,
  /** value -> label */
  val options: List<Pair<String, String>>,
  val selected: String,
) : RemoteRow

data class TextRow(
  override val key: String,
  override val title: String,
  override val hint: String,
  val value: String,
  val maxLength: Int,
) : RemoteRow

/** The rows of [section] for the Dashcam's current [c]. */
fun remoteRows(section: SettingsSection, c: RecordingConfig): List<RemoteRow> =
  when (section) {
    SettingsSection.Recording ->
      listOf(
        ToggleRow(K.CODEC, "H.265", "Half the size; old phones may run warm", c.codec == VideoCodec.H265, VideoCodec.H265.name, VideoCodec.H264.name),
        ToggleRow(K.PROFILE, "1080p", "Off records 720p: smaller and cooler", c.profile == VideoProfile.FHD, VideoProfile.FHD.name, VideoProfile.HD.name),
        ChoiceRow(K.SEGMENT_SECONDS, "Clip length", "Each loop file on the dashcam", listOf("30" to "30 s", "60" to "1 min", "120" to "2 min", "180" to "3 min"), c.segmentSeconds.toString()),
        ToggleRow(K.AUDIO, "Cabin audio", "Records the microphone with the video", c.audioEnabled),
        ToggleRow(K.MIC_MUTED, "Mute microphone", "Keeps the audio track silent", c.micMuted),
        ToggleRow(
          K.DUAL_CAMERA,
          "Dual camera (front + cabin)",
          "Records a 720p cabin stream alongside the road on Android 11+ devices; auto-off when hot",
          c.dualCameraEnabled,
        ),
      )
    SettingsSection.Motion ->
      listOf(
        ToggleRow(K.IMPACT, "G-sensor events", "Save the seconds before and after a bump or crash", c.impactEnabled),
        ToggleRow(K.MOTION, "Parked motion", "Save a clip when something moves in the watched zones", c.motionEnabled),
        ChoiceRow(K.MOTION_SENSITIVITY, "Motion sensitivity", "Low ignores most trees, rain and shadows", MotionSensitivity.entries.map { it.name to it.label }, c.motionSensitivity.name),
        ChoiceRow(K.PRE_EVENT, "Before the event", "Kept in memory, never on disk until something happens", listOf("10" to "10 s", "12" to "12 s", "15" to "15 s"), c.preEventSeconds.toString()),
        ChoiceRow(K.POST_EVENT, "After the event", "Recorded straight into the locked event clip", listOf("20" to "20 s", "25" to "25 s", "30" to "30 s"), c.postEventSeconds.toString()),
      )
    SettingsSection.Parking ->
      listOf(
        ToggleRow(K.AUTO_PARKING, "Auto parking", "Parks 30 s after the phone is unplugged and off car Bluetooth. Plugged in, it keeps recording", c.autoParking),
        ChoiceRow(K.PARKING_MODE, "When parked", parkingHint(c.parkingMode), ParkingMode.entries.map { it.name to it.label }, c.parkingMode.name),
        TextRow(K.CAR_BT, "Car Bluetooth address", "Blank: any car kit or hands-free device counts as the car", c.carBluetoothAddress, 17),
      )
    SettingsSection.Night ->
      listOf(
        ChoiceRow(K.NIGHT_MODE, "Night mode", "Auto uses the light sensor and camera exposure", NightModeSetting.entries.map { it.name to it.label }, c.nightMode.name),
        ToggleRow(K.NIGHT_SCHEDULE, "Sunset schedule", "Also switch at local sunset and sunrise (uses GPS)", c.nightSunsetSchedule),
        ToggleRow(K.NIGHT_SHUTTER_CAP, "Cap the shutter", "Sharper plates at night, darker picture; only on cameras with manual control", c.nightShutterCap),
      )
    SettingsSection.Telemetry ->
      listOf(
        ToggleRow(K.TELEMETRY, "GPS telemetry", "Writes time, speed and position next to each clip (.srt + .jsonl)", c.telemetryEnabled),
        ChoiceRow(K.SPEED_UNIT, "Speed unit", "In subtitles and the overlay", SpeedUnit.entries.map { it.name to it.label }, c.speedUnit.name),
        TextRow(K.PLATE, "Vehicle plate or label", "Shown in every subtitle and on the overlay", c.vehiclePlate, K.MAX_PLATE),
        ToggleRow(K.BURN_IN, "Burn into the video", "Draws time and speed onto the picture; turns off when the phone runs warm", c.burnInOverlay),
      )
    SettingsSection.Voice ->
      listOf(
        ToggleRow(K.VOICE_CUES, "Voice cues", "Says \"Recording started\", \"Event locked\", \"Thermal pause\" and \"Low battery\" aloud", c.voiceCues),
      )
  }

private fun parkingHint(mode: ParkingMode): String = mode.hint

/** Renders one [RemoteRow] inside a grouped [InstrumentCard]; every change calls [onEdit]. */
@Composable
fun RemoteRowItem(row: RemoteRow, onEdit: (String, String) -> Unit, enabled: Boolean = true) {
  when (row) {
    is ToggleRow ->
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .toggleable(
              value = row.on,
              enabled = enabled,
              role = Role.Switch,
              onValueChange = { onEdit(row.key, if (it) row.onValue else row.offValue) },
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          Text(row.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        EnergySwitch(checked = row.on, onCheckedChange = null, enabled = enabled)
      }
    is ChoiceRow ->
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(row.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          row.options.forEach { (value, label) ->
            EnergyChip(
              selected = value == row.selected,
              enabled = enabled,
              onClick = { if (enabled) onEdit(row.key, value) },
            ) { Text(label, style = MaterialTheme.typography.labelLarge.tnum(), maxLines = 1, softWrap = false) }
          }
        }
      }
    is TextRow -> {
      // Local draft so typing doesn't send a signed command per keystroke; Apply sends it once.
      var draft by remember(row.key, row.value) { mutableStateOf(row.value) }
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(row.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        EnergyTextField(
          value = draft,
          onValueChange = { draft = it.take(row.maxLength) },
          enabled = enabled,
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
          trailingIcon = {
            if (enabled && draft != row.value) EnergyGhostButton(onClick = { onEdit(row.key, draft.trim()) }) { Text("Apply") }
          },
        )
      }
    }
  }
}
