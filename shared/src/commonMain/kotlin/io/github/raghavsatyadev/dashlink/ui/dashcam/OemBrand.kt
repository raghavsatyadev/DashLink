package io.github.raghavsatyadev.dashlink.ui.dashcam

/** One concrete system-setting step for a phone brand's background-killer controls. */
data class OemStep(val title: String, val path: String, val why: String)

/** Mainstream Android brands with exact battery, autostart, and recents-lock instructions. */
enum class OemBrand(
  val label: String,
  val skin: String,
  val summary: String,
  val hasOemAutostart: Boolean,
  val steps: List<OemStep>,
) {
  Samsung(
    label = "Samsung",
    skin = "One UI",
    summary = "Samsung puts unused apps into Deep Sleep, which stops dashcam recording after a few days.",
    hasOemAutostart = true,
    steps =
      listOf(
        OemStep(
          "Set Battery to Unrestricted",
          "Settings › Apps › DashLink › Battery › Unrestricted",
          "Stops One UI from throttling or killing the recording service while the screen is black.",
        ),
        OemStep(
          "Add to Never auto sleeping apps",
          "Settings › Battery › Background usage limits › Never auto sleeping apps › + › DashLink",
          "Prevents Samsung Device Care from putting DashLink to sleep when you don't open it.",
        ),
        OemStep(
          "Keep permissions & activity active",
          "Settings › Apps › DashLink › Remove permissions if app is unused › OFF",
          "Keeps camera and microphone permissions active even if you never touch the mounted phone.",
        ),
        OemStep(
          "Lock DashLink in Recents",
          "Open Recent Apps › tap the DashLink app icon at the top › Keep open",
          "Prevents 'Close all' from terminating DashLink.",
        ),
      ),
  ),
  Pixel(
    label = "Pixel",
    skin = "Google Android",
    summary = "Pixel is close to stock Android — disabling battery optimization and unused-app hibernation is enough.",
    hasOemAutostart = false,
    steps =
      listOf(
        OemStep(
          "Allow unrestricted background usage",
          "Settings › Apps › DashLink › App battery usage › Allow background usage › Unrestricted",
          "Lets recording and BLE auto-connect run without Doze interruptions.",
        ),
        OemStep(
          "Turn off Pause app activity if unused",
          "Settings › Apps › DashLink › Manage app if unused (or Pause app activity if unused) › OFF",
          "Stops Android from revoking camera/location permissions after months in the car.",
        ),
        OemStep(
          "Check Adaptive Battery (optional)",
          "Settings › Battery › Battery diagnostics / Adaptive preferences › Adaptive Battery",
          "Unrestricted per-app battery already exempts DashLink; only turn this off if recording still pauses.",
        ),
      ),
  ),
  Xiaomi(
    label = "Xiaomi / POCO",
    skin = "HyperOS & MIUI",
    summary = "Xiaomi, Redmi, and POCO aggressively block background starts unless Autostart and No restrictions are both set.",
    hasOemAutostart = true,
    steps =
      listOf(
        OemStep(
          "Enable Background Autostart",
          "Settings › Apps › Manage apps › DashLink › Background autostart (or Autostart) › ON",
          "Required so DashLink starts automatically after a reboot or when car USB power turns on.",
        ),
        OemStep(
          "Set Battery saver to No restrictions",
          "Settings › Apps › Manage apps › DashLink › Battery saver › No restrictions",
          "Stops HyperOS/MIUI from killing the camera service after 10–15 minutes of screen-off blackout.",
        ),
        OemStep(
          "Allow background pop-ups & lock screen",
          "Settings › Apps › Manage apps › DashLink › Other permissions › Display pop-up windows while running in the background › Allow",
          "Lets DashLink open straight into Blackout mode when car power connects.",
        ),
        OemStep(
          "Lock DashLink in Recents",
          "Open Recent Apps › long-press DashLink › tap the Lock icon",
          "Stops MIUI's memory cleaner from sweeping DashLink.",
        ),
        OemStep(
          "Disable unused-app pause",
          "Settings › Apps › Manage apps › DashLink › Pause app activity if unused › OFF",
          "Prevents MIUI from revoking permissions on a phone you never touch.",
        ),
      ),
  ),
  OnePlus(
    label = "OnePlus",
    skin = "OxygenOS",
    summary = "OxygenOS needs background activity, auto-launch, and standby optimization turned off for long drives.",
    hasOemAutostart = true,
    steps =
      listOf(
        OemStep(
          "Allow background activity & auto-launch",
          "Settings › Apps › App management › DashLink › Battery usage › Allow background activity ON + Allow auto-launch ON",
          "Keeps DashLink alive in the background and lets it boot with the car.",
        ),
        OemStep(
          "Turn off Sleep standby optimization",
          "Settings › Battery › More settings › Sleep standby optimization › OFF (and Optimize battery use › DashLink › Don't optimize)",
          "Prevents OxygenOS from freezing DashLink during overnight parking mode.",
        ),
        OemStep(
          "Lock DashLink in Recents",
          "Open Recent Apps › tap the 3-dot menu on DashLink › Lock",
          "Keeps DashLink pinned even when clearing recent apps.",
        ),
        OemStep(
          "Disable unused-app pause",
          "Settings › Apps › App management › DashLink › Pause app activity if unused › OFF",
          "Keeps permissions granted indefinitely.",
        ),
      ),
  ),
  OppoRealme(
    label = "OPPO / Realme",
    skin = "ColorOS & Realme UI",
    summary = "ColorOS and Realme UI freeze background apps unless auto-launch and background activity are explicitly allowed.",
    hasOemAutostart = true,
    steps =
      listOf(
        OemStep(
          "Allow background activity & auto-launch",
          "Settings › Apps › App management › DashLink › Battery usage › Allow foreground activity + Allow background activity + Allow auto-launch › ON",
          "Required so ColorOS does not kill recording or block car-power auto-start.",
        ),
        OemStep(
          "Turn off App Quick Freeze",
          "Settings › Battery › More settings › App quick freeze › DashLink › OFF",
          "Stops ColorOS from freezing DashLink when the screen goes black.",
        ),
        OemStep(
          "Lock DashLink in Recents",
          "Open Recent Apps › tap the 3-dot menu on DashLink › Lock",
          "Prevents the task killer from closing DashLink.",
        ),
        OemStep(
          "Disable unused-app pause",
          "Settings › Apps › App management › DashLink › Pause app activity if unused › OFF",
          "Prevents automatic permission revocation.",
        ),
      ),
  ),
  VivoIqoo(
    label = "Vivo / iQOO",
    skin = "Funtouch OS & OriginOS",
    summary = "Vivo and iQOO require both High/Unrestricted background power and Autostart in iManager or App Info.",
    hasOemAutostart = true,
    steps =
      listOf(
        OemStep(
          "Allow Unrestricted / High background power",
          "Settings › Apps › See all apps › DashLink › App battery usage › Unrestricted (or Settings › Battery › Background power consumption management › DashLink › Don't restrict)",
          "Stops Funtouch OS / OriginOS from killing recording after a few minutes.",
        ),
        OemStep(
          "Enable Autostart",
          "Settings › Apps › See all apps › DashLink › Permissions › Autostart › ON (or iManager › App manager › Autostart › DashLink › ON)",
          "Allows DashLink to start automatically on reboot and USB power.",
        ),
        OemStep(
          "Allow background pop-ups",
          "Settings › Apps › DashLink › Display over other apps / Background pop-ups › Allow",
          "Lets DashLink launch directly into Blackout recording mode.",
        ),
        OemStep(
          "Lock DashLink in Recents",
          "Open Recent Apps › tap the arrow/menu above DashLink › Lock",
          "Keeps DashLink protected from one-tap memory cleanup.",
        ),
      ),
  ),
  Motorola(
    label = "Motorola",
    skin = "Hello UI / My UX",
    summary = "Motorola is close to stock Android, with one extra Background App Use check in Battery settings.",
    hasOemAutostart = false,
    steps =
      listOf(
        OemStep(
          "Set Battery to Unrestricted",
          "Settings › Apps › DashLink › App battery usage › Unrestricted",
          "Prevents Doze and background throttling during long drives.",
        ),
        OemStep(
          "Allow background use in Manage background apps",
          "Settings › Battery › Manage background apps › DashLink › Always allow",
          "Ensures Moto's battery manager never puts DashLink to sleep.",
        ),
        OemStep(
          "Turn off Pause app activity if unused",
          "Settings › Apps › DashLink › Pause app activity if unused › OFF",
          "Keeps camera and location permissions active permanently.",
        ),
      ),
  ),
  Nothing(
    label = "Nothing",
    skin = "Nothing OS",
    summary = "Nothing OS follows stock Android closely — unrestricted battery and disabling unused-app pause are all you need.",
    hasOemAutostart = false,
    steps =
      listOf(
        OemStep(
          "Set App battery usage to Unrestricted",
          "Settings › Apps › DashLink › App battery usage › Unrestricted",
          "Keeps recording and BLE auto-connect running without interruption.",
        ),
        OemStep(
          "Turn off Pause app activity if unused",
          "Settings › Apps › DashLink › Pause app activity if unused › OFF",
          "Stops Android from revoking permissions while mounted in the car.",
        ),
      ),
  ),
  Other(
    label = "Other",
    skin = "Generic Android",
    summary = "For Asus, Sony, Nokia, Huawei/Honor, or custom ROMs, disable battery optimization and allow background start.",
    hasOemAutostart = true,
    steps =
      listOf(
        OemStep(
          "Set Battery to Unrestricted / Don't optimize",
          "Settings › Apps › DashLink › Battery › Unrestricted",
          "Exempts DashLink from Android Doze and background limits.",
        ),
        OemStep(
          "Enable Autostart / App Launch (if present)",
          "Settings › Apps › DashLink › Autostart / App launch › Manage manually (Auto-launch + Run in background ON)",
          "Needed on Huawei/Honor, Asus, Tecno, Infinix, and Transsion devices.",
        ),
        OemStep(
          "Turn off Pause app activity if unused",
          "Settings › Apps › DashLink › Pause app activity if unused › OFF",
          "Prevents Android from revoking camera permissions after inactivity.",
        ),
        OemStep(
          "Lock DashLink in Recents",
          "Open Recent Apps › tap or long-press DashLink › Lock / Pin",
          "Protects DashLink from aggressive RAM cleaners.",
        ),
      ),
  );

  companion object {
    fun detect(vendor: String): OemBrand {
      val v = vendor.lowercase()
      return when {
        "samsung" in v -> Samsung
        "google" in v || "pixel" in v -> Pixel
        "xiaomi" in v || "redmi" in v || "poco" in v || "blackshark" in v -> Xiaomi
        "oneplus" in v -> OnePlus
        "oppo" in v || "realme" in v -> OppoRealme
        "vivo" in v || "iqoo" in v -> VivoIqoo
        "motorola" in v || "moto" in v -> Motorola
        "nothing" in v -> Nothing
        else -> Other
      }
    }
  }
}
