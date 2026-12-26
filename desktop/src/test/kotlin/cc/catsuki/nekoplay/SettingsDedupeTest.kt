package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 设置项不重复：同一个标题只在一个地方出现；分词典合进总词典时不能改掉别处已有的译文 */
class SettingsDedupeTest {
    private val src = File("../shared/src/cc/catsuki/nekoplay")
    private val pages = listOf("ui/screens/SettingsScreen.kt", "ui/screens/SettingsSections.kt", "ui/screens/SettingsLayout.kt",
        "ui/screens/NotifyButtonsSetting.kt", "ui/DeskLyric.kt")

    @Test fun eachSettingTitleAppearsOnce() {
        val re = Regex("""(SetLine|NavRow|SwitchRow)\(\s*"([^"]+)"""")
        val titles = pages.flatMap { f -> re.findAll(File(src, f).readText()).map { it.groupValues[2] }.toList() }
        assertTrue(titles.size > 40, "没扫到设置项：${titles.size}")
        val dup = titles.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertTrue(dup.isEmpty(), "这些设置项出现了不止一次：$dup")
    }

    @Test fun darkModeIsOneRow() {
        val look = File(src, "ui/screens/SettingsSections.kt").readText()
        assertTrue("SwitchRow(\"跟随系统\"" !in look, "跟随系统应当并进深色模式那一行")
    }

    @Test fun subDictsDoNotOverrideEachOther() {
        assertEquals("Follow System", I18nDict.en["跟随系统"])
        assertEquals("Lyric Alignment", I18nDict.en["歌词对齐"])
        assertEquals("システムに従う", I18nDict.ja["跟随系统"])
        val en = listOf(I18nPluginDict.en, I18nPlayerDict.en, I18nNotifyDict.en, I18nMixDict.en, I18nMixSetDict.en, I18nSettingsDict.en)
        val ja = listOf(I18nPluginDict.ja, I18nPlayerDict.ja, I18nNotifyDict.ja, I18nMixDict.ja, I18nMixSetDict.ja, I18nSettingsDict.ja)
        for (group in listOf(en, ja)) for (i in group.indices) for (j in i + 1 until group.size) {
            val clash = group[i].keys.filter { it in group[j] && group[i][it] != group[j][it] }
            assertTrue(clash.isEmpty(), "两个分词典给同一句不同的译文：$clash")
        }
    }
}
