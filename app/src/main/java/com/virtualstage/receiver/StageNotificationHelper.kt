package com.virtualstage.receiver

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.virtualstage.MainActivity
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.service.FloatingPreviewService
import com.virtualstage.ui.ResourceFormatters

object StageNotificationHelper {
    private const val CHANNEL_SAFETY = "virtualstage_safety"
    private const val CHANNEL_FLOATING = "virtualstage_floating"
    private const val CHANNEL_STAGED = "virtualstage_staged"
    private const val GROUP_STAGED = "com.virtualstage.GROUP_STAGED"
    private const val PREFS_NOTIF_STATE = "virtualstage_notif_state"
    private const val KEY_CHILD_IDS = "child_ids"
    private const val KEY_NOTIF_PERM_PROMPTED = "notif_perm_prompted"
    private const val NOTIF_ID_SAFETY = 1001
    const val NOTIF_ID_FLOATING = 1002

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasPromptedNotificationPermission(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NOTIF_STATE, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIF_PERM_PROMPTED, false)

    fun markNotificationPermissionPrompted(context: Context) {
        context.getSharedPreferences(PREFS_NOTIF_STATE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOTIF_PERM_PROMPTED, true)
            .apply()
    }

    fun openNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(fallback) }
        }
    }

    fun showSafetyAlert(context: Context, reason: String, value: Int, count: Int) {
        if (!hasNotificationPermission(context)) return

        ensureChannel(context)

        val body = when (reason) {
            "overheat" -> context.getString(R.string.safety_alert_overheat_body, value, count)
            "low_battery" -> context.getString(R.string.safety_alert_low_battery_body, value, count)
            else -> return
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_SAFETY)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(context.getString(R.string.safety_alert_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_SAFETY, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_SAFETY) != null) return
        val channel = NotificationChannel(
            CHANNEL_SAFETY,
            context.getString(R.string.safety_alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.safety_alert_channel_desc)
        }
        nm.createNotificationChannel(channel)
    }

    fun buildFloatingPreviewNotification(
        context: Context,
        appLabel: String,
        displayId: Int,
        stopPendingIntent: PendingIntent
    ): Notification {
        ensureFloatingChannel(context)
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tapPending = PendingIntent.getActivity(
            context,
            1,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_FLOATING)
            .setSmallIcon(R.drawable.ic_qs_stage)
            .setContentTitle(context.getString(R.string.floating_notif_title, appLabel))
            .setContentText(context.getString(R.string.floating_notif_text, displayId))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(tapPending)
            .addAction(0, context.getString(R.string.floating_notif_close), stopPendingIntent)
            .build()
    }

    private fun ensureFloatingChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_FLOATING) != null) return
        val channel = NotificationChannel(
            CHANNEL_FLOATING,
            context.getString(R.string.floating_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.floating_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun syncStagedNotifications(context: Context, status: DaemonStatus) {
        val tasks = status.stagedTasks
        if (tasks.isEmpty()) {
            cancelAllStagedNotifications(context)
            return
        }
        if (!hasNotificationPermission(context)) return

        ensureStagedChannel(context)
        val nm = NotificationManagerCompat.from(context)
        val prefs = context.getSharedPreferences(PREFS_NOTIF_STATE, Context.MODE_PRIVATE)
        val prevChildIds = prefs.getStringSet(KEY_CHILD_IDS, emptySet())
            ?.mapNotNull { it.toIntOrNull() }
            ?.toSet()
            ?: emptySet()

        val tapMainPending = PendingIntent.getActivity(
            context,
            10,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val mutedLabel = context.getString(R.string.badge_muted)
        val showBlackout = StageNotificationFormatter.supportsBlackoutAction(
            daemonMode = status.mode,
            hasSystemBeacon = DaemonClient.readBeacon(context) != null
        )

        if (tasks.size == 1) {
            for (oldId in prevChildIds) {
                nm.cancel(oldId)
            }
            prefs.edit().remove(KEY_CHILD_IDS).apply()

            val task = tasks[0]
            val label = resolveAppLabel(context, task.packageName)
            val iconBmp = resolveAppIconBitmap(context, task.packageName)
            val taskLine = StageNotificationFormatter.formatTaskLine(task, mutedLabel)
            val tempStr = ResourceFormatters.formatTemp(status.batteryTempC)
            val contentText = if (tempStr.isNotEmpty()) "$taskLine · $tempStr" else taskLine

            val notifBuilder = NotificationCompat.Builder(context, CHANNEL_STAGED)
                .setSmallIcon(R.drawable.ic_qs_stage)
                .setLargeIcon(iconBmp)
                .setContentTitle(context.getString(R.string.staged_notif_single_title, label))
                .setContentText(contentText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(tapMainPending)
                .addAction(0, context.getString(R.string.staged_notif_action_pip), buildPipPendingIntent(context, task, label))
            if (showBlackout) {
                notifBuilder.addAction(
                    0,
                    context.getString(R.string.staged_notif_action_blackout),
                    buildActionBroadcast(context, StageNotificationActionReceiver.ACTION_TOGGLE_BLACKOUT, 11)
                )
            } else {
                val muteLabel = context.getString(
                    if (task.metrics.muted) R.string.staged_notif_action_unmute else R.string.staged_notif_action_mute
                )
                notifBuilder.addAction(
                    0,
                    muteLabel,
                    buildActionBroadcast(
                        context,
                        StageNotificationActionReceiver.ACTION_TOGGLE_MUTE_TASK,
                        300 + (task.taskId and 0x7FFF),
                        taskId = task.taskId,
                        targetMuted = !task.metrics.muted
                    )
                )
            }
            val notif = notifBuilder
                .addAction(0, context.getString(R.string.staged_notif_action_return), buildActionBroadcast(context, StageNotificationActionReceiver.ACTION_UNSTAGE_TASK, 200 + (task.taskId and 0x7FFF), taskId = task.taskId))
                .build()

            try {
                nm.notify(StageNotificationFormatter.NOTIF_ID_STAGED_SUMMARY, notif)
            } catch (_: SecurityException) {
            }
            return
        }

        val currentChildIds = linkedSetOf<Int>()
        val inboxStyle = NotificationCompat.InboxStyle()
            .setBigContentTitle(context.getString(R.string.staged_notif_summary_title, tasks.size))

        for (task in tasks) {
            val childId = StageNotificationFormatter.childNotificationId(task.taskId)
            currentChildIds.add(childId)
            val label = resolveAppLabel(context, task.packageName)
            val iconBmp = resolveAppIconBitmap(context, task.packageName)
            val line = StageNotificationFormatter.formatTaskLine(task, mutedLabel)
            inboxStyle.addLine("$label · $line")

            val muteLabel = context.getString(
                if (task.metrics.muted) R.string.staged_notif_action_unmute else R.string.staged_notif_action_mute
            )
            val childNotif = NotificationCompat.Builder(context, CHANNEL_STAGED)
                .setSmallIcon(R.drawable.ic_qs_stage)
                .setLargeIcon(iconBmp)
                .setContentTitle(label)
                .setContentText(line)
                .setGroup(GROUP_STAGED)
                .setGroupSummary(false)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(tapMainPending)
                .addAction(0, context.getString(R.string.staged_notif_action_pip), buildPipPendingIntent(context, task, label))
                .addAction(
                    0,
                    muteLabel,
                    buildActionBroadcast(
                        context,
                        StageNotificationActionReceiver.ACTION_TOGGLE_MUTE_TASK,
                        300 + (task.taskId and 0x7FFF),
                        taskId = task.taskId,
                        targetMuted = !task.metrics.muted
                    )
                )
                .addAction(
                    0,
                    context.getString(R.string.staged_notif_action_return),
                    buildActionBroadcast(
                        context,
                        StageNotificationActionReceiver.ACTION_UNSTAGE_TASK,
                        200 + (task.taskId and 0x7FFF),
                        taskId = task.taskId
                    )
                )
                .build()

            try {
                nm.notify(childId, childNotif)
            } catch (_: SecurityException) {
            }
        }

        for (staleId in prevChildIds) {
            if (staleId !in currentChildIds) {
                nm.cancel(staleId)
            }
        }
        prefs.edit().putStringSet(KEY_CHILD_IDS, currentChildIds.map { it.toString() }.toSet()).apply()

        val agg = StageNotificationFormatter.aggregate(tasks)
        val summaryLine = StageNotificationFormatter.formatSummaryLine(agg, status.batteryTempC, status.batteryPercent)
        inboxStyle.setSummaryText(summaryLine)
        val muteAllLabel = context.getString(
            if (agg.allMuted) R.string.staged_notif_action_unmute_all else R.string.staged_notif_action_mute_all
        )

        val summaryBuilder = NotificationCompat.Builder(context, CHANNEL_STAGED)
            .setSmallIcon(R.drawable.ic_qs_stage)
            .setContentTitle(context.getString(R.string.staged_notif_summary_title, tasks.size))
            .setContentText(summaryLine)
            .setStyle(inboxStyle)
            .setGroup(GROUP_STAGED)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(tapMainPending)
        if (showBlackout) {
            summaryBuilder.addAction(
                0,
                context.getString(R.string.staged_notif_action_blackout),
                buildActionBroadcast(context, StageNotificationActionReceiver.ACTION_TOGGLE_BLACKOUT, 11)
            )
        }
        val summaryNotif = summaryBuilder
            .addAction(
                0,
                muteAllLabel,
                buildActionBroadcast(
                    context,
                    StageNotificationActionReceiver.ACTION_TOGGLE_MUTE_ALL,
                    12,
                    targetMuted = !agg.allMuted
                )
            )
            .addAction(0, context.getString(R.string.staged_notif_action_return_all), buildActionBroadcast(context, StageNotificationActionReceiver.ACTION_UNSTAGE_ALL, 13))
            .build()

        try {
            nm.notify(StageNotificationFormatter.NOTIF_ID_STAGED_SUMMARY, summaryNotif)
        } catch (_: SecurityException) {
        }
    }

    fun cancelAllStagedNotifications(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        nm.cancel(StageNotificationFormatter.NOTIF_ID_STAGED_SUMMARY)
        val prefs = context.getSharedPreferences(PREFS_NOTIF_STATE, Context.MODE_PRIVATE)
        val prevChildIds = prefs.getStringSet(KEY_CHILD_IDS, emptySet()).orEmpty()
        for (idStr in prevChildIds) {
            idStr.toIntOrNull()?.let { nm.cancel(it) }
        }
        if (prevChildIds.isNotEmpty()) {
            prefs.edit().remove(KEY_CHILD_IDS).apply()
        }
    }

    private fun buildPipPendingIntent(context: Context, task: StagedTaskInfo, label: String): PendingIntent {
        val reqCode = 500 + (task.displayId and 0x7FFF)
        return if (Settings.canDrawOverlays(context)) {
            val intent = FloatingPreviewService.buildStartIntent(
                context = context,
                taskId = task.taskId,
                displayId = task.displayId,
                packageName = task.packageName,
                appLabel = label
            )
            PendingIntent.getForegroundService(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(
                context,
                reqCode,
                permIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    private fun buildActionBroadcast(
        context: Context,
        action: String,
        requestCode: Int,
        taskId: Int = -1,
        targetMuted: Boolean = true
    ): PendingIntent {
        val intent = Intent(context, StageNotificationActionReceiver::class.java).apply {
            this.action = action
            if (taskId > 0) {
                putExtra(StageNotificationActionReceiver.EXTRA_TASK_ID, taskId)
            }
            putExtra(StageNotificationActionReceiver.EXTRA_TARGET_MUTED, targetMuted)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun resolveAppLabel(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun resolveAppIconBitmap(context: Context, pkg: String): Bitmap? = runCatching {
        val drawable: Drawable = context.packageManager.getApplicationIcon(pkg)
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        bmp
    }.getOrNull()

    private fun ensureStagedChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_STAGED) != null) return
        val channel = NotificationChannel(
            CHANNEL_STAGED,
            context.getString(R.string.staged_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.staged_notif_channel_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }
}
