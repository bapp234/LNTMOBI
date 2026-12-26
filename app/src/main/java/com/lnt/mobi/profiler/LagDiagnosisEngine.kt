package com.lnt.mobi.profiler

import com.lnt.mobi.oem.OemAdapter

/**
 * Hardware-agnostic root-cause lag classifier for Android 10+ devices.
 * Pure Kotlin (no Android Context dependency) for deterministic unit testing.
 */
object LagDiagnosisEngine {

    // Mirror PowerManager.THERMAL_STATUS_* constants so pure JVM tests stay framework-free
    const val THERMAL_NONE = 0
    const val THERMAL_LIGHT = 1
    const val THERMAL_MODERATE = 2
    const val THERMAL_SEVERE = 3
    const val THERMAL_CRITICAL = 4
    const val THERMAL_EMERGENCY = 5
    const val THERMAL_SHUTDOWN = 6

    fun classifyRamTier(totalRamMb: Long): RamTier = when {
        totalRamMb <= 4_608L -> RamTier.LOW_RAM
        totalRamMb <= 8_704L -> RamTier.MID_RAM
        else -> RamTier.HIGH_RAM
    }

    fun diagnose(
        memory: MemorySnapshot,
        thermal: ThermalSnapshot,
        storage: StorageSnapshot,
        manufacturer: String
    ): List<DiagnosisFinding> {
        val findings = mutableListOf<DiagnosisFinding>()
        val virtualRamTerm = OemAdapter.virtualRamLabel(manufacturer)

        // 1. Thermal Throttling Check (CPU/GPU clock downclocking)
        diagnoseThermal(thermal)?.let(findings::add)

        // 2. Physical RAM Pressure Check (LMKD / OOM thrashing)
        diagnosePhysicalRam(memory)?.let(findings::add)

        // 3. Virtual RAM / Swap I/O Trap Check (especially destructive on >= 6GB phones with slow flash)
        diagnoseVirtualRamSwap(memory, virtualRamTerm)?.let(findings::add)

        // 4. Storage I/O Bottleneck Check (full flash degrades random write/read latency 3-5x)
        diagnoseStorage(storage)?.let(findings::add)

        if (findings.isEmpty()) {
            findings.add(
                DiagnosisFinding(
                    type = BottleneckType.HEALTHY,
                    severity = Severity.OK,
                    title = "Phần cứng đang ở trạng thái ổn định",
                    detail = "RAM trống ${memory.availRamMb} MB (${memory.freeRamPercent}%), nhiệt độ bình thường và bộ nhớ còn dư. Nếu vẫn tụt FPS đột ngột khi có tin nhắn trong game, nguyên nhân chính là pop-up thông báo & app nền đồng bộ mạng (sẽ xử lý ở bản Shield a.0.2.0).",
                    actionLabel = null,
                    actionType = OemActionType.NONE
                )
            )
        }

        return findings.sortedByDescending { it.severity.rank }
    }

    fun overallSeverity(findings: List<DiagnosisFinding>): Severity {
        return findings.maxByOrNull { it.severity.rank }?.severity ?: Severity.OK
    }

    private fun diagnoseThermal(thermal: ThermalSnapshot): DiagnosisFinding? {
        val throttle = thermal.cpuThrottlePercent ?: 0
        val clockNote = if (throttle > 0 && thermal.bigCoreMaxMhz != null) {
            " Nhân mạnh bị bóp -$throttle% (chỉ còn ${thermal.bigCoreMaxMhz} MHz)."
        } else {
            ""
        }

        return when {
            thermal.statusCode >= THERMAL_SEVERE || throttle >= 25 -> DiagnosisFinding(
                type = BottleneckType.THERMAL_THROTTLING,
                severity = Severity.CRITICAL,
                title = "Máy quá nhiệt — Hệ thống đang bóp xung CPU/GPU",
                detail = "Trạng thái nhiệt: ${thermal.statusLabel}.$clockNote Ở mức này hệ điều hành tự hạ xung mạnh khiến FPS tụt liên tục; hãy dùng Downscale Mát Máy 0.75x, rút sạc và để máy hạ nhiệt.",
                actionLabel = "Kiểm tra pin & nền",
                actionType = OemActionType.BATTERY_OPTIMIZATION
            )
            thermal.statusCode == THERMAL_MODERATE ||
                throttle >= 10 ||
                (thermal.headroomForecast != null && thermal.headroomForecast >= 0.85f) -> DiagnosisFinding(
                type = BottleneckType.THERMAL_THROTTLING,
                severity = Severity.WARN,
                title = "Nhiệt độ đang tiến gần ngưỡng bóp hiệu năng",
                detail = "Trạng thái nhiệt: ${thermal.statusLabel}.$clockNote Nếu chơi game kéo dài, CPU/GPU sẽ sớm giảm xung. Nên bật Downscale Mát Máy 0.75x và hạ nhẹ độ sáng.",
                actionLabel = null,
                actionType = OemActionType.NONE
            )
            else -> null
        }
    }

    private fun diagnosePhysicalRam(memory: MemorySnapshot): DiagnosisFinding? {
        val ramTier = classifyRamTier(memory.totalRamMb)
        val nearThreshold = memory.lowMemThresholdMb > 0 && memory.availRamMb <= (memory.lowMemThresholdMb * 1.35).toLong()

        return when {
            memory.isLowMemory || nearThreshold || memory.freeRamPercent < 12 -> DiagnosisFinding(
                type = BottleneckType.PHYSICAL_RAM_PRESSURE,
                severity = Severity.CRITICAL,
                title = "Áp lực RAM vật lý rất cao (${memory.freeRamPercent}% trống)",
                detail = "Chỉ còn ${memory.availRamMb} MB / ${memory.totalRamMb} MB RAM thật. Android đang phải liên tục đóng và tải lại tiến trình nền gây giật khựng. Hãy chuyển các app ít dùng sang chế độ Hạn chế chạy nền.",
                actionLabel = "Quản lý app chạy nền",
                actionType = OemActionType.APP_BACKGROUND_SETTINGS
            )
            ramTier == RamTier.LOW_RAM && memory.freeRamPercent < 22 -> DiagnosisFinding(
                type = BottleneckType.PHYSICAL_RAM_PRESSURE,
                severity = Severity.WARN,
                title = "RAM khả dụng hơi hẹp cho máy ${ramTier.label}",
                detail = "Còn ${memory.availRamMb} MB trống. Trước khi mở game nặng, nên hạn chế các ứng dụng mạng xã hội/TMĐT chạy nền để tránh bị văng game.",
                actionLabel = "Quản lý app chạy nền",
                actionType = OemActionType.APP_BACKGROUND_SETTINGS
            )
            else -> null
        }
    }

    private fun diagnoseVirtualRamSwap(memory: MemorySnapshot, virtualRamTerm: String): DiagnosisFinding? {
        if (!memory.meminfoReadable || memory.swapTotalMb <= 0L) return null

        val hasComfortablePhysicalRam = memory.totalRamMb >= 5_500L
        // Android 12-15 allocates 50%-75% of physical RAM as in-RAM ZRAM even when Virtual RAM is OFF.
        // Only flag SwapTotal alone when it clearly exceeds standard ZRAM (> 90% of physical RAM).
        val exceedsStandardZram = memory.totalRamMb > 0L && memory.swapTotalMb > (memory.totalRamMb * 0.90).toLong()
        val heavySwapThrashing = memory.swapUsedMb >= 2_048L &&
            (memory.swapUsedPercent >= 40 || memory.freeRamPercent < 25)

        return when {
            hasComfortablePhysicalRam && exceedsStandardZram && memory.swapUsedMb >= 1_024L -> DiagnosisFinding(
                type = BottleneckType.VIRTUAL_RAM_SWAP_IO,
                severity = Severity.CRITICAL,
                title = "Nghẽn I/O do bật $virtualRamTerm quá lớn",
                detail = "Tổng Swap (${memory.swapTotalMb} MB) vượt ngưỡng ZRAM mặc định và đang dùng ${memory.swapUsedMb} MB (${memory.swapUsedPercent}%). Dữ liệu bị đẩy sang bộ nhớ trong gây khựng khi chuyển tab hoặc nhận tin nhắn. Nên tắt $virtualRamTerm rồi khởi động lại máy.",
                actionLabel = "Mở cài đặt $virtualRamTerm",
                actionType = OemActionType.VIRTUAL_RAM_SETTINGS
            )
            hasComfortablePhysicalRam && heavySwapThrashing -> DiagnosisFinding(
                type = BottleneckType.VIRTUAL_RAM_SWAP_IO,
                severity = Severity.WARN,
                title = "Áp lực Swap/ZRAM cao (${memory.swapUsedMb} MB đang tráo)",
                detail = "Hệ thống đang phải nén/tráo ${memory.swapUsedMb} MB / ${memory.swapTotalMb} MB Swap (${memory.swapUsedPercent}%). Nếu vẫn đang bật $virtualRamTerm hãy tắt đi, đồng thời hạn chế bớt app chạy nền.",
                actionLabel = "Kiểm tra $virtualRamTerm",
                actionType = OemActionType.VIRTUAL_RAM_SETTINGS
            )
            hasComfortablePhysicalRam && exceedsStandardZram -> DiagnosisFinding(
                type = BottleneckType.VIRTUAL_RAM_SWAP_IO,
                severity = Severity.WARN,
                title = "Phát hiện phân vùng $virtualRamTerm lớn (${memory.swapTotalMb} MB)",
                detail = "Với ${memory.totalRamMb} MB RAM vật lý, bật thêm nhiều $virtualRamTerm trên flash thường gây trễ I/O hơn là tăng mượt. Khuyến nghị tắt trong cài đặt.",
                actionLabel = "Mở cài đặt $virtualRamTerm",
                actionType = OemActionType.VIRTUAL_RAM_SETTINGS
            )
            else -> null
        }
    }

    private fun diagnoseStorage(storage: StorageSnapshot): DiagnosisFinding? {
        return when {
            storage.freePercent < 10 || storage.freeGb < 3.0 -> DiagnosisFinding(
                type = BottleneckType.LOW_STORAGE_IO,
                severity = Severity.CRITICAL,
                title = "Bộ nhớ trong sắp đầy (còn ${"%.1f".format(storage.freeGb)} GB / ${storage.freePercent}%)",
                detail = "Khi bộ nhớ flash còn dưới 10%, tốc độ ghi/đọc ngẫu nhiên và cache ứng dụng (nhất là TikTok, game) giảm mạnh gây khựng toàn máy. Cần giải phóng tối thiểu 5–10 GB trống.",
                actionLabel = "Mở quản lý bộ nhớ",
                actionType = OemActionType.STORAGE_SETTINGS
            )
            storage.freePercent < 15 -> DiagnosisFinding(
                type = BottleneckType.LOW_STORAGE_IO,
                severity = Severity.WARN,
                title = "Dung lượng bộ nhớ trống hơi thấp (${storage.freePercent}%)",
                detail = "Còn ${"%.1f".format(storage.freeGb)} GB trống. Nên giữ tối thiểu 15% bộ nhớ trống để flash duy trì tốc độ đọc/ghi ổn định.",
                actionLabel = "Mở quản lý bộ nhớ",
                actionType = OemActionType.STORAGE_SETTINGS
            )
            else -> null
        }
    }
}
