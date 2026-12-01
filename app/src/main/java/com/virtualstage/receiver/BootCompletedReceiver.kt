package com.virtualstage.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.virtualstage.daemon.DaemonClient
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
