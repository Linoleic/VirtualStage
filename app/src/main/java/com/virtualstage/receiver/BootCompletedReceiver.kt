package com.virtualstage.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.StageConstants

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == StageConstants.ACTION_SAFETY_ALERT) {
            val reason = intent.getStringExtra(StageConstants.EXTRA_REASON).orEmpty()
            val value = intent.getIntExtra(StageConstants.EXTRA_VALUE, 0)
            val count = intent.getIntExtra(StageConstants.EXTRA_COUNT, 0)
            StageNotificationHelper.showSafetyAlert(context, reason, value, count)
            return
        }
        if (intent?.action == StageConstants.ACTION_STAGED_STATUS) {
            val payload = intent.getStringExtra(StageConstants.EXTRA_PAYLOAD)
            val cfg = DaemonClient.readConfig(context)
            if (!cfg.persistentStageNotification || payload.isNullOrBlank()) {
                StageNotificationHelper.cancelAllStagedNotifications(context)
                return
            }
            val status = DaemonStatus.fromJson(payload)
            StageNotificationHelper.syncStagedNotifications(context, status)
            return
        }
        val pending = goAsync()
        Thread {
            try {
                DaemonClient.ensureDaemonRunning(context)
                DaemonClient.sendBlackoutBroadcast(context, StageConstants.ACTION_PING_SYSTEM, "boot")
            } finally {
                pending.finish()
            }
        }.start()
    }
}
