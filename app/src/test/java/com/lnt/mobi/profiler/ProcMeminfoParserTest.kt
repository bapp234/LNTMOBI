package com.lnt.mobi.profiler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProcMeminfoParserTest {

    @Test
    fun parsesStandardAndroidMeminfoWithVirtualRamSwap() {
        val sample = """
            MemTotal:        7864320 kB
            MemFree:          512000 kB
            MemAvailable:    3145728 kB
            Buffers:           42100 kB
            Cached:          2100000 kB
            SwapCached:       128000 kB
            SwapTotal:       8388608 kB
            SwapFree:        5242880 kB
        """.trimIndent()

        val parsed = ProcMeminfoParser.parse(sample)
        assertNotNull(parsed)
        assertEquals(7680L, parsed!!.memTotalMb)
        assertEquals(3072L, parsed.memAvailableMb)
        assertEquals(8192L, parsed.swapTotalMb)
        assertEquals(5120L, parsed.swapFreeMb)
        assertEquals(3072L, parsed.swapUsedMb)
    }

    @Test
    fun handlesZeroSwapAndMalformedLinesSafely() {
        val sample = """
            CorruptedLineWithoutColon
            MemTotal:        4194304 kB
            MemAvailable:    abc kB
            SwapTotal:             0 kB
            SwapFree:              0 kB
        """.trimIndent()

        val parsed = ProcMeminfoParser.parse(sample)
        assertNotNull(parsed)
        assertEquals(4096L, parsed!!.memTotalMb)
        assertEquals(0L, parsed.memAvailableMb)
        assertEquals(0L, parsed.swapTotalMb)
        assertEquals(0L, parsed.swapUsedMb)
    }

    @Test
    fun returnsNullOnBlankOrUnrelatedContent() {
        assertNull(ProcMeminfoParser.parse(""))
        assertNull(ProcMeminfoParser.parse("   \n  "))
        assertNull(ProcMeminfoParser.parse("RandomKey: 123 kB"))
    }
}
