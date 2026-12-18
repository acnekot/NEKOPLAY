package cc.catsuki.nekoplay

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopRenderTest {
    @Test fun cachedBackdropCropsAndAppliesAlphaOnce() {
        val source = ImageBitmap(100, 50)
        Canvas(source).apply {
            drawRect(0f, 0f, 50f, 50f, Paint().apply { color = Color.Red })
            drawRect(50f, 0f, 100f, 50f, Paint().apply { color = Color.Blue })
        }
        val pixels = rasterBackdrop(source, IntSize(80, 80), 1.5f, .25f, 0f, .42f).toPixelMap()
        assertTrue(pixels[53, 40].red > .9f && pixels[65, 40].blue > .9f)
        assertEquals(.42f, pixels[40, 40].alpha, .01f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun longLyricsJumpAndWheelBrowse() = runComposeUiTest {
        TestEnv.init()
        val keep = LyricPref.idleBackMs
        val anchor = LyricPref.anchor
        LyricPref.anchor = 0
        LyricPref.idleBackMs = 180
        val index = mutableIntStateOf(1500)
        val list = LazyListState()
        val lines = List(3000) { LyricLine(it * 4000L, "Line $it", "Translation") }
        fun currentVisible() = list.layoutInfo.visibleItemsInfo.any { it.index == index.intValue }
        try {
            setContent {
                CompositionLocalProvider(LocalPal provides Dark) {
                    DesktopLyrics(lines, index.intValue, true, 0L, null, 20, list)
                }
            }
            waitForIdle()
            assertTrue(currentVisible())
            val before = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
            mainClock.autoAdvance = false
            onRoot().performMouseInput { moveTo(center); scroll(4f) }
            mainClock.advanceTimeBy(128)
            assertTrue(before != (list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset))
            mainClock.advanceTimeBy(2500)
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(currentVisible())
            for (i in listOf(lines.lastIndex, 0)) {
                runOnIdle { index.intValue = i }
                waitForIdle()
                assertTrue(currentVisible(), "Expected $i, got ${list.firstVisibleItemIndex}")
            }
        } finally {
            LyricPref.idleBackMs = keep
            LyricPref.anchor = anchor
        }
    }
}
