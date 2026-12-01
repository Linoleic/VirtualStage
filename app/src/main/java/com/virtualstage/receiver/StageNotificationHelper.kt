package com.virtualstage.receiver

import android.Manifest
import android.app.Notification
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
import com.virtualstage.MainActivity
import com.virtualstage.R

object StageNotificationHelper {
    private const val CHANNEL_SAFETY = "virtualstage_safety"
    private const val CHANNEL_FLOATING = "virtualstage_floating"
    private const val NOTIF_ID_SAFETY = 1001
    const val NOTIF_ID_FLOATING = 1002

    fun showSafetyAlert(context: Context, reason: String, value: Int, count: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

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
}
