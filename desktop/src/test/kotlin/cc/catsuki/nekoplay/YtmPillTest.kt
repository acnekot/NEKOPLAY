package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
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
        val msg = "pill=$pill text=$text density=$density"
        assertTrue(pill.height <= with(density) { 44.dp.toPx() }, msg)
        assertTrue(abs(pill.center.y - text.center.y) <= with(density) { 2.dp.toPx() }, msg)
    }
}
