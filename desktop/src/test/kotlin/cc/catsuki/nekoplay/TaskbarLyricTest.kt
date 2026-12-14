package cc.catsuki.nekoplay

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TaskbarLyricTest {
    private val song = Track("p:1", "少一点天份", "孙盛希 (Shi Shi)", "Album", 240_000L, null)
    private val lines = listOf(
        LyricLine(10_000L, "是难过 是孤独", "It is sadness and loneliness"),
        LyricLine(18_000L, "还是接着下一个", "Still moving on to the next"),
    )

    @BeforeTest
    fun setUp() {
        TestEnv.init()
        TaskbarLyric.updateOn(false)
        TaskbarLyric.updateFallbackTitle(true)
        TaskbarLyric.updateShowTr(false)
        TaskbarLyric.updateMarquee(true)
    }

    @Test
    fun showsTrackTitleDuringIntroAndSwitchesToLyricLines() {
        // 前奏（尚未到达首句时间戳）显示「歌名 - 歌手」
        val intro = TaskbarLyric.pickDisplay(song, lines, 3_000L, preferTr = false, useFallback = true)
        assertEquals("少一点天份 - 孙盛希 (Shi Shi)", intro.first)

        // 到达第一句后显示歌词
        val first = TaskbarLyric.pickDisplay(song, lines, 12_000L, preferTr = false, useFallback = true)
        assertEquals("是难过 是孤独", first.first)
        assertEquals("It is sadness and loneliness", first.second)

        // 优先译文
        val trFirst = TaskbarLyric.pickDisplay(song, lines, 12_000L, preferTr = true, useFallback = true)
        assertEquals("It is sadness and loneliness", trFirst.first)

        // 关闭无歌词兜底时前奏返回空串
        val hidden = TaskbarLyric.pickDisplay(song, emptyList(), 3_000L, preferTr = false, useFallback = false)
        assertEquals("", hidden.first)
    }

    @Test
    fun marqueeScrollsLongLinesAndKeepsShortLinesIntact() {
        assertEquals("短句歌词", TaskbarLyric.marqueeWindow("短句歌词", 20, 1000L, 4000L, enabled = true))

        val longLine = "「版权所有未经许可 不得商业翻唱或使用」"
        val start = TaskbarLyric.marqueeWindow(longLine, 16, 0L, 6000L, enabled = true)
        val end = TaskbarLyric.marqueeWindow(longLine, 16, 6000L, 6000L, enabled = true)
        assertTrue(start.startsWith("「版权"))
        assertTrue(end.endsWith("使用」"))
        assertTrue(start != end)

        // 关闭滚动时截断并加省略号
        val truncated = TaskbarLyric.marqueeWindow(longLine, 16, 3000L, 6000L, enabled = false)
        assertTrue(truncated.endsWith("…"))
    }
}
