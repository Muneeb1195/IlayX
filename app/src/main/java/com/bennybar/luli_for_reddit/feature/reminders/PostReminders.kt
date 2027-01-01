package com.bennybar.luli_for_reddit.feature.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.bennybar.luli_for_reddit.IlayActivity
import com.bennybar.luli_for_reddit.R
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.feature.feed.MenuLabel
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.ui.Overlays
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

private const val REMINDER_CHANNEL_ID = "ilay_x_post_reminders"

internal fun reminderWorkName(tweetId: String): String = "reminder_${tweetId.trim()}"

internal fun buildReminderNotificationTitle(handle: String): String {
    val clean = handle.trim().removePrefix("@")
    return if (clean.isNotBlank()) "Reminder: @$clean" else "Post reminder"
}

internal fun resolveSafeReminderPermalink(rawPermalink: String?, handle: String, tweetId: String): String {
    val candidate = rawPermalink?.trim().orEmpty()
    if (candidate.isNotBlank() && XDeepLinks.isSafeExternalUrl(candidate)) {
        val host = runCatching { java.net.URI(candidate).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host == "x.com" || host == "www.x.com" || host == "twitter.com" || host == "www.twitter.com" || host == "mobile.twitter.com") {
            return candidate
        }
    }
    val cleanHandle = handle.trim().removePrefix("@").ifBlank { "i" }
    return "${XConstants.BASE_URL}/$cleanHandle/status/${tweetId.trim()}"
}

@OptIn(ExperimentalMaterial3Api::class)
fun showReminderPickerSheet(tweet: Tweet) {
    if (app.navigatorOrNull == null) return
    val options = listOf(
        "In 1 hour" to 60L,
        "In 3 hours" to 180L,
        "Tomorrow (24 hours)" to 1440L,
        "Next week (7 days)" to 10_080L,
    )
    app.scope.launch {
        Overlays.show<Unit> { done ->
            val ctx = LocalContext.current
            var pendingOption by remember { mutableStateOf<Pair<String, Long>?>(null) }
            val notifPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                val chosen = pendingOption
                pendingOption = null
                if (chosen != null) {
                    if (granted) {
                        schedulePostReminder(app.context, tweet, chosen.second)
                        done(null)
                        app.navigatorOrNull?.showSnackbar("Reminder set: ${chosen.first}")
                    } else {
                        app.navigatorOrNull?.showSnackbar("Enable notifications to receive post reminders")
                    }
                }
            }
            ModalBottomSheet(onDismissRequest = { done(null) }) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
                    MenuLabel("Remind me about @${tweet.author.handle}'s post")
                    MenuGroup {
                        options.forEach { (label, mins) ->
                            item(label, Icons.Rounded.Schedule) {
                                val needsPermission = Build.VERSION.SDK_INT >= 33 &&
                                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                if (needsPermission) {
                                    pendingOption = label to mins
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    schedulePostReminder(app.context, tweet, mins)
                                    done(null)
                                    app.navigatorOrNull?.showSnackbar("Reminder set: $label")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun schedulePostReminder(ctx: Context, tweet: Tweet, delayMinutes: Long) {
    val safePermalink = resolveSafeReminderPermalink(tweet.permalink, tweet.author.handle, tweet.id)
    val data = workDataOf(
        "tweetId" to tweet.id,
        "handle" to tweet.author.handle,
        "snippet" to tweet.text.take(140),
        "permalink" to safePermalink,
    )
    val uniqueName = reminderWorkName(tweet.id)
    val req = OneTimeWorkRequestBuilder<PostReminderWorker>()
        .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
        .setInputData(data)
        .addTag(uniqueName)
        .build()
    WorkManager.getInstance(ctx).enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, req)
}

class PostReminderWorker(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }
        val tweetId = inputData.getString("tweetId")?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val handle = inputData.getString("handle").orEmpty()
        val snippet = inputData.getString("snippet").orEmpty().ifBlank { "Tap to open post" }
        val permalink = resolveSafeReminderPermalink(inputData.getString("permalink"), handle, tweetId)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return Result.success()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(REMINDER_CHANNEL_ID, "Post reminders", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val openIntent = Intent(context, IlayActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = android.net.Uri.parse(permalink)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            tweetId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, REMINDER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ilay)
            .setContentTitle(buildReminderNotificationTitle(handle))
            .setContentText(snippet)
            .setStyle(NotificationCompat.BigTextStyle().bigText(snippet))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(tweetId.hashCode(), notif) }
        return Result.success()
    }
}
