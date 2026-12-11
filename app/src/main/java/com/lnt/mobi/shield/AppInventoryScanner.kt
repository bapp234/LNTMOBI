package com.lnt.mobi.shield

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

object AppInventoryScanner {

    fun scanInstalledApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val packages = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val result = ArrayList<InstalledAppInfo>(packages.size)
        for (appInfo in packages) {
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

            val isGame = appInfo.category == ApplicationInfo.CATEGORY_GAME
            val isNoisyCategory = appInfo.category == ApplicationInfo.CATEGORY_SOCIAL ||
                appInfo.category == ApplicationInfo.CATEGORY_NEWS ||
                appInfo.category == ApplicationInfo.CATEGORY_AUDIO

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(appInfo.packageName)

            result.add(
                InstalledAppInfo(
                    packageName = appInfo.packageName,
                    label = label,
                    isSystemApp = isSystem,
                    isGame = isGame,
                    isNoisyCategory = isNoisyCategory
                )
            )
        }
        return result.sortedBy { it.label.lowercase() }
    }
}
