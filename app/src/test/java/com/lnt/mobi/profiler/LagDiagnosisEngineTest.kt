package com.lnt.mobi.profiler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LagDiagnosisEngineTest {

    @Test
    fun detectsVirtualRamSwapTrapOn8GbDevice() {
        val memory = MemorySnapshot(
            totalRamMb = 7800,
            availRamMb = 3200,
            lowMemThresholdMb = 250,
            isLowMemory = false,
            swapTotalMb = 8192,
            swapUsedMb = 2800,
            meminfoReadable = true
        )
        val thermal = ThermalSnapshot(LagDiagnosisEngine.THERMAL_NONE, "Mát", 0.2f)
        val storage = StorageSnapshot(totalGb = 128.0, freeGb = 45.0, freePercent = 35)

        val findings = LagDiagnosisEngine.diagnose(memory, thermal, storage, "Xiaomi")

        assertEquals(1, findings.size)
        assertEquals(BottleneckType.VIRTUAL_RAM_SWAP_IO, findings.first().type)
        assertEquals(Severity.CRITICAL, findings.first().severity)
        assertEquals(OemActionType.VIRTUAL_RAM_SETTINGS, findings.first().actionType)
        assertTrue(findings.first().title.contains("Mở rộng bộ nhớ"))
    }

    @Test
    fun detectsPhysicalRamPressureOn4GbLowRamDevice() {
        val memory = MemorySnapshot(
            totalRamMb = 3800,
            availRamMb = 350,
            lowMemThresholdMb = 280,
            isLowMemory = true,
            swapTotalMb = 2048,
            swapUsedMb = 1500,
            meminfoReadable = true
        )
        val thermal = ThermalSnapshot(LagDiagnosisEngine.THERMAL_LIGHT, "Ấm nhẹ", 0.4f)
        val storage = StorageSnapshot(totalGb = 64.0, freeGb = 20.0, freePercent = 31)

        val findings = LagDiagnosisEngine.diagnose(memory, thermal, storage, "Samsung")

        assertEquals(RamTier.LOW_RAM, LagDiagnosisEngine.classifyRamTier(memory.totalRamMb))
        assertEquals(BottleneckType.PHYSICAL_RAM_PRESSURE, findings.first().type)
        assertEquals(Severity.CRITICAL, findings.first().severity)
    }

    @Test
    fun detectsSevereThermalThrottlingAndLowStorageSortedBySeverity() {
        val memory = MemorySnapshot(
            totalRamMb = 6000,
            availRamMb = 2500,
            lowMemThresholdMb = 250,
            isLowMemory = false,
            swapTotalMb = 0,
            swapUsedMb = 0,
            meminfoReadable = true
        )
        val thermal = ThermalSnapshot(LagDiagnosisEngine.THERMAL_SEVERE, "Nóng cao", 0.95f)
        val storage = StorageSnapshot(totalGb = 64.0, freeGb = 5.0, freePercent = 8)

        val findings = LagDiagnosisEngine.diagnose(memory, thermal, storage, "OPPO")

        assertEquals(2, findings.size)
        assertTrue(findings.any { it.type == BottleneckType.THERMAL_THROTTLING && it.severity == Severity.CRITICAL })
        assertTrue(findings.any { it.type == BottleneckType.LOW_STORAGE_IO && it.severity == Severity.CRITICAL })
        assertEquals(Severity.CRITICAL, LagDiagnosisEngine.overallSeverity(findings))
    }

    @Test
    fun doesNotFalsePositiveOnAndroid14DefaultZramWhenMemFusionIsOff() {
        // Real TECNO KL6 post-reboot state: 7703MB RAM, 5776MB default in-RAM ZRAM (75%), only 421MB used
        val memory = MemorySnapshot(
            totalRamMb = 7703,
            availRamMb = 3470,
            lowMemThresholdMb = 250,
            isLowMemory = false,
            swapTotalMb = 5776,
            swapUsedMb = 421,
            meminfoReadable = true
        )
        val thermal = ThermalSnapshot(LagDiagnosisEngine.THERMAL_NONE, "Mát", 0.2f)
        val storage = StorageSnapshot(totalGb = 105.0, freeGb = 45.0, freePercent = 43)

        val findings = LagDiagnosisEngine.diagnose(memory, thermal, storage, "TECNO")

        assertEquals(1, findings.size)
        assertEquals(BottleneckType.HEALTHY, findings.first().type)
        assertEquals(Severity.OK, findings.first().severity)
    }

    @Test
    fun handlesUnreadableMeminfoGracefullyOnHealthyPhone() {
        val memory = MemorySnapshot(
            totalRamMb = 8000,
            availRamMb = 4200,
            lowMemThresholdMb = 250,
            isLowMemory = false,
            swapTotalMb = 0,
            swapUsedMb = 0,
            meminfoReadable = false
        )
        val thermal = ThermalSnapshot(LagDiagnosisEngine.THERMAL_NONE, "Mát", null)
        val storage = StorageSnapshot(totalGb = 128.0, freeGb = 60.0, freePercent = 47)

        val findings = LagDiagnosisEngine.diagnose(memory, thermal, storage, "TECNO")

        assertEquals(1, findings.size)
        assertEquals(BottleneckType.HEALTHY, findings.first().type)
        assertEquals(Severity.OK, findings.first().severity)
    }
}
