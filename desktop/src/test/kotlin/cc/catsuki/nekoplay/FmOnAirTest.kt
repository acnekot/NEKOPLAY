package cc.catsuki.nekoplay

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import cc.catsuki.nekoplay.mix.BeatGrid
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 私人 FM 的 ON AIR 红点：亮度曲线、跟着播放器位置闪、拖进度后对上、缓冲时不闪 */
@OptIn(ExperimentalCoroutinesApi::class)
class FmOnAirTest {
    @Test fun gridFindsTheLastBeat() {
        assertNull(BeatGrid.of(0f, 0f), "没测出节拍就没有拍子")
        val g = BeatGrid.of(120f, 300f)!!
        assertEquals(500f, g.beatMs)
        assertEquals(0f, g.since(300f)); assertEquals(0f, g.since(1_800f)); assertEquals(120f, g.since(1_920f))
        assertEquals(300f, g.since(100f), "第一拍之前也按同样的间隔往回推")
    }

    @Test fun brightestOnTheBeat() {
        for (bpm in listOf(60f, 98f, 128f, 185f)) {
            val beat = 60_000f / bpm
            assertEquals(1f, beatGlow(0f, beat), 1e-4f)
            assertEquals(1f, beatGlow(beat, beat), 1e-4f, "下一拍上又到顶，接得上")
            val curve = (0..beat.toInt()).map { beatGlow(it.toFloat(), beat) }
            assertTrue(curve.all { it in .25f..1f })
            assertTrue(curve.count { it < .3f } > 20, "两拍之间要暗下去，$bpm BPM")
        }
        assertEquals(1f, breathGlow(0)); assertEquals(.25f, breathGlow(900), 1e-4f); assertEquals(1f, breathGlow(1_800))
    }

    /** 虚拟时间里 60 帧一秒 */
    private class Frames(val scope: TestScope) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R { delay(16 - scope.currentTime % 16); return onFrame(scope.currentTime * 1_000_000) }
    }

    /** 跑 [ms] 毫秒，每毫秒记一次「播放位置 → 亮度」；[at] 把经过的时间换成播放位置，null = 还没打开 */
    private fun record(g: BeatGrid, ms: Int, at: (Long) -> Long?): List<Pair<Long?, Float>> {
        val out = ArrayList<Pair<Long?, Float>>()
        runTest {
            val glow = mutableFloatStateOf(1f)
            val job = launch(Frames(this)) { followBeat(glow, g) { at(currentTime) } }
            repeat(ms) { delay(1); out += at(currentTime) to glow.floatValue }
            job.cancel()
        }
        return out
    }

    private fun List<Pair<Long?, Float>>.peaks(): List<Long> = zipWithNext().filter { (a, b) -> a.second < .85f && b.second >= .85f }.map { it.second.first!! }

    @Test fun flashesWithTheSong() {
        val g = BeatGrid.of(124f, 210f)!!
        val peaks = record(g, 6_000) { 40_000 + it }.peaks()
        assertTrue(peaks.size in 12..13, "6 秒 124 BPM 该闪 12 下左右：$peaks")
        for (p in peaks) { val s = g.since(p.toFloat()); assertTrue(minOf(s, g.beatMs - s) < 40, "$p 离拍点 $s") }
    }

    @Test fun catchesUpAfterSeekAndSpeedChange() {
        val g = BeatGrid.of(100f, 0f)!!
        // 2 秒时往后跳 7.3 秒再多 170 毫秒，4 秒后按 1.05 倍速走
        val peaks = record(g, 8_000) { t -> if (t < 2_000) t else if (t < 4_000) t + 7_470 else 11_470 + ((t - 4_000) * 1.05f).toLong() }.peaks()
        for (p in peaks.filter { it > 9_470 + 700 }) { val s = g.since(p.toFloat()); assertTrue(minOf(s, g.beatMs - s) < 50, "$p 离拍点 $s") }
        assertTrue(peaks.count { it > 11_470 } >= 6, "变速后还在闪：$peaks")
    }

    @Test fun waitsWhileBuffering() {
        val g = BeatGrid.of(120f, 0f)!!
        val r = record(g, 4_000) { t -> if (t < 1_000) null else if (t < 2_500) 0L else t - 2_500 }
        // 位置停着时最多亮第一下
        assertTrue(r.subList(1_600, 2_400).all { it.second < .3f }, "缓冲时不闪")
        assertTrue(r.subList(2_600, 4_000).any { abs(it.second - 1f) < .1f }, "出声后接着闪")
    }
}
