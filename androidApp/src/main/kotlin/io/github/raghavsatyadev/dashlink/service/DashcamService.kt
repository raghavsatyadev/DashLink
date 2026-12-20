package io.github.raghavsatyadev.dashlink.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.UserManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.raghavsatyadev.dashlink.MainActivity
import io.github.raghavsatyadev.dashlink.R
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.recording.DashcamState
import io.github.raghavsatyadev.dashlink.recording.PreviewFrameEncoder
import io.github.raghavsatyadev.dashlink.recording.RecordingSession
import io.github.raghavsatyadev.dashlink.survival.ThermalBatteryGovernor
import io.github.raghavsatyadev.dashlink.telemetry.GpsTelemetryTracker
import io.github.raghavsatyadev.dashlink.triggers.CarBluetooth
import io.github.raghavsatyadev.dashlink.triggers.TriggerHub
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The dashcam foreground service. Keeps recording with the screen off (partial wake lock), survives
 * the activity going away, and starts the engine only once the user's storage is unlocked (it is
 * `directBootAware`, so it can be launched before first unlock and wait).
 */
class DashcamService : LifecycleService() {
  private var session: RecordingSession? = null
  private var governor: ThermalBatteryGovernor? = null
  private var tracker: GpsTelemetryTracker? = null
  private var triggerHub: TriggerHub? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var runJob: Job? = null
  /** The previous run while it is still flushing; a new run must not touch its files or camera. */
  private var stopJob: Job? = null
  private var startAfterStop = false
  private var lastStartId = 0
  private var activeTypes = 0
  private var receiversOn = false
  private var mediaReceiverOn = false
  private var unlockReceiverOn = false

  override fun onCreate() {
    super.onCreate()
    createChannel()
  }

  override fun onBind(intent: Intent): IBinder? {
    super.onBind(intent)
    return null
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    lastStartId = startId
    if (intent?.action == ACTION_STOP) {
      stopRecording()
      return START_NOT_STICKY
    }
    // Must happen right away for a startForegroundService() launch, before any slow work.
    if (!goForeground()) {
      stopSelf()
      return START_NOT_STICKY
    }
    if (intent?.action == ACTION_TRIGGER_EVENT) {
      session?.triggerEvent(intent.getStringExtra(EXTRA_EVENT_REASON) ?: "manual")
      return START_STICKY
    }
    if (runJob != null) return START_STICKY
    if (stopJob != null) {
      startAfterStop = true
      return START_STICKY
    }
    val users = getSystemService(UserManager::class.java)
    if (users.isUserUnlocked) startRecording() else waitForUnlock()
    return START_STICKY
  }

  override fun onDestroy() {
    startAfterStop = false
    DashcamRuntime.parkRequest = null
    runJob?.cancel()
    runJob = null
    teardownReceivers()
    governor?.stop()
    governor = null
    // Flush the recording session BEFORE detaching TriggerHub and GPS so final sidecars write cleanly.
    session?.analysisSink = null
    session?.stopImmediate()
    session = null
    triggerHub?.stop()
    triggerHub = null
    tracker?.stop()
    tracker = null
    releaseWakeLock()
    DashcamRuntime.status.update { it.copy(state = DashcamState.IDLE, sessionStartEpochMs = 0) }
    super.onDestroy()
  }

  private fun startRecording() {
    acquireWakeLock()
    registerReceivers()
    val config = DashcamRuntime.config(this)
    val s = RecordingSession(this, this, lifecycleScope, config, DashcamRuntime.status)
    s.analysisSink = PreviewFrameEncoder(AndroidLink.get(this).preview)
    session = s
    val g =
      ThermalBatteryGovernor(this, lifecycleScope) {
        val parked = DashcamRuntime.status.value.state.name.startsWith("PARK")
        if (parked) config.value.parkingBatteryCutoffPercent else config.value.drivingBatteryCutoffPercent
      }
    governor = g
    val t = GpsTelemetryTracker(this, lifecycleScope, DashcamRuntime.status)
    tracker = t
    val hub = TriggerHub(this, lifecycleScope, s, t, config, DashcamRuntime.status)
    triggerHub = hub
    DashcamRuntime.status.update { it.copy(parked = false) }
    runJob =
      lifecycleScope.launch {
        g.start()
        s.onGovernor(g.state.value)
        t.start()
        hub.start()
        // On the service's scope, so a Companion that disconnects can't cut a mode switch short.
        DashcamRuntime.parkRequest = { park -> lifecycleScope.async { hub.requestParked(park) }.await() }
        s.start()
        launch { g.state.collect { s.onGovernor(it) } }
        launch { config.drop(1).collect { s.onConfigChanged() } }
        launch {
          while (isActive) {
            delay(TYPE_CHECK_MS)
            addNewlyGrantedTypes()
          }
        }
        // Keep the notification text in step with what the engine is doing.
        launch {
          DashcamRuntime.status.map { it.state to it.message }.distinctUntilChanged().collect { (state, msg) ->
            notify(state.label, msg)
          }
        }
      }
  }

  private fun stopRecording() {
    startAfterStop = false
    DashcamRuntime.parkRequest = null
    if (stopJob != null) return
    val s = session
    val job = runJob
    val g = governor
    val hub = triggerHub
    val t = tracker
    if (s == null || job == null) {
      hub?.stop()
      t?.stop()
      g?.stop()
      triggerHub = null
      tracker = null
      governor = null
      ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
      return
    }
    session = null
    runJob = null
    governor = null
    triggerHub = null
    tracker = null
    stopJob = lifecycleScope.launch {
      withContext(NonCancellable) {
        job.cancel()
        g?.stop()
        // Flush the final segment + its telemetry sidecars before detaching TriggerHub and GPS.
        s.stop()
        hub?.stop()
        t?.stop()
      }
      stopJob = null
      if (startAfterStop) {
        startAfterStop = false
        startRecording()
      } else {
        ServiceCompat.stopForeground(this@DashcamService, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // A start that is already queued keeps the service alive.
        stopSelf(lastStartId)
      }
    }
  }

  /** Service types whose permissions are granted right now. */
  private fun grantedTypes(): Int {
    var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
    if (granted(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
    val cfg = DashcamRuntime.config(this).value
    // Mute only zero-fills PCM; the mic stays open, so the type must cover it either way.
    if (granted(Manifest.permission.RECORD_AUDIO) && cfg.audioEnabled) {
      types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    }
    if (granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
      types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
    }
    return types
  }

  /** Location or microphone granted mid-run only counts in the background once it is a type here. */
  private fun addNewlyGrantedTypes() {
    val types = activeTypes or grantedTypes()
    if (types == activeTypes) return
    val st = DashcamRuntime.status.value
    runCatching {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(st.state.label, st.message), types)
        activeTypes = types
        Log.i(TAG, "foreground types now $types")
      }
      // Refused while the app is in the background; the next check tries again.
      .onFailure { Log.d(TAG, "foreground types $types refused: ${it.message}") }
  }

  /**
   * Foreground with only the types whose permissions are granted (Android 14+ throws otherwise).
   * `connectedDevice` always qualifies through the normal CHANGE_NETWORK_STATE permission.
   */
  private fun goForeground(): Boolean {
    val types = grantedTypes()
    val notification = buildNotification(DashcamState.DRIVING.label, "")
    return try {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, types)
      activeTypes = types
      true
    } catch (e: Exception) {
      // Sticky restart from the background: camera/mic types are while-in-use only.
      Log.w(TAG, "startForeground($types) refused", e)
      DashcamRuntime.status.update { it.copy(state = DashcamState.IDLE, message = "Open DashLink to resume recording") }
      runCatching {
        ServiceCompat.startForeground(
          this,
          NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
      }
      false
    }
  }

  private fun waitForUnlock() {
    if (unlockReceiverOn) return
    Log.i(TAG, "user locked; waiting for first unlock")
    DashcamRuntime.status.update { it.copy(message = "Unlock the phone once to start recording") }
    unlockReceiverOn = true
    ContextCompat.registerReceiver(
      this,
      unlockReceiver,
      IntentFilter(Intent.ACTION_USER_UNLOCKED),
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    val users = getSystemService(UserManager::class.java)
    if (users != null && users.isUserUnlocked) {
      runCatching { unregisterReceiver(unlockReceiver) }
      unlockReceiverOn = false
      if (runJob == null) startRecording()
    }
  }

  private val unlockReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        runCatching { unregisterReceiver(this) }
        unlockReceiverOn = false
        if (runJob == null) startRecording()
      }
    }

  /** Power and car-Bluetooth events routed to [TriggerHub]'s `CarAutomation` and governor. */
  private val eventsReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        when (intent.action) {
          Intent.ACTION_POWER_CONNECTED -> {
            DashcamRuntime.status.update { it.copy(charging = true) }
            triggerHub?.onPowerChanged(true)
          }
          Intent.ACTION_POWER_DISCONNECTED -> {
            DashcamRuntime.status.update { it.copy(charging = false) }
            triggerHub?.onPowerChanged(false)
          }
          BluetoothDevice.ACTION_ACL_CONNECTED -> {
            onCarBluetooth(true, device)
          }
          BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
            onCarBluetooth(false, device)
          }
        }
        governor?.refresh()
      }
    }

  private fun onCarBluetooth(connected: Boolean, device: BluetoothDevice?) {
    if (!CarBluetooth.matches(this, DashcamRuntime.config(this).value, device)) return
    DashcamRuntime.status.update { it.copy(carBluetooth = connected) }
    triggerHub?.onBluetoothChanged(connected, device)
  }

  private val mediaReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        Log.w(TAG, "storage event ${intent.action}; refreshing recording volume")
        session?.onStorageChanged()
      }
    }

  private fun registerReceivers() {
    if (!receiversOn) {
      val filter =
        IntentFilter().apply {
          addAction(Intent.ACTION_POWER_CONNECTED)
          addAction(Intent.ACTION_POWER_DISCONNECTED)
          addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
          addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
      // ACL broadcasts come from the Bluetooth process, not system_server, so NOT_EXPORTED would
      // never see them; all four actions are protected broadcasts, so exporting can't be spoofed.
      ContextCompat.registerReceiver(this, eventsReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
      receiversOn = true
    }
    if (!mediaReceiverOn) {
      val mediaFilter =
        IntentFilter().apply {
          addAction(Intent.ACTION_MEDIA_EJECT)
          addAction(Intent.ACTION_MEDIA_UNMOUNTED)
          addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
          addDataScheme("file")
        }
      ContextCompat.registerReceiver(this, mediaReceiver, mediaFilter, ContextCompat.RECEIVER_EXPORTED)
      mediaReceiverOn = true
    }
  }

  private fun teardownReceivers() {
    if (receiversOn) runCatching { unregisterReceiver(eventsReceiver) }
    if (mediaReceiverOn) runCatching { unregisterReceiver(mediaReceiver) }
    if (unlockReceiverOn) runCatching { unregisterReceiver(unlockReceiver) }
    receiversOn = false
    mediaReceiverOn = false
    unlockReceiverOn = false
  }

  // A dashcam records for hours with the screen off; the lock is released on stop/destroy.
  @SuppressLint("WakelockTimeout")
  private fun acquireWakeLock() {
    if (wakeLock?.isHeld == true) return
    wakeLock =
      getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG).apply {
        setReferenceCounted(false)
        acquire()
      }
  }

  private fun releaseWakeLock() {
    wakeLock?.takeIf { it.isHeld }?.release()
    wakeLock = null
  }

  private fun createChannel() {
    val channel =
      NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Shown while the dashcam is recording"
        setShowBadge(false)
      }
    getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
  }

  private fun notify(title: String, text: String) {
    if (runJob == null) return
    val nm = getSystemService(NotificationManager::class.java)
    runCatching { nm.notify(NOTIFICATION_ID, buildNotification(title, text)) }
  }

  private fun buildNotification(title: String, text: String): Notification {
    val open =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val stop =
      PendingIntent.getService(
        this,
        1,
        Intent(this, DashcamService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_dashlink)
      .setContentTitle("DashLink · $title")
      .setContentText(text.ifBlank { "Dashcam is running" })
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .setContentIntent(open)
      .addAction(0, "Stop", stop)
      .build()
  }

  private fun granted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

  companion object {
    private const val TAG = "DashcamService"
    const val ACTION_START = "io.github.raghavsatyadev.dashlink.action.START"
    const val ACTION_STOP = "io.github.raghavsatyadev.dashlink.action.STOP"
    const val ACTION_TRIGGER_EVENT = "io.github.raghavsatyadev.dashlink.action.TRIGGER_EVENT"
    const val EXTRA_EVENT_REASON = "reason"
    private const val CHANNEL_ID = "recording"
    private const val NOTIFICATION_ID = 42
    private const val TYPE_CHECK_MS = 5_000L
    private const val WAKE_TAG = "DashLink:recording"
  }
}
