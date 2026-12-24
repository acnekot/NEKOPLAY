package cc.catsuki.nekoplay

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 滚轮滑行的物理部分：总距离、起步、连续滚、反向、帧率无关 */
class WheelGlideTest {
    /** 按 [hz] 走 [ms] 毫秒，返回每帧结束时累计滚了几格 */
    private fun WheelGlide.run(ms: Int, hz: Int = 60, from: Float = 0f, onFrame: (Float) -> Unit = {}): Float {
        var sum = from
        repeat(ms * hz / 1000) { sum += step(1f / hz); onFrame(sum) }
        return sum
    }

    @Test fun oneNotchStartsAtOnceAndEasesOut() {
        val g = WheelGlide().apply { push(1f) }
        val steps = ArrayList<Float>()
        var last = 0f
        g.run(400) { steps += it - last; last = it }
        assertTrue(steps[0] > .1f, "第一帧就走出去：${steps[0]}")
        assertTrue(steps.all { it >= 0f } && last <= 1f, "不回头、不越过目标：$last")
        val peak = steps.indexOf(steps.max())
        assertTrue(peak <= 3, "很快到最高速：第 $peak 帧")
        assertTrue(steps.drop(peak).zipWithNext().all { (a, b) -> b <= a }, "之后一路减速")
        assertTrue(WheelGlide().apply { push(1f) }.run(200) > .9f, "0.2 秒内走完九成")
        assertEquals(1f, last + g.finish(), 1e-4f, "总距离正好一格")
    }

    @Test fun nextNotchKeepsSpeed() {
        val g = WheelGlide()
        val steps = ArrayList<Float>()
        repeat(10) { g.push(1f); repeat(5) { steps += g.step(1f / 60) } }
        // 滚起来以后（跳过前 3 格），每一帧的速度都不掉到平均速度的一半以下
        val run = steps.drop(15)
        assertTrue(run.min() > run.average() * .5, "连续滚不停顿：最慢 ${run.min()}，平均 ${run.average()}")
        assertEquals(10f, steps.sum() + g.run(1000) + g.finish(), 1e-3f)
    }

    @Test fun reverseTurnsAroundAtOnce() {
        val g = WheelGlide()
        repeat(5) { g.push(1f) }
        repeat(3) { g.step(1f / 60) }
        g.push(-1f)
        assertTrue(g.step(1f / 60) < 0f, "下一帧就往回走")
        assertTrue(g.left >= -1f && g.left < 0f, "旧方向剩下的不再滚：${g.left}")
    }

    @Test fun sameCurveAtAnyFrameRate() {
        val at = listOf(60, 120, 240).map { hz -> WheelGlide().apply { push(3f) }.run(100, hz) }
        assertTrue(at.all { abs(it - at[0]) < 1e-3f }, "100 ms 时的位置：$at")
    }
}
