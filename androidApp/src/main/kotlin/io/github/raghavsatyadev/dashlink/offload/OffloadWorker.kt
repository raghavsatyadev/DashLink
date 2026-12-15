package io.github.raghavsatyadev.dashlink.offload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.raghavsatyadev.dashlink.MainActivity
import io.github.raghavsatyadev.dashlink.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** Runs one verified Download-all & Clear pass as a dataSync foreground job. */
class OffloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result = coroutineScope {
    val engine = AndroidOffload.get(applicationContext).engine
    // Android 12+ may refuse a foreground start from the background; the pass still runs as plain work.
    val inForeground =
      try {
        setForeground(info(engine.state.value))
        true
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        false
      }
    val nm = applicationContext.getSystemService(NotificationManager::class.java)
    val updates =
      launch {
        engine.state.distinctUntilChangedBy { it.done to it.entries.size }.conflate().collect {
          if (inForeground) runCatching { nm.notify(NOTIFICATION_ID, notification(it)) }
        }
      }
    try {
      engine.runOnce()
    } finally {
      updates.cancel()
    }
    Result.success()
  }

  override suspend fun getForegroundInfo(): ForegroundInfo = info(AndroidOffload.get(applicationContext).engine.state.value)

  private fun info(state: OffloadState): ForegroundInfo =
    ForegroundInfo(NOTIFICATION_ID, notification(state), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

  private fun notification(state: OffloadState): Notification {
    val ctx = applicationContext
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, "Clip downloads", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Shown while clips are copied from the Dashcam"
        setShowBadge(false)
      }
    )
    val open =
      PendingIntent.getActivity(
        ctx,
        2,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val total = state.entries.size
    return NotificationCompat.Builder(ctx, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_launcher_monochrome)
      .setContentTitle("DashLink · Downloading clips")
      .setContentText(if (total == 0) "Checking the Dashcam…" else "${state.done} of $total verified")
      .setProgress(total, state.done, total == 0)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_PROGRESS)
      .setContentIntent(open)
      .addAction(0, "Pause", WorkManager.getInstance(ctx).createCancelPendingIntent(id))
      .build()
  }

  companion object {
    private const val WORK = "dashlink-offload"
    private const val CHANNEL_ID = "offload"
    private const val NOTIFICATION_ID = 42

    fun enqueue(context: Context) {
      val request =
        OneTimeWorkRequestBuilder<OffloadWorker>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
      WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
      WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }
  }
}
