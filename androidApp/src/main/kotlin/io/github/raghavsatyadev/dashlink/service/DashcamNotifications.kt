package io.github.raghavsatyadev.dashlink.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.raghavsatyadev.dashlink.MainActivity
import io.github.raghavsatyadev.dashlink.R

/** Notification channels and builders for [DashcamService] (ongoing recording + background-refusal alert). */
internal object DashcamNotifications {
  const val RECORDING_ID = 42
  private const val STOPPED_ALERT_ID = 43
  private const val CHANNEL_ID = "recording"
  private const val ALERT_CHANNEL_ID = "recording_alerts"

  fun createChannels(context: Context) {
    val nm = context.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Shown while the dashcam is recording"
        setShowBadge(false)
      }
    )
    nm.createNotificationChannel(
      NotificationChannel(ALERT_CHANNEL_ID, "Recording alerts", NotificationManager.IMPORTANCE_HIGH).apply {
        description = "Alerts when recording stops unexpectedly and needs attention"
      }
    )
  }

  fun buildRecording(context: Context, title: String, text: String): Notification {
    val open = openAppIntent(context, 0)
    val stop =
      PendingIntent.getService(
        context,
        1,
        Intent(context, DashcamService::class.java).setAction(DashcamService.ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    return NotificationCompat.Builder(context, CHANNEL_ID)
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

  /** Posted when Android restarts the service in the background and refuses camera/mic FGS types. */
  fun postStoppedAlert(context: Context) {
    val notification =
      NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_dashlink)
        .setContentTitle("Recording stopped")
        .setContentText("Tap to resume")
        .setAutoCancel(true)
        .setCategory(NotificationCompat.CATEGORY_ERROR)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(openAppIntent(context, 2))
        .build()
    runCatching { context.getSystemService(NotificationManager::class.java).notify(STOPPED_ALERT_ID, notification) }
  }

  fun cancelStoppedAlert(context: Context) {
    runCatching { context.getSystemService(NotificationManager::class.java).cancel(STOPPED_ALERT_ID) }
  }

  private fun openAppIntent(context: Context, requestCode: Int): PendingIntent =
    PendingIntent.getActivity(
      context,
      requestCode,
      Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
