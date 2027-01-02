package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 桌面端非重构交互优化：侧栏历史栈、区间连选、快捷键扩展与悬停不遮时长 */
class DesktopInteractionPolishTest {
    private val keepNav = Keys.nav
    private val keepState = Engine.state.value

    @BeforeTest fun setUp() {
        TestEnv.init()
        Screen.wide = true
    }

    @AfterTest fun tearDown() {
        Keys.nav = keepNav
        Engine.state.value = keepState
        Screen.wide = false
    }

    @Test fun switchRootPreservesBackAndForwardHistory() {
        val nav = Nav()
        val plA = Page.Detail("pl", "a", "歌单 A")
        val artB = Page.Artist("b", "歌手 B")
        val plC = Page.Detail("pl", "c", "歌单 C")

        assertFalse(nav.canPageBack)
        assertFalse(nav.canForward)

        // 主页 → 曲库 → 歌单 A → 歌手 B → 侧栏切到歌单 C
        nav.switchRoot(targetTab = 1)
        assertEquals(1, nav.tab)
        assertTrue(nav.stack.isEmpty())
        assertTrue(nav.canPageBack)

        nav.switchRoot(page = plA)
        nav.push(artB)
        nav.switchRoot(page = plC)
        // 重复点当前同一项不写入冗余历史
        nav.switchRoot(page = plC)
        assertEquals(listOf(plC), nav.stack.toList())

        // 后退 1：恢复到 歌单 A → 歌手 B
        assertTrue(nav.back())
        assertEquals(listOf(plA, artB), nav.stack.toList())
        assertTrue(nav.canForward)

        // 前进：回到 歌单 C
        assertTrue(nav.goForward())
        assertEquals(listOf(plC), nav.stack.toList())
        assertFalse(nav.canForward)

        // 一路后退到底：歌单 C → [歌单 A, 歌手 B] → [歌单 A] → 曲库 → 主页
        assertTrue(nav.back())
        assertEquals(listOf(plA, artB), nav.stack.toList())
        assertTrue(nav.back())
        assertEquals(listOf(plA), nav.stack.toList())
        assertTrue(nav.back())
        assertEquals(1, nav.tab)
        assertTrue(nav.stack.isEmpty())
        assertTrue(nav.back())
        assertEquals(0, nav.tab)
        assertTrue(nav.stack.isEmpty())
        assertFalse(nav.back())

        // 从主页一路前进：主页 → 曲库 → 歌单 A
        assertTrue(nav.goForward())
        assertEquals(1, nav.tab)
        assertTrue(nav.goForward())
        assertEquals(listOf(plA), nav.stack.toList())
    }

    @Test fun applyRangeSelectionSupportsSingleAndShiftRange() {
        val tracks = (0..5).map { Track("id$it", "Song $it", "Artist", "Album", 180_000, null) }

        val (s1, a1) = applyRangeSelection(tracks, emptySet(), null, 1, shift = false)
        assertEquals(setOf("id1"), s1)
        assertEquals(1, a1)

        // 向下 Shift 连选 1..4，保留锚点 1
        val (s2, a2) = applyRangeSelection(tracks, s1, a1, 4, shift = true)
        assertEquals(setOf("id1", "id2", "id3", "id4"), s2)
        assertEquals(1, a2)

        // 反向 Shift 连选 1..0，保留锚点 1
        val (s3, a3) = applyRangeSelection(tracks, s2, a2, 0, shift = true)
        assertEquals(setOf("id0", "id1", "id2", "id3", "id4"), s3)
        assertEquals(1, a3)

        // 取消勾选单项，更新锚点
        val (s4, a4) = applyRangeSelection(tracks, s3, a3, 2, shift = false)
        assertFalse("id2" in s4)
        assertEquals(2, a4)
    }

    @Test fun ctrlKSlashAndCtrlCommaWorkCleanly() {
        val nav = Nav()
        Keys.nav = nav

        val pl = Page.Detail("pl", "x", "测试歌单")
        nav.push(pl)

        // 歌单内按 / 开启页内筛选，再按 / 进全站搜索
        assertTrue(Keys.handlePlain(Key.Slash))
        assertTrue(nav.pageFilterOn)
        assertEquals(pl, nav.stack.last())

        assertTrue(Keys.handleCtrl(Key.K, ctrl = true))
        assertEquals(Page.Search, nav.stack.last())

        // Ctrl+, 打开设置不清空下方歌单栈，按返回可回原页
        nav.pop()
        assertTrue(Keys.handleCtrl(Key.Comma, ctrl = true))
        assertEquals(Page.Settings, nav.stack.last())
        assertTrue(nav.back())
        assertEquals(pl, nav.stack.last())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun desktopTrackHoverKeepsDurationVisible() = runDesktopComposeUiTest(600, 120) {
        val nav = Nav()
        val t = Track("hov1", "Midnight Frequency", "Kuroi", "Signal", 222_000, null)
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.width(560.dp).padding(horizontal = 16.dp)) {
                    TrackRow(t, false, onLong = { trackActions(nav, t) }) {}
                }
            }
        }
        onNodeWithText("03:42").assertIsDisplayed()
        onRoot().performMouseInput { moveTo(Offset(260f, 32f)) }
        waitForIdle()
        // 悬停后时长依然可见，不被替换成透明
        onNodeWithText("03:42").assertIsDisplayed()
    }
}
