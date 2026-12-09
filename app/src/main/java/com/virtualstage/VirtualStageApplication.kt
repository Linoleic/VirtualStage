package com.virtualstage

import android.app.Application
import com.virtualstage.daemon.DaemonClient

class VirtualStageApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DaemonClient.init(this)
    }
}
