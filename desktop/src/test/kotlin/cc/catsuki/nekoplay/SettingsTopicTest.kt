package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 设置按主题放在一起，不按「是不是摆位置」拆开：
 * 歌词停在哪、怎么对齐在歌词页；仪表在哪显示和音频仪表在一起；评论区的几个选项放一组
 */
class SettingsTopicTest {
    private val src = File("../shared/src/cc/catsuki/nekoplay/ui/screens")
    // Windows 上检出是 CRLF，统一成 \n 再按行尾找段落
    private fun read(name: String) = File(src, name).readText().replace("\r\n", "\n")
    private val sections = read("SettingsSections.kt")
    private val layout = read("SettingsLayout.kt")
    private val screen = read("SettingsScreen.kt")

    private fun block(text: String, from: String, to: String): String {
        val start = text.indexOf(from)
        assertTrue(start >= 0, "找不到 $from")
        val end = text.indexOf(to, start + from.length)
        assertTrue(end > start, "找不到 $to")
        return text.substring(start, end)
    }

    @Test fun lyricPositionRowsLiveOnLyricPage() {
        val lyric = block(sections, "fun LazyListScope.settingsLyricSection", "\n}\n")
        val style = lyric.indexOf("SetLine(\"歌词滚动样式\"")
        val rows = listOf("SetLine(\"当前句位置\"", "SetLine(\"歌词对齐\"", "SwitchRow(\"当前句指示条\"")
        val at = rows.map { lyric.indexOf(it) }
        rows.zip(at).forEach { (r, i) -> assertTrue(i > style, "$r 应当在歌词设置页里、歌词滚动样式下面") }
        assertTrue(at.zipWithNext().all { (a, b) -> a < b }, "顺序应当是 当前句位置 → 歌词对齐 → 当前句指示条")
        assertTrue(at.last() < lyric.indexOf("SetLine(\"歌词字号\""), "位置相关选项应当排在歌词字号前面")
        assertTrue("SetLine(\"当前句位置\"" !in layout && "SetLine(\"歌词对齐\"" !in layout && "歌词布局" !in layout, "布局页不应再放歌词位置")
    }

    @Test fun allFourAnchorsAndBothAlignsKept() {
        assertEquals(listOf("顶部", "保留上一句", "偏上", "居中"), LyricPref.ANCHORS)
        assertEquals(listOf("左对齐", "居中"), LyricPref.ALIGNS)
    }

    @Test fun meterPlacesSitWithAudioMeters() {
        val play = block(screen, "\"play\" -> {", "\"storage\" -> {")
        val meters = play.indexOf("NavRow(\"音频仪表\"")
        listOf("桌面仪表条", "播放页仪表带", "迷你播放条波形").forEach {
            assertTrue(play.indexOf("SwitchRow(\"$it\"") > meters, "$it 应当跟在音频仪表下面")
        }
        assertTrue("SwitchRow(\"播放页仪表带\"" !in layout && "SwitchRow(\"迷你播放条波形\"" !in layout, "布局页不应再放仪表开关")
    }

    @Test fun commentOptionsAreOneGroup() {
        val group = block(layout, "Group(tr(\"评论区\"))", "Group(tr(\"其他布局\"))")
        listOf("SwitchRow(\"上滑打开评论区\"", "CommentBgSettings()", "CommentReplySettings()", "CommentEnterSettings()").forEach {
            assertTrue(it in group, "$it 应当在评论区这一组")
        }
        assertTrue("CommentBgSettings()" !in sections && "CommentEnterSettings()" !in sections, "外观页不应再放评论区选项")
    }
}
