package com.sidra.fox.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sidra.fox.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Schedules best-effort, inexact local reminders without requiring exact-alarm access. */
object WorkspaceReminderScheduler {
    private const val CHANNEL_ID = "sidra_workspace_reminders"

    fun schedule(context: Context, task: WorkspaceTask): Boolean {
        val triggerAt = task.dueAt ?: return false
        if (task.completed || triggerAt <= System.currentTimeMillis()) return false
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val pendingIntent = pendingIntent(context, task.id, task.title)
        return runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            true
        }.getOrDefault(false)
    }

    fun cancel(context: Context, taskId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, WorkspaceReminderReceiver::class.java).apply {
            data = android.net.Uri.Builder().scheme("sidrafox").authority("task-reminder").appendPath(taskId).build()
        }
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        alarmManager.cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(context: Context, taskId: String, title: String): PendingIntent {
        val intent = Intent(context, WorkspaceReminderReceiver::class.java).apply {
            data = android.net.Uri.Builder().scheme("sidrafox").authority("task-reminder").appendPath(taskId).build()
            putExtra("task_id", taskId)
            putExtra("task_title", title.take(180))
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    internal fun showNotification(context: Context, taskId: String, title: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "تذكيرات سيدرا", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "تنبيهات المهام التي يحدد المستخدم موعدها"
                }
            )
        }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            taskId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.sidra.fox.R.drawable.ic_stat_sidra)
            .setContentTitle("تذكير من سيدرا")
            .setContentText(title.ifBlank { "لديك مهمة حان موعدها" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(title.ifBlank { "لديك مهمة حان موعدها" }))
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(taskId.hashCode(), notification)
    }
}

class WorkspaceReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getStringExtra("task_id") ?: return
        val title = intent.getStringExtra("task_title").orEmpty()
        WorkspaceReminderScheduler.showNotification(context, id, title)
    }
}

/** Rebuilds pending reminder alarms after Android restarts the device. */
class WorkspaceReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
        ).launch {
            try {
                val app = context.applicationContext as? com.sidra.fox.SidraApplication ?: return@launch
                val remindersEnabled = app.repository.settings.first().taskRemindersEnabled
                if (!remindersEnabled) return@launch
                val tasks = app.repository.workspace.first().tasks
                tasks.asSequence()
                    .filter { !it.completed && (it.dueAt ?: 0L) > System.currentTimeMillis() }
                    .forEach { WorkspaceReminderScheduler.schedule(context.applicationContext, it) }
            } catch (_: Exception) {
                // A future app launch or a newly saved task can schedule reminders again.
            } finally {
                pending.finish()
            }
        }
    }
}
