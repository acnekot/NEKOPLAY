package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 插件的整页布局和悬浮窗里不用画界面就能查的部分：悬浮窗的内容和位置、换页面时的返回顺序 */
class PluginFrameTest {
    @BeforeTest fun setUp() = TestEnv.init()
    @AfterTest fun tearDown() = PluginFloats.drop("demo")

    @Test fun floatTakesOnlyItsOwnPages() {
        PluginFloats.put("demo", """{"title":"雨后的街角","sub":"3 人","cover":"file:///x","tone":"ok","status":"在线","open":"plugin:other/x"}""")
        val f = PluginFloats.shown(null)!!
        assertEquals("plugin:demo", f.open, "不能打开别的插件的页面"); assertNull(f.cover); assertEquals("3 人", f.brief)
        PluginFloats.put("demo", """{"title":"雨后的街角","sub":"3 人","tone":"bad","status":"掉线","open":"plugin:demo/room"}""")
        assertEquals(1, PluginFloats.items.size); assertEquals("掉线", PluginFloats.shown(Page.Settings)!!.brief)
        assertNull(PluginFloats.shown(Page.PluginPage("demo", "room")), "看着自己的页面时不显示")
        PluginFloats.put("demo", ""); assertNull(PluginFloats.shown(null))
    }

    @Test fun floatSticksToTheNearerSide() {
        val area = IntSize(400, 800); val me = IntSize(100, 50)
        assertEquals(FloatSpot(false, 0f), FloatSpot.of(Offset(100f, -30f), area, me))
        val s = FloatSpot.of(Offset(260f, 375f), area, me)
        assertEquals(FloatSpot(true, .5f), s); assertEquals(Offset(300f, 375f), s.at(area, me))
        // 窗口变小、放不下时不出界
        assertEquals(Offset(0f, 0f), s.at(IntSize(80, 40), me))
    }

    /** 拖到左边松手就贴左边；收起只剩灯和人数，再点展开；点内容打开它的页面 */
    @OptIn(ExperimentalTestApi::class)
    @Test fun floatDragsFoldsAndOpens() = runComposeUiTest {
        val nav = Nav(); val keep = FloatPref.spot; val small = FloatPref.small
        try {
            FloatPref.move(FloatSpot()); FloatPref.fold(false)
            PluginFloats.put("demo", """{"title":"雨后的街角","sub":"3 人","tone":"ok","status":"在线","open":"plugin:demo/room"}""")
            setContent { CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.size(400.dp, 800.dp)) { PluginFloatHost(100.dp, 140.dp) } } }
            val title = onNodeWithText("雨后的街角")
            waitForIdle(); val from = title.getUnclippedBoundsInRoot(); assertTrue(from.left > 150.dp && from.bottom < 660.dp, "$from")
            title.performTouchInput { down(center); repeat(12) { moveBy(Offset(-width / 5f, -20f)) }; up() }
            waitForIdle(); assertTrue(!FloatPref.spot.right && FloatPref.spot.y < .8f, "${FloatPref.spot}")
            assertTrue(title.getUnclippedBoundsInRoot().left < 120.dp); assertTrue(nav.stack.isEmpty(), "拖动不算点")
            onNodeWithContentDescription(tr("收起悬浮窗")).performClick(); waitForIdle()
            title.assertDoesNotExist(); onNodeWithText("3 人").performClick(); waitForIdle()
            title.performClick(); waitForIdle(); assertEquals<Page?>(Page.PluginPage("demo", "room"), nav.stack.lastOrNull()); title.assertDoesNotExist()
        } finally { FloatPref.move(keep); FloatPref.fold(small) }
    }

    @Test fun replaceDoesNotPileUpPages() {
        val nav = Nav(); val home = Page.PluginPage("demo"); val inner = Page.PluginPage("demo", "room")
        openPluginTarget(nav, "plugin:demo"); openPluginTarget(nav, "plugin:demo/room"); openPluginTarget(nav, "plugin:demo/room")
        assertEquals(listOf<Page>(home, inner), nav.stack.toList())
        nav.push(Page.Search); openPluginTarget(nav, "plugin:demo", replace = true)
        assertEquals(listOf<Page>(home), nav.stack.toList(), "前面开过就退回去")
        nav.stack.clear(); nav.push(inner); openPluginTarget(nav, "plugin:demo", replace = true)
        assertEquals(listOf<Page>(home), nav.stack.toList(), "没开过就原地换掉")
    }
}
