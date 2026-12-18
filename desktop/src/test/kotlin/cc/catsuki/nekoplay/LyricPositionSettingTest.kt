package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 歌词停在哪、怎么对齐放在 设置 → 歌词，紧跟「歌词滚动样式」：切预设时能直接看到它们跟着变 */
class LyricPositionSettingTest {
    private val src = File("../shared/src/cc/catsuki/nekoplay/ui/screens")

    private fun lyricSection(): String {
        val s = File(src, "SettingsSections.kt").readText()
        val start = s.indexOf("fun LazyListScope.settingsLyricSection")
        assertTrue(start >= 0, "找不到歌词设置页")
        val end = s.indexOf("\n}\n", start)
        return s.substring(start, end)
    }

    @Test fun positionRowsLiveOnLyricPage() {
        val lyric = lyricSection()
        val style = lyric.indexOf("SetLine(\"歌词滚动样式\"")
        val rows = listOf("SetLine(\"当前句位置\"", "SetLine(\"歌词对齐\"", "SwitchRow(\"当前句指示条\"")
        val at = rows.map { lyric.indexOf(it) }
        rows.zip(at).forEach { (r, i) -> assertTrue(i > style, "$r 应当在歌词设置页里、歌词滚动样式下面") }
        assertTrue(at.zipWithNext().all { (a, b) -> a < b }, "顺序应当是 当前句位置 → 歌词对齐 → 当前句指示条")
        val size = lyric.indexOf("SetLine(\"歌词字号\"")
        assertTrue(at.last() < size, "位置相关选项应当排在歌词字号前面")
    }

    @Test fun layoutPageNoLongerHasLyricGroup() {
        val layout = File(src, "SettingsLayout.kt").readText()
        assertTrue("当前句位置" !in layout && "歌词对齐" !in layout && "歌词布局" !in layout, "布局页不应再放歌词位置")
    }

    @Test fun allFourAnchorsAndBothAlignsKept() {
        assertEquals(listOf("顶部", "保留上一句", "偏上", "居中"), LyricPref.ANCHORS)
        assertEquals(listOf("左对齐", "居中"), LyricPref.ALIGNS)
    }
}
