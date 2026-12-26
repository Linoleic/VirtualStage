package com.virtualstage.service

import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import java.util.concurrent.Executors

class QuickStageTileService : TileService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        syncTileFromBeacon()
        syncTileFromStatus()
    }

    override fun onClick() {
        super.onClick()
        worker.execute {
            DaemonClient.init(this)
            var status = DaemonClient.queryStatus()
            if (!status.connected && DaemonClient.ensureDaemonRunning(this)) {
                status = DaemonClient.queryStatus()
            }
            val currentlyStaged = resolveTileStagedCount(
                daemonConnected = status.connected,
                daemonStagedCount = status.stagedTasks.size,
                beaconStagedCount = DaemonClient.readBeacon(this)?.stagedCount ?: 0
            ) > 0
            if (currentlyStaged) {
                DaemonClient.sendCommand("UNSTAGE_ALL")
            } else if (status.connected) {
                DaemonClient.sendCommand("STAGE_TOP")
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
            DaemonClient.init(this)
            val status = DaemonClient.queryStatus()
            val count = resolveTileStagedCount(
                daemonConnected = status.connected,
                daemonStagedCount = status.stagedTasks.size,
                beaconStagedCount = DaemonClient.readBeacon(this)?.stagedCount ?: 0
            )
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

    companion object {
        internal fun resolveTileStagedCount(
            daemonConnected: Boolean,
            daemonStagedCount: Int,
            beaconStagedCount: Int
        ): Int = if (daemonConnected) daemonStagedCount else beaconStagedCount
    }
}
