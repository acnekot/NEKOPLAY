package cc.catsuki.nekoplay

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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

    @Test
    fun sungCharsFollowsWordTimeline() {
        val words = listOf(Word(1_000L, 400L, "是"), Word(1_400L, 400L, "难"), Word(1_800L, 400L, "过"))
        assertEquals(0, TaskbarLyric.sungChars(words, 900L))
        // 唱过一半才亮
        assertEquals(0, TaskbarLyric.sungChars(words, 1_100L))
        assertEquals(1, TaskbarLyric.sungChars(words, 1_250L))
        assertEquals(2, TaskbarLyric.sungChars(words, 1_800L))
        assertEquals(3, TaskbarLyric.sungChars(words, 5_000L))
    }

    @Test
    fun barFrameHighlightsWordsAndKeepsSungPartInView() {
        // 没有逐字：整行都算亮
        val plain = TaskbarLyric.barFrame("短句歌词", 20, null, 0L, 4000L, marquee = true)
        assertEquals("短句歌词", plain.text)
        assertEquals(4, plain.lit)
        assertTrue(!plain.karaoke)

        // 短句逐字：文字不变，亮的字数就是已唱字数
        val short = TaskbarLyric.barFrame("短句歌词", 20, 2, 0L, 4000L, marquee = true)
        assertEquals("短句歌词", short.text)
        assertEquals(2, short.lit)
        assertTrue(short.karaoke)

        // 超长句逐字：开头从头显示，唱到后面时窗口跟着走，正在唱的字仍在可见范围里
        val longLine = "「版权所有未经许可 不得商业翻唱或使用」"
        val head = TaskbarLyric.barFrame(longLine, 16, 0, 0L, 6000L, marquee = true)
        assertTrue(head.text.startsWith("「版权"))
        assertEquals(0, head.lit)
        val mid = TaskbarLyric.barFrame(longLine, 16, 14, 0L, 6000L, marquee = true)
        assertTrue(mid.lit in 1 until mid.text.length)
        assertTrue(longLine.substring(0, 14).endsWith(mid.text.substring(0, mid.lit)))
        val tail = TaskbarLyric.barFrame(longLine, 16, longLine.length, 0L, 6000L, marquee = true)
        assertTrue(tail.text.endsWith("使用」"))
        assertEquals(tail.text.length, tail.lit)

        // 关闭滚动：截断加省略号，亮的字数不超过保留的字
        val cut = TaskbarLyric.barFrame(longLine, 16, longLine.length, 0L, 6000L, marquee = false)
        assertTrue(cut.text.endsWith("…"))
        assertEquals(cut.text.length - 1, cut.lit)
    }

    @Test
    fun menuBarColorsNormalizeAndResetToDefault() {
        assertEquals("#AABBCC", TaskbarLyric.normalizeHex("abc"))
        assertEquals("#12AB34", TaskbarLyric.normalizeHex(" #12ab34 "))
        assertEquals("#8012AB34", TaskbarLyric.normalizeHex("8012ab34"))
        assertNull(TaskbarLyric.normalizeHex("#12AB3"))
        assertNull(TaskbarLyric.normalizeHex("#GGGGGG"))

        val rgba = TaskbarLyric.hexToRgba("#80FF0000")!!
        assertEquals(1.0, rgba[0])
        assertEquals(0.0, rgba[1])
        assertEquals(0.0, rgba[2])
        assertEquals(128 / 255.0, rgba[3])
        assertEquals(1.0, TaskbarLyric.hexToRgba("#00FF00")!![3])

        TaskbarLyric.updateSungColor("#ff5c8a")
        TaskbarLyric.updateUnsungColor("8e8e93")
        assertEquals("#FF5C8A", TaskbarLyric.sungColor)
        assertEquals("#8E8E93", TaskbarLyric.unsungColor)
        // 非法值不改动已有设置
        TaskbarLyric.updateSungColor("#12")
        assertEquals("#FF5C8A", TaskbarLyric.sungColor)

        TaskbarLyric.resetColors()
        assertEquals("", TaskbarLyric.sungColor)
        assertEquals("", TaskbarLyric.unsungColor)
    }
}
