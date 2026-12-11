package com.lnt.mobi.profiler

data class ProcMeminfo(
    val memTotalMb: Long,
    val memAvailableMb: Long,
    val swapTotalMb: Long,
    val swapFreeMb: Long
) {
    val swapUsedMb: Long
        get() = (swapTotalMb - swapFreeMb).coerceAtLeast(0L)
}

/**
 * Pure parser for Linux/Android /proc/meminfo output.
 * Values in /proc/meminfo are reported in kB; converted safely to MiB.
 */
object ProcMeminfoParser {

    fun parse(content: String): ProcMeminfo? {
        if (content.isBlank()) return null

        var memTotalKb: Long? = null
        var memAvailableKb: Long? = null
        var swapTotalKb: Long? = null
        var swapFreeKb: Long? = null

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            val colonIndex = line.indexOf(':')
            if (colonIndex <= 0) return@forEach

            val key = line.substring(0, colonIndex).trim()
            val valuePart = line.substring(colonIndex + 1).trim()
            val kbValue = extractLeadingLong(valuePart) ?: return@forEach

            when (key) {
                "MemTotal" -> memTotalKb = kbValue
                "MemAvailable" -> memAvailableKb = kbValue
                "SwapTotal" -> swapTotalKb = kbValue
                "SwapFree" -> swapFreeKb = kbValue
            }
        }

        if (memTotalKb == null && swapTotalKb == null) return null

        val resolvedSwapTotal = (swapTotalKb ?: 0L).coerceAtLeast(0L)
        val resolvedSwapFree = (swapFreeKb ?: resolvedSwapTotal).coerceIn(0L, resolvedSwapTotal)

        return ProcMeminfo(
            memTotalMb = (memTotalKb ?: 0L).coerceAtLeast(0L) / 1024L,
            memAvailableMb = (memAvailableKb ?: 0L).coerceAtLeast(0L) / 1024L,
            swapTotalMb = resolvedSwapTotal / 1024L,
            swapFreeMb = resolvedSwapFree / 1024L
        )
    }

    private fun extractLeadingLong(text: String): Long? {
        if (text.isEmpty()) return null
        val end = text.indexOfFirst { !it.isDigit() }.let { if (it == -1) text.length else it }
        if (end == 0) return null
        return text.substring(0, end).toLongOrNull()
    }
}
