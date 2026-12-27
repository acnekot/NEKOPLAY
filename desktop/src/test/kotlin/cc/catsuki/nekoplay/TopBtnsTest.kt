package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 播放页 / 歌词页右上角的按钮：默认是「译」，长按能换成别的，换下来的不会丢 */
@OptIn(ExperimentalTestApi::class)
class TopBtnsTest {
    @BeforeTest fun setUp() { TestEnv.init(); I18n.set(I18n.ZH_CN); PlayerLayout.reset(false) }

    @AfterTest fun tearDown() { PlayerLayout.reset(false); I18n.set(I18n.AUTO) }

    private fun track(id: String, tr: Boolean): Track {
        val lines = List(6) { LyricLine(it * 6_000L, "line $it", if (tr) "tr $it" else null) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, id, lines)
        return Track(id, "雨后的街角", "林间", "专辑", 180_000L, "")
    }

    @Test fun swapKeepsEveryButton() {
        PlayerLayout.swap(false, "tr", "like")
        assertEquals("top" to "title", PlayerLayout.slotOf(false, "like") to PlayerLayout.slotOf(false, "tr"))
        PlayerLayout.load()
        assertEquals("top", PlayerLayout.slotOf(false, "like"), "存得住")
        PlayerLayout.swap(false, "like", "card")
        assertEquals("top" to "hide", PlayerLayout.slotOf(false, "card") to PlayerLayout.slotOf(false, "like"), "原来没显示的换上来，换下来的改成不显示")
        assertEquals("title", PlayerLayout.slotOf(false, "tr"))
    }

    /** 点一下照样开关译文；长按弹选择、不算点；挑一个就换上 */
    @Test fun longPressPicksAnother() = runComposeUiTest {
        val t = track("tb1", true); val nav = Nav(); var taps = 0
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.size(412.dp, 892.dp)) { SpLyricsPage(t, PlayState(queue = listOf(t), index = 0), true, 0.dp, 0.dp) { taps++ } }
            }
        }
        waitForIdle()
        onNodeWithText("译").performClick(); waitForIdle()
        assertEquals(1, taps); assertNull(nav.sheet)
        onNodeWithText("译").performTouchInput { longClick() }; waitForIdle()
        assertEquals(1, taps, "长按不算点")
        val sheet = assertNotNull(nav.sheet)
        assertEquals(listOf("歌词翻译"), sheet.items.filter { it.on }.map { it.label })
        sheet.items.first { it.label == "喜欢" }.run(); nav.sheet = null; waitForIdle()
        assertTrue(onAllNodesWithText("译").fetchSemanticsNodes().isEmpty(), "右上角不再是翻译")
        assertEquals("top", PlayerLayout.slotOf(false, "like"))
        // 换上的按钮也能再换，电脑上右键也行
        onRoot().performMouseInput { rightClick(Offset(384.dp.toPx(), 28.dp.toPx())) }; waitForIdle()
        assertEquals(listOf("喜欢"), assertNotNull(nav.sheet).items.filter { it.on }.map { it.label })
    }

    /** 没译文时不画「译」，但那一格长按还能换 */
    @Test fun emptyCornerStillOpensPicker() = runComposeUiTest {
        val t = track("tb2", false); val nav = Nav()
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.size(412.dp, 892.dp)) { SpLyricsPage(t, PlayState(queue = listOf(t), index = 0), true, 0.dp, 0.dp) {} }
            }
        }
        waitForIdle()
        assertTrue(onAllNodesWithText("译").fetchSemanticsNodes().isEmpty())
        onRoot().performTouchInput { longClick(Offset(384.dp.toPx(), 28.dp.toPx())) }; waitForIdle()
        assertNotNull(nav.sheet)
    }

    /** 旧布局里顶栏的设备按钮拿掉一次；用户自己再放回去就留着，宽屏那套不动 */
    @Test fun deviceLeavesThePhoneTopBarOnce() {
        val ui = Plat.prefs("ui")
        val pc = PlayerLayout.pc
        try {
            ui.edit().putString("lay_phone", "top=device,tr;title=like;left=mode,sleep;right=more,comment,queue").putBoolean("lay_dev", true).remove("lay_dev_top").apply()
            PlayerLayout.load()
            assertEquals(listOf("tr"), PlayerLayout.keys(false, "top"))
            assertEquals("hide", PlayerLayout.slotOf(false, "device"), "还能在设置里放回来")
            assertEquals(pc, PlayerLayout.pc)
            PlayerLayout.swap(false, "tr", "device")
            PlayerLayout.load()
            assertEquals(listOf("device"), PlayerLayout.keys(false, "top"))
        } finally { ui.edit().putBoolean("lay_dev_top", true).apply() }
    }

    /** 标题按整行居中，右边放几个按钮都不会挤偏；放不下才往空的那边让 */
    @Test fun titleStaysInTheMiddle() = runComposeUiTest {
        var btns by mutableIntStateOf(1); var title by mutableIntStateOf(100)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.width(400.dp)) {
                    TopRow(Modifier.fillMaxWidth().height(48.dp), start = { Box(Modifier.size(44.dp)) },
                        title = { Box(Modifier.testTag("title").size(title.dp, 20.dp)) },
                        end = { repeat(btns) { Box(Modifier.testTag("b$it").size(44.dp)) } })
                }
            }
        }
        fun x(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        for (n in 1..3) {
            btns = n; waitForIdle()
            assertEquals(200f, x("title").center.x, "右边 $n 个按钮")
            assertEquals(400f, x("b${n - 1}").right)
        }
        title = 260; waitForIdle()
        assertEquals(400f - 3 * 44f, x("title").right, "太长时贴着按钮，不盖上去")
    }
}
