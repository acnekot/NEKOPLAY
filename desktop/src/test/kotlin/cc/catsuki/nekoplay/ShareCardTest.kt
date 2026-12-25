package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 歌词分享合成一个以后：两边原来能做的事都还在；顶栏最边上那一格按设置换 */
@OptIn(ExperimentalTestApi::class)
class ShareCardTest {
    private val keep = Engine.state.value
    private val keepPos = Engine.position.value
    private val nav = Nav()
    private val texts = listOf("作词：林间", "街灯一盏一盏亮起来", "雨停在你走过的转角", "我把伞留在了门口", "等风把云吹散", "就能看见你说的那片海", "潮水一遍遍退回去", "把脚印也带走", "夜色慢慢落下来", "归途还很远")
    private val lines = texts.mapIndexed { i, s -> LyricLine(i * 5_000L, s, "line $i".takeIf { i > 0 }) }
    private val song = Track("share1", "雨后/的街角?", "林间", "雨季", 180_000, null)
    private val pictures get() = File(System.getProperty("user.home"), "Pictures/NEKOPLAY")

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init(); I18n.set(I18n.ZH_CN); PlayerLayout.setStyle(0); Screen.wide = false
        put(song.id, lines)
        Engine.state.value = PlayState(listOf(song), 0, queueGen = -9)
        Engine.position.value = 11_000L
    }

    @AfterTest fun tearDown() {
        UiPref.cornerMenu = false; UiPref.playerCorner = 0; UiPref.save()
        Features.set("card", true); PlayerLayout.setStyle(0); Screen.wide = false
        Engine.state.value = keep; Engine.position.value = keepPos; I18n.set(I18n.AUTO)
    }

    private fun put(id: String, ls: List<LyricLine>) {
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, id, ls)
    }

    @Test fun picksThreeSungLinesFromNow() {
        assertEquals(listOf(1, 2, 3), sharePicks(lines, 0), "开头的作词不算")
        assertEquals(listOf(2, 3, 4), sharePicks(lines, 11_000))
        assertEquals(listOf(9), sharePicks(lines, 999_000))
        assertEquals(emptyList(), sharePicks(lines.take(1), 0)); assertEquals(emptyList(), sharePicks(emptyList(), 0))
    }

    @Test fun textAndFileName() {
        assertEquals("街灯一盏一盏亮起来\nline 1\n雨后/的街角? — 林间", shareText(song, lines.subList(1, 2), true))
        assertEquals("街灯一盏一盏亮起来\n雨后/的街角? — 林间", shareText(song, lines.subList(1, 2), false))
        assertEquals("雨后/的街角? — 林间", shareText(song, emptyList(), true))
        assertEquals("NEKOPLAY_雨后_的街角__7", shareFileName(song, 7))
    }

    private fun panel(t: Track = song, wide: Boolean = false, body: ComposeUiTest.() -> Unit) = runComposeUiTest {
        nav.share = t
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.size(if (wide) 1000.dp else 412.dp, if (wide) 700.dp else 860.dp)) { SharePanel(wide) }
            }
        }
        waitForIdle(); mainClock.advanceTimeBy(900); waitForIdle()
        body()
    }

    /** 第 [i] 句那一行；先滚过去，字体高一点的系统上后面几行不在屏幕里 */
    private fun ComposeUiTest.row(i: Int): SemanticsNodeInteraction {
        onNode(hasScrollToIndexAction()).performScrollToIndex(i); waitForIdle()
        return onNode(hasText(texts[i]) and isSelectable())
    }

    @Test fun ticksUpToEightLines() = panel {
        row(2).assertIsSelected(); row(3).assertIsSelected(); row(4).assertIsSelected(); row(1).assertIsNotSelected()
        row(3).performClick(); waitForIdle(); row(3).assertIsNotSelected()
        for (i in listOf(1, 3, 5, 6, 7, 8)) { row(i).performClick(); waitForIdle(); row(i).assertIsSelected() }
        assertNull(nav.toast)
        row(9).performClick(); waitForIdle()
        row(9).assertIsNotSelected(); assertEquals("最多 $SHARE_MAX 句", nav.toast, "第九句勾不上")
    }

    /** 两种样子各自能换颜色，歌词 / 歌曲、翻译都能切；存下来的图固定 1080 宽，海报是 9:16 */
    @Test fun savesBothStylesAtFixedSize() = panel(wide = true) {
        pictures.deleteRecursively()
        fun save(): Image {
            val had = pictures.list().orEmpty().size
            onNodeWithText("保存图片").performClick()
            waitUntil(timeoutMillis = 15_000) { nav.toast != null && pictures.list().orEmpty().size > had }
            assertTrue(nav.toast!!.startsWith("已保存到"), nav.toast)
            nav.toast = null
            Thread.sleep(1100) // 文件名带秒数，隔一秒免得盖掉上一张
            return Image.makeFromEncoded(pictures.listFiles()!!.maxBy { it.lastModified() }.readBytes())
        }
        val lyric = save(); assertEquals(CARD_PX, lyric.width)
        onNodeWithText("翻译").performClick(); waitForIdle()
        val noTr = save(); assertTrue(noTr.width == CARD_PX && noTr.height < lyric.height, "关掉翻译，卡片变矮")
        onNodeWithText("歌曲").performClick(); waitForIdle()
        assertTrue(save().height < noTr.height, "只放歌曲信息")
        onNodeWithText("Spotify").performClick(); waitForIdle()
        onNodeWithContentDescription("渐变").performClick(); waitForIdle()
        save().let { assertEquals(CARD_PX to CARD_PX * 16 / 9, it.width to it.height) }
        onNodeWithText("歌词").performClick(); waitForIdle()
        save().let { assertEquals(CARD_PX to CARD_PX * 16 / 9, it.width to it.height) }
    }

    /** 没有歌词的歌、播客：只有歌曲信息那张 */
    @Test fun worksWithoutLyrics() {
        put("share2", emptyList())
        panel(Track("share2", "一期播客", "电台", "", 60_000, null)) {
            assertTrue(onAllNodesWithText("歌词").fetchSemanticsNodes().isEmpty())
            onNodeWithText("歌曲").assertExists(); onNodeWithText("保存图片").assertExists(); onNodeWithText("NO LYRICS").assertExists()
        }
    }

    @Test fun cornerFollowsPlayerAndSettings() {
        assertEquals(Corner.SETTINGS, cornerOf(player = false, canShare = true))
        assertEquals(Corner.SHARE, cornerOf(player = true, canShare = true), "播放页里默认是分享")
        assertEquals(Corner.NONE, cornerOf(player = true, canShare = false))
        UiPref.playerCorner = 1; UiPref.cornerMenu = true; UiPref.save()
        UiPref.playerCorner = 0; UiPref.cornerMenu = false; UiPref.load()
        assertTrue(UiPref.playerCorner == 1 && UiPref.cornerMenu, "存得住")
        assertEquals(Corner.NONE, cornerOf(player = true, canShare = true)); assertEquals(Corner.SETTINGS, cornerOf(player = false, canShare = true))
    }

    @Test fun cornerOpensSettingsThenShare() = runComposeUiTest {
        setContent { CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.size(300.dp, 60.dp)) { TopActions(44.dp, 22.dp, 34.dp) } } }
        fun settle() { waitForIdle(); mainClock.advanceTimeBy(900); waitForIdle() }
        settle()
        for (icon in listOf(false, true)) {
            runOnIdle { UiPref.cornerMenu = icon }; settle()
            assertEquals(if (icon) 0 else 1, onAllNodesWithText("猫").fetchSemanticsNodes().size)
            onNodeWithContentDescription("设置").performClick(); settle()
            assertEquals(listOf<Page>(Page.Settings), nav.stack.toList(), "头像和菜单图标都直接进设置"); nav.stack.clear()
        }
        runOnIdle { nav.player = true }; settle()
        assertTrue(onAllNodesWithContentDescription("设置").fetchSemanticsNodes().isEmpty())
        onNodeWithContentDescription("分享").performClick(); settle()
        assertEquals(song, nav.share); assertTrue(nav.player && nav.stack.isEmpty())
        runOnIdle { nav.share = null; Features.set("card", false) }; settle()
        assertTrue(onAllNodesWithContentDescription("分享").fetchSemanticsNodes().isEmpty(), "歌词卡片功能关掉就不显示")
    }

    /** 已经在设置里时回到设置首页，连着点也只有一层；从别的页面点，按返回还能回去 */
    @Test fun cornerNeverStacksSettings() {
        val list = Page.Detail("pl", "1", "歌单")
        nav.push(list); nav.openSettings(); nav.openSettings()
        assertEquals(listOf(list, Page.Settings), nav.stack.toList())
        nav.push(Page.SetSub("look")); nav.push(Page.Background); nav.openSettings()
        assertEquals(listOf(list, Page.Settings), nav.stack.toList())
        assertTrue(nav.back()); assertEquals(listOf<Page>(list), nav.stack.toList())
    }

    /** 下拉菜单删掉以后，里面的「我的主页」和「登录」在设置最上面都有 */
    @Test fun settingsKeepsWhatTheMenuHad() {
        val keepProfile = Store.profile.value
        try {
            runComposeUiTest {
                fun shows(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
                setContent { CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.size(412.dp, 760.dp)) { SettingsPage() } } }
                runOnIdle { Store.profile.value = Profile("9", "好奇猫", "") }
                waitUntil(timeoutMillis = 8_000) { shows("好奇猫") }
                onNodeWithText("好奇猫").performClick(); waitForIdle()
                assertEquals(listOf<Page>(Page.User("9", "好奇猫")), nav.stack.toList()); nav.stack.clear()
                // 导入音源会重新查一遍账号，放在后面
                runBlocking {
                    Plugins.importAll("""
                        // @id cornerout
                        // @name 乙音源
                        // @version 1.0.0
                        // @api 4
                        nk.register({ setCookie(c) { return { ok: true }; }, search() { return { items: [], total: 0 }; } });
                    """.trimIndent())
                }
                waitUntil(timeoutMillis = 8_000) { shows("乙音源") && shows("登录") }
                onAllNodesWithText("登录")[0].performClick(); waitForIdle()
                assertTrue(nav.stack.single() is Page.PluginLogin)
            }
        } finally { Store.profile.value = keepProfile; Plugins.delete("cornerout") }
    }
}
