package com.lnt.mobi.shield

/**
 * Pure Kotlin rule engine classifying which installed apps should be network-blackholed
 * during Game/Focus Shield vs kept on the native OS network stack (0ms bypass).
 */
data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isGame: Boolean,
    val isNoisyCategory: Boolean
)

object ShieldRuleEngine {

    private val protectedKeywords = listOf(
        "com.lnt.mobi",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.server.telecom",
        "com.android.deskclock",
        "com.google.android.deskclock",
        "inputmethod",
        "keyboard",
        "vietcombank",
        "techcombank",
        "mbbank",
        "tpb.",
        "bidv",
        "vpbank",
        "acb.",
        "momo",
        "vnpay",
        "zalopay"
    )

    private val knownGamePrefixes = listOf(
        "com.garena.game.",
        "com.tencent.ig",
        "com.pubg.",
        "com.dts.freefire",
        "com.mobile.legends",
        "com.mihoyo.",
        "com.riotgames.",
        "com.supercell.",
        "com.vng.pubgmobile",
        "com.roblox."
    )

    private val defaultNoisyPackages = setOf(
        "com.instagram.android",
        "com.facebook.katana",
        "com.facebook.orca",
        "com.facebook.lite",
        "com.zing.zalo",
        "com.locket.locket",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.shopee.vn",
        "com.beeasy.toppay",
        "com.lazada.android",
        "vn.tiki.app.tikiandroid",
        "ht.nct",
        "com.zing.mp3",
        "com.spotify.music",
        "org.telegram.messenger",
        "com.whatsapp",
        "com.viber.voip",
        "com.twitter.android",
        "com.instagram.barcelona",
        "com.reddit.frontpage",
        "com.pinterest",
        "com.lemon.lvoverseas",
        "com.transsion.magazineservice.hios"
    )

    private val defaultNoisySystemBloatPackages = setOf(
        "com.facebook.services",
        "com.facebook.appmanager",
        "com.facebook.system",
        "com.transsion.trancare",
        "com.transsion.smartpanel",
        "com.google.android.googlequicksearchbox"
    )

    fun isProtected(app: InstalledAppInfo): Boolean {
        val pkg = app.packageName.lowercase()
        if (protectedKeywords.any { pkg.contains(it) }) return true
        if (app.isGame || knownGamePrefixes.any { pkg.startsWith(it) }) return true
        return false
    }

    fun isDefaultBlocked(app: InstalledAppInfo): Boolean {
        if (isProtected(app)) return false
        val pkg = app.packageName.lowercase()
        if (pkg in defaultNoisyPackages) return true
        if (pkg in defaultNoisySystemBloatPackages) return true
        if (app.isSystemApp) return false
        return app.isNoisyCategory
    }

    /**
     * Resolves the exact list of packages routed into the blackhole TUN.
     * Everything NOT in this returned list bypasses the VPN completely at the kernel level (0ms latency).
     */
    fun resolveEffectiveBlockedPackages(
        installedApps: List<InstalledAppInfo>,
        userForcedBlocked: Set<String>,
        userWhitelisted: Set<String>,
        activePriorityPackage: String? = null
    ): List<String> {
        val blocked = LinkedHashSet<String>()

        for (app in installedApps) {
            val pkg = app.packageName
            if (pkg == activePriorityPackage) continue
            if (pkg in userWhitelisted) continue
            if (isProtected(app)) continue

            if (pkg in userForcedBlocked || isDefaultBlocked(app)) {
                blocked.add(pkg)
            }
        }

        return blocked.toList().sorted()
    }
}
