package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** YT Music 歌词页的「翻译」按钮：胶囊不高过 44dp，图标和字在胶囊里上下居中 */
@OptIn(ExperimentalTestApi::class)
class YtmPillTest {
    @AfterTest fun tearDown() { I18n.set(I18n.AUTO) }

    @Test fun translatePillCentered() = runComposeUiTest {
        TestEnv.init()
        I18n.set(I18n.ZH_CN)
        val lines = listOf("街灯一盏一盏亮起来" to "One by one", "雨停在你走过的转角" to "The rain stops").mapIndexed { i, (a, b) -> LyricLine(i * 6_000L, a, b) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, "yp0", lines)
        val t = Track("yp0", "雨后的街角", "林间", "专辑", 180_000L, "")
        setContent {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav()) {
                Box(Modifier.size(412.dp, 892.dp)) { YtmLyricsPage(t, PlayState(queue = listOf(t), index = 0), false, 0.dp) {} }
            }
        }
        waitForIdle()
        val pill = onNodeWithText("翻译").fetchSemanticsNode().boundsInRoot
        val text = onNodeWithText("翻译", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val msg = "pill=$pill text=$text density=$density tree=" + onRoot(useUnmergedTree = true).printToString(maxDepth = 40)
        assertTrue(pill.height in with(density) { 36.dp.toPx() }..with(density) { 44.dp.toPx() }, msg)
        assertTrue(abs(pill.center.y - text.center.y) <= with(density) { 2.dp.toPx() }, msg)
    }

    /** 真的播放页里切到歌词页：「翻译」只有一个，字在胶囊中间 */
    @Test fun translatePillCenteredInPlayer() = runComposeUiTest {
        TestEnv.init()
        I18n.set(I18n.ZH_CN)
        val lines = listOf("街灯一盏一盏亮起来" to "One by one", "雨停在你走过的转角" to "The rain stops").mapIndexed { i, (a, b) -> LyricLine(i * 6_000L, a, b) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, "yq0", lines)
        val t = Track("yq0", "雨后的街角", "林间", "专辑", 180_000L, "")
        val keep = Engine.state.value
        Engine.state.value = PlayState(queue = listOf(t), index = 0, playing = true)
        PlayerLayout.setStyle(3)
        try {
            val nav = Nav().apply { player = true; lyrics = true }
            setContent {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.size(412.dp, 892.dp)) { PlayerOverlay() }
                }
            }
            mainClock.advanceTimeBy(2_000)
            waitForIdle()
            val texts = onAllNodesWithText("翻译", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            val pills = onAllNodesWithText("翻译").fetchSemanticsNodes().map { it.boundsInRoot }
            val msg = "texts=$texts pills=$pills"
            assertTrue(texts.size == 1 && pills.size == 1, msg)
            assertTrue(pills[0].height in with(density) { 36.dp.toPx() }..with(density) { 44.dp.toPx() }, msg)
            assertTrue(abs(pills[0].center.y - texts[0].center.y) <= with(density) { 2.dp.toPx() }, msg)
        } finally { Engine.state.value = keep; PlayerLayout.setStyle(0) }
    }
}
