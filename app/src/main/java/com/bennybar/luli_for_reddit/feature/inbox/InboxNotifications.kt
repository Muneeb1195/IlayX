package com.bennybar.luli_for_reddit.feature.inbox

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bennybar.luli_for_reddit.IlayActivity
import com.bennybar.luli_for_reddit.R
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.settings.Settings
import java.util.concurrent.TimeUnit

private const val WORK_NAME = "ilay_x_inbox_poll"
private const val CHANNEL_ID = "ilay_x_notifications"
private const val LAST_NOTIF_KEY = "x_last_notified_id"

/** Periodic WorkManager poller for X notifications & unread Direct Messages. */
object InboxNotifications {
    fun syncSchedule(context: Context, settings: Settings) {
        val wm = WorkManager.getInstance(context)
        if (!settings.inboxNotifications) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val minutes = settings.inboxPollMinutes.coerceAtLeast(15).toLong()
        val req = PeriodicWorkRequestBuilder<InboxPollWorker>(minutes, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "X Notifications & Messages", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }
}

class InboxPollWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (!app.session.isSignedIn || !app.settings.value.inboxNotifications) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }
        return try {
            val items = app.repository.notifications("all")
            val newest = items.firstOrNull() ?: return Result.success()
            val lastSeen = app.prefs.getString(LAST_NOTIF_KEY)
            if (newest.id != lastSeen) {
                app.prefs.setString(LAST_NOTIF_KEY, newest.id)
                if (lastSeen != null) {
                    InboxNotifications.ensureChannel(applicationContext)
                    val openIntent = Intent(applicationContext, IlayActivity::class.java).apply {
                        putExtra(InboxModule.EXTRA_OPEN_INBOX, true)
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    val pi = PendingIntent.getActivity(
                        applicationContext,
                        101,
                        openIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_launcher_foreground)
                        .setContentTitle("New activity on X")
                        .setContentText(newest.message.ifBlank { "You have new notifications" })
                        .setContentIntent(pi)
                        .setAutoCancel(true)
                        .build()
                    NotificationManagerCompat.from(applicationContext).notify(101, n)
                }
            }
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}
