package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StorageRevealTest {
    @Test
    fun staggerStartsAndEndsOnTimeline() {
        // 第一个元素从 0 开始，最后一个在 1 结束
        assertEquals(0f, StorageReveal.stagger(0f, 0, 4, .55f))
        assertEquals(1f, StorageReveal.stagger(.55f, 0, 4, .55f))
        assertEquals(0f, StorageReveal.stagger(.44f, 3, 4, .55f))
        assertEquals(1f, StorageReveal.stagger(1f, 3, 4, .55f))
        // 中间时刻：前面的元素进度不小于后面的
        val t = .5f
        val ps = (0 until 4).map { StorageReveal.stagger(t, it, 4, .55f) }
        assertTrue(ps.zipWithNext().all { (a, b) -> a >= b }, "错峰顺序不对：$ps")
        // 单个元素直接跟随时间线，越界时夹住
        assertEquals(.3f, StorageReveal.stagger(.3f, 0, 1, .5f))
        assertEquals(1f, StorageReveal.stagger(2f, 2, 3, .5f))
        assertEquals(0f, StorageReveal.stagger(-1f, 0, 3, .5f))
    }

    @Test
    fun lerpLongLandsExactlyOnTarget() {
        val big = 37L * 1024 * 1024 * 1024 + 12345L
        assertEquals(0L, StorageReveal.lerpLong(0L, big, 0f))
        assertEquals(big, StorageReveal.lerpLong(0L, big, 1f))
        assertEquals(big, StorageReveal.lerpLong(0L, big, 1.08f))
        assertEquals(500L, StorageReveal.lerpLong(0L, 1000L, .5f))
        // 清理缓存后数字往下滚
        assertEquals(750L, StorageReveal.lerpLong(1000L, 500L, .5f))
        assertEquals(500L, StorageReveal.lerpLong(1000L, 500L, 1f))
    }
}
