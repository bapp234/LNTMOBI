package com.lnt.mobi.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ShieldStateStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun savesAndReloadsStateAtomicallyAcrossProcesses() {
        val file = File(tempFolder.root, "shield_state.kv")
        val initial = ShieldPersistedState(
            shieldActive = true,
            pausedUntilMs = 123456789L,
            blockedCount = 8,
            savedDndFilter = 1,
            userForcedBlocked = setOf("com.example.a", "com.example.b"),
            userWhitelisted = setOf("com.zing.zalo")
        )

        ShieldStateStore.saveToFile(file, initial)
        val loaded = ShieldStateStore.loadFromFile(file)

        assertTrue(loaded.shieldActive)
        assertEquals(123456789L, loaded.pausedUntilMs)
        assertEquals(8, loaded.blockedCount)
        assertEquals(1, loaded.savedDndFilter)
        assertEquals(setOf("com.example.a", "com.example.b"), loaded.userForcedBlocked)
        assertEquals(setOf("com.zing.zalo"), loaded.userWhitelisted)
    }

    @Test
    fun returnsCleanDefaultWhenFileDoesNotExist() {
        val missing = File(tempFolder.root, "does_not_exist.kv")
        val loaded = ShieldStateStore.loadFromFile(missing)

        assertFalse(loaded.shieldActive)
        assertEquals(0, loaded.blockedCount)
        assertNull(loaded.savedDndFilter)
        assertTrue(loaded.userForcedBlocked.isEmpty())
    }
}
