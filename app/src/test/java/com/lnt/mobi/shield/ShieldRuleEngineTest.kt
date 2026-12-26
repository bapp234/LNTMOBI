package com.lnt.mobi.shield

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldRuleEngineTest {

    private val sampleApps = listOf(
        InstalledAppInfo("com.garena.game.kgvn", "Liên Quân Mobile", false, isGame = true, isNoisyCategory = false),
        InstalledAppInfo("com.lnt.mobi.debug", "LNTMOBI", false, isGame = false, isNoisyCategory = false),
        InstalledAppInfo("com.VCB", "VCB Digibank", false, isGame = false, isNoisyCategory = false),
        InstalledAppInfo("com.vietcombank.digibank", "Vietcombank", false, isGame = false, isNoisyCategory = false),
        InstalledAppInfo("com.instagram.android", "Instagram", false, isGame = false, isNoisyCategory = true),
        InstalledAppInfo("com.facebook.katana", "Facebook", false, isGame = false, isNoisyCategory = true),
        InstalledAppInfo("com.zing.zalo", "Zalo", false, isGame = false, isNoisyCategory = true),
        InstalledAppInfo("com.locket.Locket", "Locket", false, isGame = false, isNoisyCategory = false),
        InstalledAppInfo("com.beeasy.toppay", "ShopeePay", false, isGame = false, isNoisyCategory = false),
        InstalledAppInfo("ht.nct", "NhacCuaTui", false, isGame = false, isNoisyCategory = true),
        InstalledAppInfo("com.zhiliaoapp.musically", "TikTok", false, isGame = false, isNoisyCategory = true),
        InstalledAppInfo("com.android.systemui", "System UI", true, isGame = false, isNoisyCategory = false)
    )

    @Test
    fun blocksNoisyAppsWhileNeverBlockingGamesBankingOrSystem() {
        val blocked = ShieldRuleEngine.resolveEffectiveBlockedPackages(
            installedApps = sampleApps,
            userForcedBlocked = setOf("com.garena.game.kgvn", "com.lnt.mobi.debug", "com.vietcombank.digibank"),
            userWhitelisted = emptySet()
        )

        // Games, LNTMOBI itself, Banking, and System UI MUST always bypass VPN
        assertFalse(blocked.contains("com.garena.game.kgvn"))
        assertFalse(blocked.contains("com.lnt.mobi.debug"))
        assertFalse(blocked.contains("com.vietcombank.digibank"))
        assertFalse(blocked.contains("com.android.systemui"))

        // Noisy background apps observed on real device MUST be blocked
        assertTrue(blocked.contains("com.instagram.android"))
        assertTrue(blocked.contains("com.facebook.katana"))
        assertTrue(blocked.contains("com.zing.zalo"))
        assertTrue(blocked.contains("com.locket.Locket"))
        assertTrue(blocked.contains("com.beeasy.toppay"))
        assertTrue(blocked.contains("ht.nct"))
    }

    @Test
    fun respectsUserWhitelistAndActivePriorityAppExclusion() {
        val blocked = ShieldRuleEngine.resolveEffectiveBlockedPackages(
            installedApps = sampleApps,
            userForcedBlocked = emptySet(),
            userWhitelisted = setOf("com.zing.zalo"),
            activePriorityPackage = "com.zhiliaoapp.musically"
        )

        assertFalse(blocked.contains("com.zing.zalo"))
        assertFalse(blocked.contains("com.zhiliaoapp.musically"))
        assertTrue(blocked.contains("com.instagram.android"))
        assertTrue(blocked.contains("com.facebook.katana"))
    }

    @Test
    fun blocksNoisySystemBloatServicesCaughtInMatchTelemetry() {
        val systemApps = listOf(
            InstalledAppInfo("com.facebook.services", "Meta Services", true, isGame = false, isNoisyCategory = false),
            InstalledAppInfo("com.transsion.trancare", "TranCare", true, isGame = false, isNoisyCategory = false),
            InstalledAppInfo("com.transsion.smartpanel", "Smart Panel", true, isGame = false, isNoisyCategory = false),
            InstalledAppInfo("com.android.systemui", "System UI", true, isGame = false, isNoisyCategory = false),
            InstalledAppInfo("com.google.android.gms", "Google Play Services", true, isGame = false, isNoisyCategory = false)
        )
        val blocked = ShieldRuleEngine.resolveEffectiveBlockedPackages(
            installedApps = systemApps,
            userForcedBlocked = emptySet(),
            userWhitelisted = emptySet()
        )
        assertTrue(blocked.contains("com.facebook.services"))
        assertTrue(blocked.contains("com.transsion.trancare"))
        assertTrue(blocked.contains("com.transsion.smartpanel"))
        assertFalse(blocked.contains("com.android.systemui"))
        assertFalse(blocked.contains("com.google.android.gms"))
    }
}
