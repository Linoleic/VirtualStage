package com.virtualstage.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.daemon.ShizukuBridge
import com.virtualstage.model.BackendMode
import com.virtualstage.model.StageConstants

class StageTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (DaemonClient.readBeacon(this) == null) {
            syncTile()
            return
        }
        DaemonClient.sendBlackoutBroadcast(this, StageConstants.ACTION_BLACKOUT_TOGGLE, "qs_tile")
        qsTile?.let { tile ->
            val nextActive = tile.state != Tile.STATE_ACTIVE
            tile.state = if (nextActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.subtitle = if (nextActive) {
                getString(R.string.tile_state_blackout_on)
            } else {
                getString(R.string.tile_state_ready)
            }
            tile.updateTile()
        }
    }

    private fun syncTile() {
        val beacon = DaemonClient.readBeacon(this)
        val isLiteMode = beacon == null && (
            DaemonClient.readConfig(this).backendMode == BackendMode.SHIZUKU ||
                ShizukuBridge.isBound()
            )
        val active = beacon?.blackoutActive == true
        val stagedCount = beacon?.stagedCount ?: 0
        qsTile?.let { tile ->
            if (isLiteMode) {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.subtitle = getString(R.string.tile_state_requires_full_mode)
            } else {
                tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                tile.subtitle = when {
                    active -> getString(R.string.tile_state_blackout_on)
                    stagedCount > 0 -> getString(R.string.tile_state_staged_count, stagedCount)
                    else -> getString(R.string.tile_state_ready)
                }
            }
            tile.updateTile()
        }
    }
}
