package com.phantomstage.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.phantomstage.R
import com.phantomstage.daemon.DaemonClient
import com.phantomstage.model.StageConstants

class StageTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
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
        val active = beacon?.blackoutActive == true
        val stagedCount = beacon?.stagedCount ?: 0
        qsTile?.let { tile ->
            tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.subtitle = when {
                active -> getString(R.string.tile_state_blackout_on)
                stagedCount > 0 -> getString(R.string.tile_state_staged_count, stagedCount)
                else -> getString(R.string.tile_state_ready)
            }
            tile.updateTile()
        }
    }
}
