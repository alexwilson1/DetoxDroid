package com.flx_apps.digitaldetox.system_integration

import android.annotation.SuppressLint
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.flx_apps.digitaldetox.rules.ColorAllowance
import com.flx_apps.digitaldetox.ui.screens.color_allowance.AskForColorActivity

/** The quick settings tile that asks for color in the gray app in front, and ends it again. */
class ColorTileService : TileService() {
    override fun onClick() {
        super.onClick()
        if (ColorAllowance.isOn) {
            ColorAllowance.endByUser()
            updateTile()
            return
        }
        val refusal = AskForColorActivity.refusal(this)
        if (refusal != null) {
            Toast.makeText(this, refusal, Toast.LENGTH_SHORT).show()
            return
        }
        unlockAndRun { ask() }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun ask() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(AskForColorActivity.pendingIntent(this))
        } else {
            startActivityAndCollapse(AskForColorActivity.intent(this))
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    private fun updateTile() {
        // qsTile is null outside the listening window
        val tile = qsTile ?: return
        val left = ColorAllowance.target()?.let { ColorAllowance.leftMs(it) } ?: 0L
        tile.state = when {
            ColorAllowance.isOn -> Tile.STATE_ACTIVE
            DetoxDroidAccessibilityService.instance == null -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (left > 0L) ColorAllowance.leftText(this, left) else null
        }
        tile.updateTile()
    }
}
