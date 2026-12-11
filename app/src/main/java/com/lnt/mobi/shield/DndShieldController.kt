package com.lnt.mobi.shield

import android.app.NotificationManager
import android.content.Context

/**
 * Suppresses notification heads-up popups and chimes (which spike SurfaceFlinger & AudioServer)
 * using Android Do Not Disturb Priority mode, with atomic snapshot & rollback.
 */
object DndShieldController {

    fun hasPermission(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.isNotificationPolicyAccessGranted
    }

    fun apply(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return false

        val current = nm.currentInterruptionFilter
        // Preserve original system DND state only if not already snapshotted by an active session
        ShieldStateStore.update(context) { state ->
            if (state.savedDndFilter == null) state.copy(savedDndFilter = current) else state
        }

        return runCatching {
            if (current != NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            }
            true
        }.getOrDefault(false)
    }

    fun rollback(context: Context) {
        val state = ShieldStateStore.load(context)
        val savedFilter = state.savedDndFilter ?: return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted) {
            runCatching {
                nm.setInterruptionFilter(savedFilter)
            }
        }

        ShieldStateStore.update(context) { it.copy(savedDndFilter = null) }
    }
}
