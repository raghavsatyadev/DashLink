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
import androidx.work.workDataOf
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.DashLinkApp
import io.github.raghavsatyadev.dashlink.MainActivity
import io.github.raghavsatyadev.dashlink.R
import io.github.raghavsatyadev.dashlink.androidPrefs
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Runs one verified Download-all & Clear pass for a single dashcam as a dataSync foreground job. */
class OffloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  private val dashcamId: String
    get() = inputData.getString(KEY_DASHCAM_ID).orEmpty()

  override suspend fun doWork(): Result = coroutineScope {
    val targetId = dashcamId
    if (targetId.isBlank()) return@coroutineScope Result.success()
    val ctrl = AndroidLink.get(applicationContext).controller
    if (ctrl.peerStore.find(targetId) == null) return@coroutineScope Result.success()
    val offload = AndroidOffload.get(applicationContext)
    offload.clearPendingResume(targetId)
    val appPrefs = (applicationContext as? DashLinkApp)?.prefs ?: androidPrefs(applicationContext)
    if (appPrefs.role.value == AppRole.Dashcam) return@coroutineScope Result.success()
    val engine = offload.hub.engineFor(targetId)
    val notifId = offload.notificationIdFor(targetId)
    // Android 12+ may refuse a foreground start from the background; the pass still runs as plain work.
    val inForeground =
      try {
        setForeground(info(targetId, notifId, engine.state.value))
        true
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        false
      }
    val nm = applicationContext.getSystemService(NotificationManager::class.java)
    val updates =
      launch {
        engine.state.distinctUntilChangedBy { Triple(it.done, it.entries.size, it.waiting) }.conflate().collect {
          if (inForeground) runCatching { nm.notify(notifId, notification(targetId, notifId, it)) }
        }
      }
    ctrl.startClient()
    ctrl.hold(targetId)
    try {
      val ready =
        ctrl.offloadLink(targetId) != null ||
          withTimeoutOrNull(LINK_WAIT_MS) {
            ctrl.linkState(targetId).first { it is LinkState.Connected && ctrl.offloadLink(targetId) != null }
            true
          } == true
      if (!ready) {
        if (appPrefs.role.value == AppRole.Dashcam || ctrl.peerStore.find(targetId) == null) {
          offload.clearPendingResume(targetId)
          return@coroutineScope Result.success()
        }
        offload.markPendingResume(targetId)
        return@coroutineScope Result.retry()
      }
      val completed = engine.runOnce()
      if (completed) {
        offload.clearPendingResume(targetId)
        Result.success()
      } else if (appPrefs.role.value == AppRole.Dashcam || ctrl.peerStore.find(targetId) == null) {
        offload.clearPendingResume(targetId)
        Result.success()
      } else {
        // Still connected: only the retry backoff, or the reconnect watcher would restart it at once.
        if (ctrl.offloadLink(targetId) == null) offload.markPendingResume(targetId)
        Result.retry()
      }
    } finally {
      updates.cancel()
      ctrl.release(targetId)
    }
  }

  override suspend fun getForegroundInfo(): ForegroundInfo {
    val targetId = dashcamId
    val offload = AndroidOffload.get(applicationContext)
    val notifId = offload.notificationIdFor(targetId.ifBlank { "default" })
    val state = if (targetId.isBlank()) OffloadState() else offload.hub.engineFor(targetId).state.value
    return info(targetId, notifId, state)
  }

  private fun info(targetId: String, notifId: Int, state: OffloadState): ForegroundInfo =
    ForegroundInfo(notifId, notification(targetId, notifId, state), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

  private fun notification(targetId: String, notifId: Int, state: OffloadState): Notification {
    val ctx = applicationContext
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, "Clip downloads", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Shown while clips are copied from a Dashcam"
        setShowBadge(false)
      }
    )
    val dashcamName = AndroidLink.get(ctx).controller.peerStore.find(targetId)?.name ?: "Dashcam"
    val openIntent =
      Intent(ctx, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_OFFLOAD_DASHCAM_ID, targetId)
    val open =
      PendingIntent.getActivity(
        ctx,
        notifId,
        openIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val total = state.entries.size
    val contentText =
      when {
        state.waiting -> "Waiting for another dashcam…"
        total == 0 -> "Checking $dashcamName…"
        else -> "${state.done} of $total verified"
      }
    return NotificationCompat.Builder(ctx, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_dashlink)
      .setContentTitle("Saving clips from $dashcamName")
      .setContentText(contentText)
      .setProgress(total, state.done, state.waiting || total == 0)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_PROGRESS)
      .setContentIntent(open)
      .addAction(0, "Pause", WorkManager.getInstance(ctx).createCancelPendingIntent(id))
      .build()
  }

  companion object {
    const val EXTRA_OFFLOAD_DASHCAM_ID = "dashlink.offload.dashcam_id"
    private const val KEY_DASHCAM_ID = "dashcam_id"
    private const val LEGACY_WORK = "dashlink-offload"
    private const val WORK_PREFIX = "dashlink-offload-"
    private const val CHANNEL_ID = "offload"
    private const val LINK_WAIT_MS = 15_000L

    fun enqueue(context: Context, dashcamId: String, replaceExisting: Boolean = false) {
      val request =
        OneTimeWorkRequestBuilder<OffloadWorker>()
          .setInputData(workDataOf(KEY_DASHCAM_ID to dashcamId))
          .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
          .build()
      val policy = if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
      WorkManager.getInstance(context).enqueueUniqueWork("$WORK_PREFIX$dashcamId", policy, request)
    }

    fun cancel(context: Context, dashcamId: String) {
      WorkManager.getInstance(context).cancelUniqueWork("$WORK_PREFIX$dashcamId")
    }

    fun cancelLegacy(context: Context) {
      WorkManager.getInstance(context).cancelUniqueWork(LEGACY_WORK)
    }
  }
}
