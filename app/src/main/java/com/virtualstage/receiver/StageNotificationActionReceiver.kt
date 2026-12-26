package com.virtualstage.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.virtualstage.daemon.DaemonClient

class StageNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val taskId = intent.getIntExtra(EXTRA_TASK_ID, -1)
        val targetMuted = intent.getBooleanExtra(EXTRA_TARGET_MUTED, true)
        val pending = goAsync()
        Thread {
            try {
                DaemonClient.init(context)
                if (action != ACTION_TOGGLE_BLACKOUT && !DaemonClient.queryStatus().connected) {
                    DaemonClient.ensureDaemonRunning(context)
                }
                when (action) {
                    ACTION_TOGGLE_BLACKOUT -> {
                        if (DaemonClient.readBeacon(context) != null) {
                            DaemonClient.sendCommand("BLACKOUT toggle")
                        }
                    }
                    ACTION_UNSTAGE_ALL -> {
                        DaemonClient.sendCommand("UNSTAGE_ALL")
                        StageNotificationHelper.cancelAllStagedNotifications(context)
                        return@Thread
                    }
                    ACTION_UNSTAGE_TASK -> {
                        if (taskId > 0) {
                            DaemonClient.sendCommand("UNSTAGE $taskId")
                        }
                    }
                    ACTION_TOGGLE_MUTE_TASK -> {
                        if (taskId > 0) {
                            DaemonClient.setTaskMuted(taskId, targetMuted)
                        }
                    }
                    ACTION_TOGGLE_MUTE_ALL -> {
                        val current = DaemonClient.queryStatus()
                        if (current.connected) {
                            for (task in current.stagedTasks) {
                                DaemonClient.setTaskMuted(task.taskId, targetMuted)
                            }
                        }
                    }
                }
                val cfg = DaemonClient.readConfig(context)
                if (!cfg.persistentStageNotification) {
                    StageNotificationHelper.cancelAllStagedNotifications(context)
                } else {
                    val updated = DaemonClient.queryStatus()
                    if (updated.connected) {
                        StageNotificationHelper.syncStagedNotifications(context, updated)
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_TOGGLE_BLACKOUT = "com.virtualstage.NOTIF_TOGGLE_BLACKOUT"
        const val ACTION_UNSTAGE_ALL = "com.virtualstage.NOTIF_UNSTAGE_ALL"
        const val ACTION_UNSTAGE_TASK = "com.virtualstage.NOTIF_UNSTAGE_TASK"
        const val ACTION_TOGGLE_MUTE_TASK = "com.virtualstage.NOTIF_TOGGLE_MUTE_TASK"
        const val ACTION_TOGGLE_MUTE_ALL = "com.virtualstage.NOTIF_TOGGLE_MUTE_ALL"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_TARGET_MUTED = "target_muted"
    }
}
