package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 进评论区压暗背景：多亮的背景压多少、够暗的不动、浅色怎么处理，以及真的跟着评论区开关变暗和恢复 */
class CommentDimTest {
    @BeforeTest fun setUp() { TestEnv.init(); CommentBg.mode = 0 }

    @AfterTest fun tearDown() { CommentBg.load() }

    /** 和界面上叠半透明层的算法一样 */
    private fun over(under: Color, top: Color, alpha: Float) = top.copy(alpha = alpha).compositeOver(under)

    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance(); val y = b.luminance()
        return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f)
    }

    @Test fun brightBackgroundsBecomeReadable() {
        // 纯白背景图、各种不透明度：压完以后最淡的灰字也有 4.5 的对比度
        for (alpha in listOf(.3f, .6f, 1f)) {
            val under = over(over(Dark.sheet, Color.White, alpha), Dark.sheet, CommentDim.BASE)
            val out = over(under, Color.Black, CommentDim.overImage(1f..1f, CommentDim.tone(Dark.sheet), alpha, true))
            assertTrue(contrast(out, Dark.s) >= 4.5f, "不透明度 $alpha：${contrast(out, Dark.s)}")
        }
        // 亮的封面主色
        for (bg in listOf(Color(0xFFB89A2E), Color(0xFF3FA7A0), Color(0xFF8A8A8A))) {
            val out = CommentDim.flat(bg, true); val pal = coverPal(out)
            assertTrue(contrast(out, pal.s.compositeOver(out)) >= 4.5f, "$bg 压完还不够暗")
        }
    }

    @Test fun darkEnoughStaysAsIs() {
        assertEquals(Color(0xFF0E1117), CommentDim.flat(Color(0xFF0E1117), true))
        assertEquals(Color.Black, CommentDim.flat(Color.Black, true))
        // 默认深色底：看得出暗了一点，但不会压成一片黑
        val out = CommentDim.tone(CommentDim.flat(Dark.sheet, true))
        assertTrue(out < CommentDim.tone(Dark.sheet) - .02f && out >= CommentDim.FLOOR - .01f, "$out")
    }

    @Test fun lightThemeIsNeverGreyedOut() {
        assertEquals(Light.sheet, CommentDim.flat(Light.sheet, false), "浅色纯色底不动")
        val sheet = CommentDim.tone(Light.sheet)
        assertEquals(0f, CommentDim.overImage(1f..1f, sheet, .6f, false), "亮的背景图上深色字本来就清楚")
        // 很暗的背景图：往底色提，深灰字读得清
        val under = over(over(Light.sheet, Color.Black, .6f), Light.sheet, CommentDim.BASE)
        val out = over(under, Light.sheet, CommentDim.overImage(0f..0f, sheet, .6f, false))
        assertTrue(contrast(out, Light.s) >= 4.5f, "${contrast(out, Light.s)}")
    }

    @Test fun onlyTheVisiblePartCounts() {
        // 左半边黑、右半边白的横图，竖屏默认只看得到中间；往两边挪就只剩一种
        val t = CommentDim.Tones(40, 20, FloatArray(800) { if (it % 40 < 20) 0f else 1f })
        val view = IntSize(100, 200)
        assertEquals(0f..1f, CommentDim.range(t, view, 1f, 0f, 0f))
        assertEquals(0f..0f, CommentDim.range(t, view, 1f, 1f, 0f))
        assertEquals(1f..1f, CommentDim.range(t, view, 1f, -1f, 0f))
        assertNull(CommentDim.range(t, IntSize.Zero, 1f, 0f, 0f))
        assertNull(CommentDim.range(t, view, 1f, 9f, 0f), "图整个挪出去了")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun dimsWithTheSheetAndComesBack() = runComposeUiTest {
        val nav = Nav()
        val t = Track("@x:1", "歌", "人", "专", 1000, null)
        var left by mutableFloatStateOf(1f)
        setContent {
            CompositionLocalProvider(LocalNav provides nav, LocalPal provides Dark) {
                Box(Modifier.size(100.dp).testTag("box")) { CommentSurface(t, { left }) {} }
            }
        }
        fun px() = onNodeWithTag("box").captureToImage().toPixelMap()[50, 50]
        val before = px()
        assertEquals(Dark.sheet, before)
        runOnIdle { nav.comments = t }
        waitForIdle()
        val full = CommentDim.flat(Dark.sheet, true)
        assertNear(full, px())
        // 手指拉下去一半，只压一半
        runOnIdle { left = .5f }
        waitForIdle()
        assertNear(Color((before.red + full.red) / 2, (before.green + full.green) / 2, (before.blue + full.blue) / 2), px())
        runOnIdle { left = 1f; nav.comments = null }
        waitForIdle()
        assertEquals(before, px(), "关掉后回到原来的亮度")
    }

    private fun assertNear(want: Color, got: Color) =
        assertTrue(listOf(want.red - got.red, want.green - got.green, want.blue - got.blue).all { kotlin.math.abs(it) < .012f }, "要 $want，得到 $got")
}
