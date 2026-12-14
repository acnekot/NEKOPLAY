package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StorageStatsTest {
    @Test
    fun formatBytesHandlesAllScales() {
        assertEquals("0B", StorageCalc.formatBytes(0L))
        assertEquals("512B", StorageCalc.formatBytes(512L))
        assertEquals("1.5KB", StorageCalc.formatBytes(1536L))
        assertEquals("111.20M", StorageCalc.formatBytes((111.20 * 1024 * 1024).toLong()))
        assertEquals("2.50G", StorageCalc.formatBytes((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun summarizeAndPercentAreBounded() {
        val dev = StorageStats(totalBytes = 256L * 1024 * 1024 * 1024, availableBytes = 64L * 1024 * 1024 * 1024)
        val s = StorageCalc.summarize(cacheBytes = 100L * 1024 * 1024, downloadBytes = 50L * 1024 * 1024, dev = dev)
        assertEquals(150L * 1024 * 1024, s.appUsed)
        assertEquals(192L * 1024 * 1024 * 1024, s.deviceUsed)
        assertEquals("0.1%", StorageCalc.percentText(s.appUsed, s.deviceTotal))
        assertEquals("0.0%", StorageCalc.percentText(0L, s.deviceTotal))
        assertEquals("0.0%", StorageCalc.percentText(100L, 0L))
    }

    @Test
    fun ringFractionsSumToOneWithMinimumVisibleAppArc() {
        val dev = StorageStats(totalBytes = 512L * 1024 * 1024 * 1024, availableBytes = 128L * 1024 * 1024 * 1024)
        val s = StorageCalc.summarize(cacheBytes = 10L * 1024 * 1024, downloadBytes = 0L, dev = dev)
        val (app, other, avail) = StorageCalc.ringFractions(s)
        assertTrue(app >= 0.015f, "Non-zero app usage should remain visible on large drives")
        assertTrue(kotlin.math.abs((app + other + avail) - 1f) < 0.001f)
    }
}
