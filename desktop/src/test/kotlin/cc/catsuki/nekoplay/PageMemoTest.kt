package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import kotlinx.coroutines.awaitCancellation
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 子页面数据缓存：返回上一页时先显示上次的结果，不再整页回到 LOADING、图片重新加载 */
class PageMemoTest {
    private val keepNow = PageMemo.now

    @AfterTest fun tearDown() {
        PageMemo.now = keepNow
        PageMemo.clear()
    }

    @Test fun keepsRecentAndDropsOldest() {
        var t = 1_000L
        PageMemo.now = { t }
        PageMemo.put("a", "A")
        t += 500
        assertEquals("A", PageMemo.peek<String>("a"))
        assertEquals(500L, PageMemo.age("a"))
        repeat(PageMemo.MAX) { PageMemo.put("k$it", it) }
        assertNull(PageMemo.peek<String>("a"), "超出上限后最久没用的那份被丢掉")
        assertEquals(PageMemo.MAX - 1, PageMemo.peek<Int>("k${PageMemo.MAX - 1}"))
        assertNull(PageMemo.peek<String>("k1"), "类型对不上就当没有")
    }

    /** 第二次打开时接口还没回来：第一帧就该是上次的数据，接口失败也不清掉 */
    @Test fun secondVisitShowsCachedValueFirstFrame() {
        var seen: String? = "unset"
        fun frame(load: suspend () -> String) {
            val s = ImageComposeScene(100, 100) {
                val v = rememberPageData("memo-test", load = load).value
                seen = v
            }
            try { s.render(0); s.render(16_000_000) } finally { s.close() }
        }
        frame { "第一次" }
        assertEquals("第一次", seen)
        frame { awaitCancellation() }
        assertEquals("第一次", seen, "缓存当帧就有")
        frame { error("网络断了") }
        assertEquals("第一次", seen, "刷新失败留着旧的")
    }
}
