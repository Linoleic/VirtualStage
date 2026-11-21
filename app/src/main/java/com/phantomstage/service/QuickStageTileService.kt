package com.phantomstage.service

import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.phantomstage.R
import com.phantomstage.daemon.DaemonClient
import java.util.concurrent.Executors

class QuickStageTileService : TileService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        syncTileFromBeacon()
    }

    override fun onClick() {
        super.onClick()
        val currentlyStaged = (DaemonClient.readBeacon(this)?.stagedCount ?: 0) > 0
        worker.execute {
            if (currentlyStaged) {
                DaemonClient.sendCommand("UNSTAGE_ALL")
            } else {
                if (DaemonClient.ensureDaemonRunning(this)) {
                    DaemonClient.sendCommand("STAGE_TOP")
                }
            }
            mainHandler.postDelayed({ syncTileFromStatus() }, 250L)
        }
    }

    private fun syncTileFromBeacon() {
        val stagedCount = DaemonClient.readBeacon(this)?.stagedCount ?: 0
        applyTileState(stagedCount)
    }

    private fun syncTileFromStatus() {
        worker.execute {
            val status = DaemonClient.queryStatus()
            val count = if (status.connected) {
                status.stagedTasks.size
            } else {
                DaemonClient.readBeacon(this)?.stagedCount ?: 0
            }
            mainHandler.post { applyTileState(count) }
        }
    }

    private fun applyTileState(stagedCount: Int) {
        qsTile?.let { tile ->
            if (stagedCount > 0) {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = getString(R.string.tile_stage_tap_unstage, stagedCount)
            } else {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = getString(R.string.tile_stage_tap_stage)
            }
            tile.updateTile()
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
