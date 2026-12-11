package com.lnt.mobi.shield

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleSessionReconcilerTest {

    @Test
    fun detectsStaleSessionAfterViolentOemKill() {
        val state = ShieldPersistedState(
            shieldActive = true,
            pausedUntilMs = 0L,
            blockedCount = 12,
            savedDndFilter = 1
        )
        assertTrue(StaleSessionReconciler.isSessionStale(state, hasActiveVpn = false, nowMs = 10_000L))
    }

    @Test
    fun doesNotFlagActiveVpnOrPausedSessionAsStale() {
        val activeVpn = ShieldPersistedState(shieldActive = true, pausedUntilMs = 0L, blockedCount = 12)
        assertFalse(StaleSessionReconciler.isSessionStale(activeVpn, hasActiveVpn = true, nowMs = 10_000L))

        val pausedSession = ShieldPersistedState(shieldActive = true, pausedUntilMs = 130_000L, blockedCount = 12)
        assertFalse(StaleSessionReconciler.isSessionStale(pausedSession, hasActiveVpn = false, nowMs = 10_000L))

        val inactive = ShieldPersistedState(shieldActive = false, pausedUntilMs = 0L, blockedCount = 0)
        assertFalse(StaleSessionReconciler.isSessionStale(inactive, hasActiveVpn = false, nowMs = 10_000L))
    }
}
