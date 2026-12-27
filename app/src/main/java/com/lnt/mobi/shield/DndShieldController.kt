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
        val existingPolicy = runCatching { nm.notificationPolicy }.getOrNull()

        // Preserve original system DND filter & policy only if not already snapshotted by an active session
        ShieldStateStore.update(context) { state ->
            if (state.savedDndFilter == null) {
                state.copy(
                    savedDndFilter = current,
                    savedDndCategories = existingPolicy?.priorityCategories,
                    savedDndVisualEffects = existingPolicy?.suppressedVisualEffects
                )
            } else {
                state
            }
        }

        return runCatching {
            // Explicitly allow Media & Alarms audio so games NEVER get muted or have volume locked by OEM DND (e.g. TECNO HiOS),
            // while still suppressing visual heads-up popups (SUPPRESSED_EFFECT_PEEK).
            val baseCategories = existingPolicy?.priorityCategories ?: 0
            val gameSafeCategories = baseCategories or
                NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA or
                NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS
            val baseVisualEffects = existingPolicy?.suppressedVisualEffects ?: 0
            val gameSafeVisualEffects = baseVisualEffects or
                NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK

            val gameSafePolicy = NotificationManager.Policy(
                gameSafeCategories,
                existingPolicy?.priorityCallSenders ?: NotificationManager.Policy.PRIORITY_SENDERS_STARRED,
                existingPolicy?.priorityMessageSenders ?: NotificationManager.Policy.PRIORITY_SENDERS_STARRED,
                gameSafeVisualEffects
            )
            nm.setNotificationPolicy(gameSafePolicy)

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
                val existingPolicy = nm.notificationPolicy
                if (state.savedDndCategories != null && state.savedDndVisualEffects != null) {
                    val restoredPolicy = NotificationManager.Policy(
                        state.savedDndCategories,
                        existingPolicy?.priorityCallSenders ?: NotificationManager.Policy.PRIORITY_SENDERS_STARRED,
                        existingPolicy?.priorityMessageSenders ?: NotificationManager.Policy.PRIORITY_SENDERS_STARRED,
                        state.savedDndVisualEffects
                    )
                    nm.setNotificationPolicy(restoredPolicy)
                }
                nm.setInterruptionFilter(savedFilter)
            }
        }

        ShieldStateStore.update(context) {
            it.copy(
                savedDndFilter = null,
                savedDndCategories = null,
                savedDndVisualEffects = null
            )
        }
    }
}
