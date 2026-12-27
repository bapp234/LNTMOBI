package com.lnt.mobi.shield

import android.content.Context
import java.io.File

data class ShieldPersistedState(
    val shieldActive: Boolean = false,
    val pausedUntilMs: Long = 0L,
    val blockedCount: Int = 0,
    val savedDndFilter: Int? = null,
    val savedDndCategories: Int? = null,
    val savedDndVisualEffects: Int? = null,
    val userForcedBlocked: Set<String> = emptySet(),
    val userWhitelisted: Set<String> = emptySet()
)

/**
 * Multi-process safe state store backed by an atomic file in filesDir.
 * Avoids SharedPreferences cross-process stale cache bugs between UI process and :shield process.
 */
object ShieldStateStore {

    private const val FILE_NAME = "lntmobi_shield_state.kv"

    fun load(context: Context): ShieldPersistedState {
        return loadFromFile(File(context.filesDir, FILE_NAME))
    }

    fun save(context: Context, state: ShieldPersistedState) {
        saveToFile(File(context.filesDir, FILE_NAME), state)
    }

    fun update(context: Context, transform: (ShieldPersistedState) -> ShieldPersistedState): ShieldPersistedState {
        val next = transform(load(context))
        save(context, next)
        return next
    }

    internal fun loadFromFile(file: File): ShieldPersistedState {
        if (!file.exists()) return ShieldPersistedState()
        val map = runCatching {
            file.readLines()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
                }
                .toMap()
        }.getOrDefault(emptyMap())

        return ShieldPersistedState(
            shieldActive = map["active"] == "1",
            pausedUntilMs = map["paused_until"]?.toLongOrNull() ?: 0L,
            blockedCount = map["blocked_count"]?.toIntOrNull() ?: 0,
            savedDndFilter = map["saved_dnd"]?.toIntOrNull(),
            savedDndCategories = map["saved_dnd_cat"]?.toIntOrNull(),
            savedDndVisualEffects = map["saved_dnd_vis"]?.toIntOrNull(),
            userForcedBlocked = parseSet(map["forced_blocked"]),
            userWhitelisted = parseSet(map["whitelisted"])
        )
    }

    internal fun saveToFile(file: File, state: ShieldPersistedState) {
        val content = buildString {
            appendLine("active=${if (state.shieldActive) "1" else "0"}")
            appendLine("paused_until=${state.pausedUntilMs}")
            appendLine("blocked_count=${state.blockedCount}")
            appendLine("saved_dnd=${state.savedDndFilter?.toString().orEmpty()}")
            appendLine("saved_dnd_cat=${state.savedDndCategories?.toString().orEmpty()}")
            appendLine("saved_dnd_vis=${state.savedDndVisualEffects?.toString().orEmpty()}")
            appendLine("forced_blocked=${state.userForcedBlocked.sorted().joinToString(",")}")
            appendLine("whitelisted=${state.userWhitelisted.sorted().joinToString(",")}")
        }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(file)) {
                file.writeText(content)
                tmp.delete()
            }
        }
    }

    private fun parseSet(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }
}
