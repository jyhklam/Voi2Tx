package com.jyhklam.voi2tx.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.Voi2TxApp
import com.jyhklam.voi2tx.data.FiredReminder
import com.jyhklam.voi2tx.data.ReminderScheduler
import com.jyhklam.voi2tx.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Native alarms for reminders (Architecture §5). Exact when Android allows it; otherwise a
 * clearly labelled inexact fallback that Android may delay by some minutes.
 */
class AlarmReminderScheduler(private val context: Context) : ReminderScheduler {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    override fun schedule(reminderId: String, version: Int, atMillis: Long) {
        val pending = alarmIntent(reminderId, version)
        if (canScheduleExact()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
        }
    }

    override fun cancel(reminderId: String) {
        alarms.cancel(alarmIntent(reminderId, 0))
    }

    /** One PendingIntent per reminder (same request code and data), so a reschedule replaces the old alarm. */
    private fun alarmIntent(reminderId: String, version: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        reminderId.hashCode(),
        Intent(context, ReminderAlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .setData(android.net.Uri.parse("voi2tx://reminder/$reminderId"))
            .putExtra(EXTRA_ID, reminderId)
            .putExtra(EXTRA_VERSION, version),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ACTION_FIRE = "com.jyhklam.voi2tx.action.REMINDER_FIRE"
        const val EXTRA_ID = "reminderId"
        const val EXTRA_VERSION = "version"
    }
}

/** Notification channel and posting. Notifications never contain more than the reminder's own title. */
object ReminderNotifications {
    const val CHANNEL = "reminders"
    private const val SUMMARY_ID = 42_000
    const val ACTION_DONE = "com.jyhklam.voi2tx.action.REMINDER_DONE"
    const val ACTION_SNOOZE = "com.jyhklam.voi2tx.action.REMINDER_SNOOZE"
    const val EXTRA_MINUTES = "minutes"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.notif_channel_reminders), NotificationManager.IMPORTANCE_HIGH),
            )
        }
    }

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun show(context: Context, fired: FiredReminder) {
        if (!canPost(context)) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, fired.reminderId.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_ENTRY, fired.entryId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentTitle(fired.title)
            .setContentText(context.getString(if (fired.isTask) R.string.notif_task_due else R.string.notif_reminder))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_check, context.getString(R.string.mark_done), action(context, fired.reminderId, ACTION_DONE, 0))
            .addAction(R.drawable.ic_history, context.getString(R.string.snooze_10), action(context, fired.reminderId, ACTION_SNOOZE, 10))
            .addAction(R.drawable.ic_history, context.getString(R.string.snooze_60), action(context, fired.reminderId, ACTION_SNOOZE, 60))
            .build()
        post(context, notificationId(fired.reminderId), notification)
    }

    /** One summary instead of a flood of old notifications after the phone was off (Architecture §5). */
    fun showMissed(context: Context, count: Int) {
        if (count <= 0 || !canPost(context)) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, SUMMARY_ID,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_TASKS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentTitle(context.resources.getQuantityString(R.plurals.missed_reminders, count, count))
            .setContentText(context.getString(R.string.missed_reminders_body))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        post(context, SUMMARY_ID, notification)
    }

    fun cancel(context: Context, reminderId: String) = NotificationManagerCompat.from(context).cancel(notificationId(reminderId))

    private fun post(context: Context, id: Int, notification: android.app.Notification) {
        if (!canPost(context)) return
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // Permission withdrawn between the check and the post: the reminder still shows in the app.
        }
    }

    private fun notificationId(reminderId: String) = reminderId.hashCode()

    private fun action(context: Context, reminderId: String, action: String, minutes: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        (reminderId + action + minutes).hashCode(),
        Intent(context, ReminderActionReceiver::class.java).setAction(action)
            .putExtra(AlarmReminderScheduler.EXTRA_ID, reminderId).putExtra(EXTRA_MINUTES, minutes),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Runs [block] off the main thread while keeping the broadcast alive until it finishes. */
private fun BroadcastReceiver.work(block: suspend () -> Unit) {
    val pending = goAsync()
    receiverScope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmReminderScheduler.ACTION_FIRE) return
        val id = intent.getStringExtra(AlarmReminderScheduler.EXTRA_ID) ?: return
        val version = intent.getIntExtra(AlarmReminderScheduler.EXTRA_VERSION, -1)
        val tasks = (context.applicationContext as Voi2TxApp).container.tasks
        work { tasks.onAlarm(id, version)?.let { ReminderNotifications.show(context, it) } }
    }
}

class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(AlarmReminderScheduler.EXTRA_ID) ?: return
        val container = (context.applicationContext as Voi2TxApp).container
        ReminderNotifications.cancel(context, id)
        when (intent.action) {
            ReminderNotifications.ACTION_DONE -> work {
                val entryId = container.tasks.reminderEntry(id)
                if (entryId != null && container.tasks.isOpenTask(entryId)) container.tasks.completeTask(entryId)
                container.tasks.acknowledge(id, done = true)
            }
            ReminderNotifications.ACTION_SNOOZE -> work {
                container.tasks.snooze(id, intent.getIntExtra(ReminderNotifications.EXTRA_MINUTES, 10).coerceIn(1, 24 * 60))
            }
        }
    }
}

/** Puts every alarm back after a reboot, app update, clock or time zone change, or exact-alarm permission change. */
class ReminderRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val handled = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            // AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED (API 31); never sent on older versions.
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
        if (intent.action !in handled) return
        val tasks = (context.applicationContext as Voi2TxApp).container.tasks
        work { ReminderNotifications.showMissed(context, tasks.reconcile()) }
    }
}
