package com.lnt.mobi.profiler

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import java.io.File

interface DeviceProfiler {
    fun captureReport(): DeviceProfileReport
    fun readThermalSnapshot(): ThermalSnapshot
}

/**
 * On-demand Android 10+ (API 29+) hardware profiler.
 * Zero background polling: reads OS metrics only when invoked by user or thermal callback.
 */
class AndroidDeviceProfiler(private val context: Context) : DeviceProfiler {

    override fun captureReport(): DeviceProfileReport {
        val memory = readMemorySnapshot()
        val thermal = readThermalSnapshot()
        val storage = readStorageSnapshot()

        val capabilities = DeviceCapabilities(
            apiLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            ramTier = LagDiagnosisEngine.classifyRamTier(memory.totalRamMb),
            supportsThermalHeadroom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
            supportsGameManager = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        )

        val findings = LagDiagnosisEngine.diagnose(
            memory = memory,
            thermal = thermal,
            storage = storage,
            manufacturer = capabilities.manufacturer
        )

        return DeviceProfileReport(
            capabilities = capabilities,
            memory = memory,
            thermal = thermal,
            storage = storage,
            findings = findings,
            overallSeverity = LagDiagnosisEngine.overallSeverity(findings),
            capturedAtMs = System.currentTimeMillis()
        )
    }

    private fun readMemorySnapshot(): MemorySnapshot {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / BYTES_PER_MB
        val availRamMb = memInfo.availMem / BYTES_PER_MB
        val thresholdMb = memInfo.threshold / BYTES_PER_MB

        val procMeminfo = runCatching {
            val file = File("/proc/meminfo")
            if (file.canRead()) ProcMeminfoParser.parse(file.readText()) else null
        }.getOrNull()

        return MemorySnapshot(
            totalRamMb = totalRamMb,
            availRamMb = availRamMb,
            lowMemThresholdMb = thresholdMb,
            isLowMemory = memInfo.lowMemory,
            swapTotalMb = procMeminfo?.swapTotalMb ?: 0L,
            swapUsedMb = procMeminfo?.swapUsedMb ?: 0L,
            meminfoReadable = procMeminfo != null
        )
    }

    override fun readThermalSnapshot(): ThermalSnapshot {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val statusCode = runCatching { powerManager.currentThermalStatus }
            .getOrDefault(PowerManager.THERMAL_STATUS_NONE)

        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val value = powerManager.getThermalHeadroom(10)
                if (value.isNaN() || value < 0f) null else value
            }.getOrNull()
        } else {
            null
        }

        val (throttlePct, bigMaxMhz) = readBigCoreThrottleMetrics()

        return ThermalSnapshot(
            statusCode = statusCode,
            statusLabel = thermalLabel(statusCode),
            headroomForecast = headroom,
            cpuThrottlePercent = throttlePct,
            bigCoreMaxMhz = bigMaxMhz
        )
    }

    private fun readBigCoreThrottleMetrics(): Pair<Int?, Int?> {
        var bestHwMax = 0L
        var bestCurMax = 0L

        for (cpuIdx in 0..7) {
            val hwMax = runCatching {
                File("/sys/devices/system/cpu/cpu$cpuIdx/cpufreq/cpuinfo_max_freq").readText().trim().toLongOrNull()
            }.getOrNull() ?: continue

            val curMax = runCatching {
                File("/sys/devices/system/cpu/cpu$cpuIdx/cpufreq/scaling_max_freq").readText().trim().toLongOrNull()
            }.getOrNull() ?: continue

            if (hwMax > 0L && hwMax >= bestHwMax) {
                bestHwMax = hwMax
                bestCurMax = curMax
            }
        }

        if (bestHwMax <= 0L) return null to null
        val throttlePct = (((bestHwMax - bestCurMax).coerceAtLeast(0L) * 100L) / bestHwMax)
            .toInt()
            .coerceIn(0, 100)
        val curMaxMhz = (bestCurMax / 1000L).toInt()
        return throttlePct to curMaxMhz
    }

    private fun readStorageSnapshot(): StorageSnapshot {
        val stat = StatFs(Environment.getDataDirectory().path)
        val totalBytes = stat.totalBytes.coerceAtLeast(1L)
        val freeBytes = stat.availableBytes.coerceAtLeast(0L)

        val totalGb = totalBytes.toDouble() / BYTES_PER_GB
        val freeGb = freeBytes.toDouble() / BYTES_PER_GB
        val freePercent = ((freeBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)

        return StorageSnapshot(
            totalGb = totalGb,
            freeGb = freeGb,
            freePercent = freePercent
        )
    }

    companion object {
        private const val BYTES_PER_MB = 1024L * 1024L
        private const val BYTES_PER_GB = 1024.0 * 1024.0 * 1024.0

        fun thermalLabel(statusCode: Int): String = when (statusCode) {
            PowerManager.THERMAL_STATUS_NONE -> "Mát (Bình thường)"
            PowerManager.THERMAL_STATUS_LIGHT -> "Ấm nhẹ"
            PowerManager.THERMAL_STATUS_MODERATE -> "Nóng vừa (Sắp giảm xung)"
            PowerManager.THERMAL_STATUS_SEVERE -> "Nóng cao (Đang bóp xung)"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Quá nhiệt nghiêm trọng"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Khẩn cấp nhiệt"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Ngưỡng tự tắt máy"
            else -> "Không xác định"
        }
    }
}
