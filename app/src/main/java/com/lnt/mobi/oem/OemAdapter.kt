package com.lnt.mobi.oem

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import com.lnt.mobi.profiler.OemActionType

/**
 * Resolves OEM-specific terminology and system Settings deep links safely.
 * Always falls back to generic AOSP Settings so no OEM fragmentation causes a crash.
 */
object OemAdapter {

    fun virtualRamLabel(manufacturer: String): String {
        val m = manufacturer.lowercase()
        return when {
            "xiaomi" in m || "redmi" in m || "poco" in m -> "Mở rộng bộ nhớ (RAM ảo)"
            "samsung" in m -> "RAM Plus"
            "oppo" in m || "realme" in m || "oneplus" in m -> "Mở rộng RAM"
            "vivo" in m || "iqoo" in m -> "RAM mở rộng"
            "tecno" in m || "infinix" in m || "itel" in m -> "MemFusion (RAM ảo)"
            else -> "RAM ảo (Swap)"
        }
    }

    fun virtualRamPathHint(manufacturer: String): String {
        val m = manufacturer.lowercase()
        return when {
            "xiaomi" in m || "redmi" in m || "poco" in m ->
                "Cài đặt → Cài đặt bổ sung → Mở rộng bộ nhớ → Tắt"
            "samsung" in m ->
                "Cài đặt → Chăm sóc thiết bị → Bộ nhớ → RAM Plus → Tắt"
            "oppo" in m || "realme" in m || "oneplus" in m ->
                "Cài đặt → Giới thiệu thiết bị → RAM → Mở rộng RAM → Tắt"
            "vivo" in m || "iqoo" in m ->
                "Cài đặt → RAM và không gian lưu trữ → RAM → RAM mở rộng → Tắt"
            "tecno" in m || "infinix" in m || "itel" in m ->
                "Cài đặt → Tính năng đặc biệt → MemFusion → Tắt"
            else ->
                "Cài đặt → Hệ thống / Bộ nhớ → Tắt RAM ảo / Mở rộng bộ nhớ"
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(false)
    }

    fun openDndPolicySettings(context: Context): Boolean {
        return launchFirstAvailable(
            context,
            listOf(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
        )
    }

    fun openAction(context: Context, actionType: OemActionType, manufacturer: String): Boolean {
        return launchFirstAvailable(context, buildCandidateIntents(actionType, manufacturer))
    }

    private fun launchFirstAvailable(context: Context, candidates: List<Intent>): Boolean {
        for (intent in candidates) {
            val launched = runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return false
    }

    private fun buildCandidateIntents(actionType: OemActionType, manufacturer: String): List<Intent> {
        val m = manufacturer.lowercase()
        return when (actionType) {
            OemActionType.VIRTUAL_RAM_SETTINGS -> buildList {
                if ("tecno" in m || "infinix" in m || "itel" in m) {
                    add(Intent("android.settings.MEMORY_FUSION_SETTINGS"))
                    add(Intent().setComponent(ComponentName("com.android.settings", "com.transsion.settings.memfusion.MemFusionActivity")))
                }
                if ("xiaomi" in m || "redmi" in m || "poco" in m) {
                    add(Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$MemoryExtensionActivity")))
                }
                add(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                add(Intent(Settings.ACTION_SETTINGS))
            }
            OemActionType.BATTERY_OPTIMIZATION -> listOf(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            OemActionType.STORAGE_SETTINGS -> listOf(
                Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
                Intent(Settings.ACTION_MEMORY_CARD_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            OemActionType.APP_BACKGROUND_SETTINGS -> listOf(
                Intent(Settings.ACTION_APPLICATION_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            OemActionType.NONE -> emptyList()
        }
    }
}
