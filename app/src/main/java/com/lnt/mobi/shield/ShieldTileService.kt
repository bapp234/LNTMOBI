package com.lnt.mobi.shield

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/**
 * 1-tap Quick Settings Tile for toggling Shield mid-match without leaving the game.
 */
class ShieldTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        StaleSessionReconciler.reconcile(this)
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        StaleSessionReconciler.reconcile(this)
        val state = ShieldStateStore.load(this)
        if (state.shieldActive) {
            startService(NetworkShieldVpnService.stopIntent(this))
            updateTile(active = false, paused = false, blockedCount = 0)
            return
        }

        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            ContextCompat.startForegroundService(this, NetworkShieldVpnService.startIntent(this))
            updateTile(active = true, paused = false, blockedCount = state.blockedCount)
        } else {
            // One-time OS VPN consent required — launch lightweight transparent trampoline
            val trampoline = Intent(this, ShieldTrampolineActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    301,
                    trampoline,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(trampoline)
            }
        }
    }

    private fun syncTileUi() {
        val state = ShieldStateStore.load(this)
        val paused = state.pausedUntilMs > System.currentTimeMillis()
        updateTile(state.shieldActive, paused, state.blockedCount)
    }

    private fun updateTile(active: Boolean, paused: Boolean, blockedCount: Int) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "LNTMOBI Shield"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !active -> "Đang tắt"
                paused -> "Tạm mở mạng"
                blockedCount > 0 -> "Chặn $blockedCount app"
                else -> "Đang bật"
            }
        }
        tile.updateTile()
    }
}
