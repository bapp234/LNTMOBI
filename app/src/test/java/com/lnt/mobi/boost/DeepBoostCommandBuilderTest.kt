package com.lnt.mobi.boost

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepBoostCommandBuilderTest {

    @Test
    fun buildsValidGameDownscaleAndResetCommands() {
        val cmds = DeepBoostCommandBuilder.buildGameDownscaleCommands("com.garena.game.kgvn", "0.75")
        assertEquals(2, cmds.size)
        assertArrayEquals(
            arrayOf("cmd", "game", "set", "--mode", "2", "--downscale", "0.75", "com.garena.game.kgvn"),
            cmds[0]
        )
        assertArrayEquals(
            arrayOf("cmd", "game", "mode", "performance", "com.garena.game.kgvn"),
            cmds[1]
        )
        assertTrue(cmds.all { DeepBoostCommandBuilder.isAllowedCommand(it) })

        val reset = DeepBoostCommandBuilder.buildGameResetCommand("com.garena.game.kgvn")
        assertArrayEquals(arrayOf("cmd", "game", "reset", "com.garena.game.kgvn"), reset)
        assertTrue(DeepBoostCommandBuilder.isAllowedCommand(reset))
    }

    @Test
    fun rejectsShellInjectionAndDisallowedCommands() {
        assertFalse(DeepBoostCommandBuilder.isValidPackageName("com.foo; rm -rf /"))
        assertFalse(DeepBoostCommandBuilder.isValidPackageName("singleword"))
        assertFalse(DeepBoostCommandBuilder.isAllowedCommand(arrayOf("cmd", "package", "compile", "-m", "speed", "com.ss.android.ugc.trill")))
        assertFalse(DeepBoostCommandBuilder.isAllowedCommand(arrayOf("rm", "-rf", "/data")))
    }

    @Test
    fun buildsStandbyRestrictedAndRestoreCommandsSafely() {
        val cmds = DeepBoostCommandBuilder.buildStandbyRestrictedCommands(
            listOf("com.instagram.android", "bad;pkg", "com.zing.zalo")
        )
        assertEquals(6, cmds.size)
        assertArrayEquals(arrayOf("am", "set-standby-bucket", "com.instagram.android", "restricted"), cmds[0])
        assertArrayEquals(arrayOf("cmd", "appops", "set", "com.instagram.android", "RUN_ANY_IN_BACKGROUND", "ignore"), cmds[1])
        assertArrayEquals(arrayOf("am", "force-stop", "com.instagram.android"), cmds[2])
        assertTrue(cmds.all { DeepBoostCommandBuilder.isAllowedCommand(it) })

        val restore = DeepBoostCommandBuilder.buildStandbyRestoreCommands(listOf("com.instagram.android"))
        assertEquals(2, restore.size)
        assertArrayEquals(arrayOf("am", "set-standby-bucket", "com.instagram.android", "active"), restore[0])
        assertArrayEquals(arrayOf("cmd", "appops", "set", "com.instagram.android", "RUN_ANY_IN_BACKGROUND", "allow"), restore[1])
        assertTrue(restore.all { DeepBoostCommandBuilder.isAllowedCommand(it) })
    }

    @Test
    fun buildsCoolDownscaleAndPreGameBoostSafely() {
        val cool = DeepBoostCommandBuilder.buildCoolDownscaleCommands("com.garena.game.kgvn", "0.75")
        assertEquals(2, cool.size)
        assertArrayEquals(
            arrayOf("cmd", "game", "set", "--mode", "3", "--downscale", "0.75", "com.garena.game.kgvn"),
            cool[0]
        )
        assertArrayEquals(
            arrayOf("cmd", "game", "mode", "battery", "com.garena.game.kgvn"),
            cool[1]
        )
        assertTrue(cool.all { DeepBoostCommandBuilder.isAllowedCommand(it) })

        val preGame = DeepBoostCommandBuilder.buildPreGameCoolBoostCommands(
            gamePackage = "com.garena.game.kgvn",
            scale = "0.75",
            backgroundPackages = listOf("com.garena.game.kgvn", "com.facebook.services")
        )
        // 2 cool commands + 3 standby commands for facebook.services (kgvn excluded!) + 1 am kill-all
        assertEquals(6, preGame.size)
        assertArrayEquals(arrayOf("am", "kill-all"), preGame.last())
        assertFalse(preGame.any { it.contentEquals(arrayOf("am", "force-stop", "com.garena.game.kgvn")) })
        assertTrue(preGame.all { DeepBoostCommandBuilder.isAllowedCommand(it) })
        assertFalse(DeepBoostCommandBuilder.isAllowedCommand(arrayOf("am", "broadcast")))
    }
}
