package com.bennybar.luli_for_reddit.feature.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.bennybar.luli_for_reddit.IlayActivity
import com.bennybar.luli_for_reddit.R
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.feature.feed.MenuLabel
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.ui.Overlays
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

private const val REMINDER_CHANNEL_ID = "ilay_x_post_reminders"

@OptIn(ExperimentalMaterial3Api::class)
fun showReminderPickerSheet(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    val options = listOf(
        "In 1 hour" to 60L,
        "In 3 hours" to 180L,
        "Tomorrow (24 hours)" to 1440L,
        "Next week (7 days)" to 10_080L,
    )
    app.scope.launch {
        Overlays.show<Unit> { done ->
            ModalBottomSheet(onDismissRequest = { done(null) }) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
                    MenuLabel("Remind me about @${tweet.author.handle}'s post")
                    MenuGroup {
                        options.forEach { (label, mins) ->
                            item(label, Icons.Rounded.Schedule) {
                                schedulePostReminder(app.context, tweet, mins)
                                done(null)
                                nav.showSnackbar("Reminder set: $label")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun schedulePostReminder(ctx: Context, tweet: Tweet, delayMinutes: Long) {
    val data = workDataOf(
        "tweetId" to tweet.id,
        "handle" to tweet.author.handle,
        "snippet" to tweet.text.take(140),
        "permalink" to tweet.permalink,
    )
    val req = OneTimeWorkRequestBuilder<PostReminderWorker>()
        .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
        .setInputData(data)
        .addTag("reminder_${tweet.id}")
        .build()
    WorkManager.getInstance(ctx).enqueue(req)
}

class PostReminderWorker(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val tweetId = inputData.getString("tweetId") ?: return Result.failure()
        val handle = inputData.getString("handle").orEmpty()
        val snippet = inputData.getString("snippet").orEmpty().ifBlank { "Tap to open post" }
        val permalink = inputData.getString("permalink").orEmpty().ifBlank { "https://x.com/$handle/status/$tweetId" }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(REMINDER_CHANNEL_ID, "Post reminders", NotificationManager.IMPORTANCE_DEFAULT),
        )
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
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Reminder: @$handle")
            .setContentText(snippet)
            .setStyle(NotificationCompat.BigTextStyle().bigText(snippet))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(tweetId.hashCode(), notif) }
        return Result.success()
    }
}
