package com.lnt.mobi.shield

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.service.quicksettings.TileService

/**
 * Self-healing reconciler that detects when an aggressive OEM ROM violently killed
 * the :shield process (SIGKILL / force-stop) without running onDestroy().
 *
 * When detected, immediately rolls back any stuck DND (zen_mode) snapshot and resets
 * persisted shield state so UI and Quick Settings Tile stay truthful.
 */
object StaleSessionReconciler {

    fun isSessionStale(
        state: ShieldPersistedState,
        hasActiveVpn: Boolean,
        nowMs: Long
    ): Boolean {
        if (!state.shieldActive) return false
        val isPaused = state.pausedUntilMs > nowMs
        if (isPaused) return false
        // If shield claims active with blocked VPN apps, yet kernel has no VPN transport -> killed by OEM
        return state.blockedCount > 0 && !hasActiveVpn
    }

    fun reconcile(context: Context): Boolean {
        val state = ShieldStateStore.load(context)
        val hasVpn = hasActiveVpnTransport(context)
        if (!isSessionStale(state, hasVpn, System.currentTimeMillis())) {
            return false
        }

        DndShieldController.rollback(context)
        ShieldStateStore.update(context) {
            it.copy(shieldActive = false, pausedUntilMs = 0L, blockedCount = 0)
        }
        runCatching {
            TileService.requestListeningState(
                context,
                ComponentName(context, ShieldTileService::class.java)
            )
        }
        return true
    }

    private fun hasActiveVpnTransport(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { network ->
                cm.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)
    }
}
