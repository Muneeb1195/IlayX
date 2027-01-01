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
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.state.userScopedKey
import java.util.concurrent.TimeUnit

private const val WORK_NAME = "ilay_x_inbox_poll"
private const val CHANNEL_ID = "ilay_x_notifications"
private const val LAST_NOTIF_BASE = "x_last_notified_id"
private const val LAST_DM_BASE = "x_last_notified_dm_marker"

/** Periodic WorkManager poller for X notifications & unread Direct Messages. */
object InboxNotifications {
    internal const val EMPTY_DM_SEED_MARKER = "seed:empty"
    internal const val MAX_POLL_RETRIES = 3

    internal fun shouldRetryInboxPoll(runAttemptCount: Int, isAuthError: Boolean): Boolean =
        !isAuthError && runAttemptCount < MAX_POLL_RETRIES

    /**
     * Evaluates DM inbox state against the last persisted marker.
     * Seeds [EMPTY_DM_SEED_MARKER] when an initial poll sees zero unread DMs so the first
     * genuine unread DM arriving later immediately triggers a notification.
     */
    internal fun evaluateDmNotification(
        lastMarker: String?,
        unreadConvoId: String?,
        unreadTimestampMs: Long,
    ): Pair<String, Boolean> {
        if (unreadConvoId.isNullOrBlank()) {
            return (lastMarker ?: EMPTY_DM_SEED_MARKER) to false
        }
        val marker = "$unreadConvoId:$unreadTimestampMs"
        if (marker == lastMarker) return marker to false
        if (lastMarker == null) return marker to false
        return marker to true
    }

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

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME) }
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
        val handle = app.session.handle.orEmpty()
        val lastNotifKey = userScopedKey(app.prefs, handle, LAST_NOTIF_BASE)
        val lastDmKey = userScopedKey(app.prefs, handle, LAST_DM_BASE)

        fun openInboxPendingIntent(requestCode: Int): PendingIntent {
            val openIntent = Intent(applicationContext, IlayActivity::class.java).apply {
                putExtra(InboxModule.EXTRA_OPEN_INBOX, true)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                applicationContext,
                requestCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val redactLockScreen = app.settings.value.appLock

        fun NotificationCompat.Builder.applyLockScreenPrivacy(publicTitle: String, publicText: String): NotificationCompat.Builder {
            if (!redactLockScreen) return this
            val publicVersion = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_ilay)
                .setContentTitle(publicTitle)
                .setContentText(publicText)
                .setAutoCancel(true)
                .build()
            return setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
        }

        val notifResult = runCatchingCancellable { app.repository.notifications("all") }
        notifResult.getOrNull()?.firstOrNull()?.let { newest ->
            val lastSeen = app.prefs.getString(lastNotifKey)
            if (newest.id != lastSeen) {
                app.prefs.setString(lastNotifKey, newest.id)
                if (lastSeen != null) {
                    InboxNotifications.ensureChannel(applicationContext)
                    val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_stat_ilay)
                        .setContentTitle("New activity on X")
                        .setContentText(newest.message.ifBlank { "You have new notifications" })
                        .setContentIntent(openInboxPendingIntent(101))
                        .setAutoCancel(true)
                        .applyLockScreenPrivacy("Ilay for X", "New X activity")
                        .build()
                    NotificationManagerCompat.from(applicationContext).notify(101, n)
                }
            }
        }

        val dmResult = runCatchingCancellable { app.repository.dmInbox() }
        dmResult.getOrNull()?.let { convos ->
            val unreadConvo = convos.firstOrNull { it.unread }
            val lastDm = app.prefs.getString(lastDmKey)
            val (nextMarker, shouldNotify) = InboxNotifications.evaluateDmNotification(
                lastMarker = lastDm,
                unreadConvoId = unreadConvo?.id,
                unreadTimestampMs = unreadConvo?.lastTimestampMs ?: 0L,
            )
            if (nextMarker != lastDm) {
                app.prefs.setString(lastDmKey, nextMarker)
            }
            if (shouldNotify && unreadConvo != null) {
                InboxNotifications.ensureChannel(applicationContext)
                val sender = unreadConvo.title.ifBlank { "Direct Message" }
                val preview = unreadConvo.lastMessagePreview.ifBlank { "New message" }
                val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_ilay)
                    .setContentTitle("Message from $sender")
                    .setContentText(preview)
                    .setContentIntent(openInboxPendingIntent(102))
                    .setAutoCancel(true)
                    .applyLockScreenPrivacy("Ilay for X", "New Direct Message")
                    .build()
                NotificationManagerCompat.from(applicationContext).notify(102, n)
            }
        }

        if (notifResult.isFailure && dmResult.isFailure) {
            val err = notifResult.exceptionOrNull() ?: dmResult.exceptionOrNull()
            val isAuthError = err is XApiException && (err.httpCode == 401 || err.httpCode == 403 || err.xErrorCode == 32 || err.xErrorCode == 64)
            return if (InboxNotifications.shouldRetryInboxPoll(runAttemptCount, isAuthError)) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
        return Result.success()
    }
}
