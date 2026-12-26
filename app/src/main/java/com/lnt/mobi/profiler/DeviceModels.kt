package com.lnt.mobi.profiler

enum class RamTier(val label: String) {
    LOW_RAM("RAM thấp (≤ 4GB)"),
    MID_RAM("RAM trung bình (6–8GB)"),
    HIGH_RAM("RAM lớn (> 8GB)")
}

enum class Severity(val rank: Int, val label: String) {
    CRITICAL(3, "NGHIÊM TRỌNG"),
    WARN(2, "CẢNH BÁO"),
    OK(1, "ỔN ĐỊNH")
}

enum class BottleneckType {
    PHYSICAL_RAM_PRESSURE,
    VIRTUAL_RAM_SWAP_IO,
    THERMAL_THROTTLING,
    LOW_STORAGE_IO,
    HEALTHY
}

enum class OemActionType {
    NONE,
    VIRTUAL_RAM_SETTINGS,
    BATTERY_OPTIMIZATION,
    STORAGE_SETTINGS,
    APP_BACKGROUND_SETTINGS
}

data class MemorySnapshot(
    val totalRamMb: Long,
    val availRamMb: Long,
    val lowMemThresholdMb: Long,
    val isLowMemory: Boolean,
    val swapTotalMb: Long,
    val swapUsedMb: Long,
    val meminfoReadable: Boolean
) {
    val freeRamPercent: Int
        get() = if (totalRamMb > 0) ((availRamMb * 100L) / totalRamMb).toInt().coerceIn(0, 100) else 0

    val swapUsedPercent: Int
        get() = if (swapTotalMb > 0) ((swapUsedMb * 100L) / swapTotalMb).toInt().coerceIn(0, 100) else 0
}

data class ThermalSnapshot(
    val statusCode: Int,
    val statusLabel: String,
    val headroomForecast: Float? = null,
    val cpuThrottlePercent: Int? = null,
    val bigCoreMaxMhz: Int? = null
)

data class StorageSnapshot(
    val totalGb: Double,
    val freeGb: Double,
    val freePercent: Int
)

data class DeviceCapabilities(
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    val ramTier: RamTier,
    val supportsThermalHeadroom: Boolean,
    val supportsGameManager: Boolean
)

data class DiagnosisFinding(
    val type: BottleneckType,
    val severity: Severity,
    val title: String,
    val detail: String,
    val actionLabel: String? = null,
    val actionType: OemActionType = OemActionType.NONE
)

data class DeviceProfileReport(
    val capabilities: DeviceCapabilities,
    val memory: MemorySnapshot,
    val thermal: ThermalSnapshot,
    val storage: StorageSnapshot,
    val findings: List<DiagnosisFinding>,
    val overallSeverity: Severity,
    val capturedAtMs: Long
)
