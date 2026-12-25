package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 读不到的性能指标整项不显示（iPad 上曾显示「GPU 0.0ms」「GPU 不可读」） */
class PerfLineTest {
    private val android = PerfStat(
        cpu = 12.3f, cpuPeak = 40f, fps = 60, frameMs = 16.7f, gpuMs = 3.2f, jank = 1,
        gpu = "35%", pss = 300, heapMb = null, coldStartMs = 800, sampled = true,
    )

    @Test fun androidShowsEverything() {
        assertEquals(
            "CPU 12.3%（峰值 40%）· 60 帧/秒\n每帧间隔 16.7ms · GPU 3.2ms · 掉帧 1/秒\n内存 300MB · 启动 800ms · GPU 35%",
            Perf.line(android, desktop = false),
        )
    }

    @Test fun iosHidesGpu() {
        val ios = PerfStat(cpu = 5f, cpuPeak = 9f, fps = 120, frameMs = 8.3f, jank = 0, pss = 432, coldStartMs = 112, sampled = true)
        val line = Perf.line(ios, desktop = false)
        assertEquals("CPU 5.0%（峰值 9%）· 120 帧/秒\n每帧间隔 8.3ms · 掉帧 0/秒\n内存 432MB · 启动 112ms", line)
        assertFalse("GPU" in line); assertFalse("不可读" in line)
        assertFalse("GPU" in Perf.overlayText(ios))
        assertEquals(listOf("CPU", "帧率", "内存"), Perf.overlayItems(ios))
    }

    @Test fun androidOldGpuTimingMissing() {
        val s = android.copy(gpuMs = null, gpu = null)
        assertEquals("CPU 12.3%（峰值 40%）· 60 帧/秒\n每帧间隔 16.7ms · 掉帧 1/秒\n内存 300MB · 启动 800ms", Perf.line(s, desktop = false))
        assertEquals(listOf("CPU", "帧率", "内存"), Perf.overlayItems(s))
        assertEquals(listOf("CPU", "帧率", "内存", "GPU"), Perf.overlayItems(android))
    }

    @Test fun desktopShowsRssAndHeap() {
        val s = PerfStat(cpu = 1f, cpuPeak = 2f, fps = 60, frameMs = 16.6f, jank = 0, pss = 400, heapMb = 50, coldStartMs = 900, sampled = true)
        assertEquals("CPU 1.0%（峰值 2%）· 60 帧/秒\n每帧耗时 16.6ms · 掉帧 0/秒\nRSS 400MB（堆 50MB）· 启动 900ms", Perf.line(s, desktop = true))
        assertEquals("RSS 400MB", Perf.line(s.copy(heapMb = null, cpu = null, fps = null, frameMs = null, jank = null, coldStartMs = null), desktop = true))
    }

    @Test fun nothingReadableHidesOverlay() {
        val none = PerfStat(sampled = true)
        assertEquals("", Perf.line(none, desktop = false))
        assertEquals("", Perf.overlayText(none))
        assertFalse(Perf.overlayUseful(none))
        // 还没采样时不下结论
        assertTrue(Perf.overlayUseful(PerfStat()))
        assertTrue(Perf.overlayUseful(PerfStat(pss = 100, sampled = true)))
    }

    /** GPU 跟不上时：浮窗按 GPU 画得完的帧数显示，交出去的帧数放在括号里，GPU 超时的帧也算掉帧 */
    @Test fun gpuBoundFramesCount() {
        // 120 帧、每帧 GPU 28ms：一秒只画得完 35 帧左右
        assertEquals(35, Perf.shownFps(120, 120 * 28_000_000L))
        assertEquals(120, Perf.shownFps(120, 120 * 4_000_000L))
        assertEquals(0, Perf.shownFps(0, 0))
        assertTrue(Perf.late(totalNs = 5_000_000, gpuNs = 28_000_000, deadlineNs = 8_333_333))
        assertTrue(Perf.late(totalNs = 12_000_000, gpuNs = 0, deadlineNs = 8_333_333))
        assertFalse(Perf.late(totalNs = 5_000_000, gpuNs = 4_000_000, deadlineNs = 8_333_333))
        val s = android.copy(fps = 35, drawnFps = 120, gpuMs = 28f, jank = 118)
        assertEquals(
            "CPU 12.3%（峰值 40%）· 35 帧/秒（交出 120 帧，GPU 来不及画）\n每帧间隔 16.7ms · GPU 28.0ms · 掉帧 118/秒\n内存 300MB · 启动 800ms · GPU 35%",
            Perf.line(s, desktop = false),
        )
        assertTrue(Perf.overlayText(s).startsWith("CPU 12%  35fps（交出120）"))
    }
}
