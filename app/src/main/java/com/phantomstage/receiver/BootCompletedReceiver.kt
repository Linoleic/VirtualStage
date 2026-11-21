package com.phantomstage.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.phantomstage.daemon.DaemonClient
import com.phantomstage.model.StageConstants

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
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
