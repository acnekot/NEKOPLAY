package cc.catsuki.nekoplay

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** #148：播放页歌词旁按钮竖栏，触屏隐藏时点一下只呼出、不触发按钮；鼠标悬停照旧 */
@OptIn(ExperimentalTestApi::class, ExperimentalFoundationApi::class)
class SideRevealTest {
    private var clicks = 0

    /** 和播放页一样：外层套 sideReveal，里面是用 combinedClickable（Modifier.press 用的就是它）的按钮 */
    private fun androidx.compose.ui.test.ComposeUiTest.rail(s: SideReveal) = setContent {
        Box(Modifier.size(200.dp).testTag("rail").sideReveal(s)) {
            Box(Modifier.size(120.dp).testTag("btn").combinedClickable { clicks++ })
        }
    }

    @Test fun hiddenTouchTapOnlyReveals() = runComposeUiTest {
        val s = SideReveal(); rail(s)
        assertFalse(s.shown)
        onNodeWithTag("btn").performTouchInput { click() }
        waitForIdle()
        assertTrue(s.shown, "点一下应该呼出竖栏")
        assertEquals(0, clicks, "隐藏时的这一下不应触发按钮")
        onNodeWithTag("btn").performTouchInput { click() }
        waitForIdle()
        assertEquals(1, clicks, "显示后再点才执行按钮")
    }

    @Test fun hiddenTouchSwipeReveals() = runComposeUiTest {
        val s = SideReveal(); rail(s)
        onNodeWithTag("rail").performTouchInput { swipeUp() }
        waitForIdle()
        assertTrue(s.shown)
        assertEquals(0, clicks)
    }

    @Test fun alwaysShownTapRunsButton() = runComposeUiTest {
        val s = SideReveal().apply { alwaysShow = true }; rail(s)
        onNodeWithTag("btn").performTouchInput { click() }
        waitForIdle()
        assertEquals(1, clicks, "常驻（关掉自动隐藏）时直接执行按钮")
    }

    @Test fun mouseHoverRevealsAndClickRuns() = runComposeUiTest {
        val s = SideReveal(); rail(s)
        onNodeWithTag("btn").performMouseInput { moveTo(center) }
        waitForIdle()
        assertTrue(s.mouseNear, "鼠标靠近就显示")
        onNodeWithTag("btn").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(1, clicks, "鼠标点击照常执行按钮")
        onNodeWithTag("btn").performMouseInput { exit() }
        waitForIdle()
        assertFalse(s.shown, "鼠标离开就收起")
    }

    @Test fun touchRevealHidesAfterIdle() = runComposeUiTest {
        mainClock.autoAdvance = false
        lateinit var s: SideReveal
        setContent {
            s = rememberSideReveal(alwaysShow = false)
            Box(Modifier.size(200.dp).testTag("rail").sideReveal(s)) {
                Box(Modifier.size(120.dp).testTag("btn").combinedClickable { clicks++ })
            }
        }
        onNodeWithTag("btn").performTouchInput { click() }
        mainClock.advanceTimeBy(1000)
        assertTrue(s.shown)
        mainClock.advanceTimeBy(s.touchHoldMs + 500)
        assertFalse(s.shown, "触屏呼出后一段时间没碰就收起")
        assertEquals(0, clicks)
    }
}
