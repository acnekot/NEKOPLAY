package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertContentEquals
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

    @OptIn(ExperimentalTestApi::class)
    @Test fun wideLyricsHandleConsecutiveJumpsWithVariableLineHeights() = runComposeUiTest {
        TestEnv.init()
        val oldAnchor = LyricPref.anchor
        val oldStyle = AnimStyle.style
        val list = LazyListState(60)
        val index = mutableIntStateOf(60)
        val lines = List(180) { i ->
            LyricLine(i * 1200L, if (i % 4 == 0) "风里有些雨，月光照到地上一片斑驳的树影，沿着路一直走到尽头 $i" else "夏夜里的月光 $i",
                if (i % 5 == 2) null else "Moonlight on a summer night $i")
        }
        try {
            LyricPref.anchor = 0
            setContent {
                CompositionLocalProvider(LocalPal provides Dark) {
                    Box(Modifier.size(546.dp, 605.dp)) {
                        DesktopLyrics(lines, index.intValue, true, 0L, null, 16, list)
                    }
                }
            }
            waitForIdle()
            for (a in 0..3) {
                runOnIdle { LyricPref.anchor = a; AnimStyle.style = if (a % 2 == 0) 3 else 0 }
                for (i in listOf(159, lines.lastIndex, 0, 60)) {
                    runOnIdle { index.intValue = i }
                    waitForIdle()
                    val visible = list.layoutInfo.visibleItemsInfo
                    assertTrue(visible.any { it.index == i }, "停靠 $a，当前句 $i 没有显示")
                    if (a == 1 && i > 0) assertTrue(visible.any { it.index == i - 1 })
                }
            }
        } finally {
            LyricPref.anchor = oldAnchor
            AnimStyle.style = oldStyle
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun coveredPageDefersNewPanelsAndKeepsExistingState() = runComposeUiTest {
        TestEnv.init()
        val play = Engine.state.value
        val profile = Store.profile.value
        val nav = Nav()
        val covered = mutableStateOf(true)
        val queue = List(100) { Track("fixture_$it", "Queue item $it", "Artist", "Album", 120000, null) }
        try {
            Engine.state.value = PlayState(queue = queue, index = 0)
            Store.profile.value = Profile("fixture", "Tester", "")
            setContent {
                CompositionLocalProvider(LocalNav provides nav, LocalPal provides Dark) {
                    Box(Modifier.size(420.dp, 600.dp)) { WideSidePanel(covered.value, true) }
                }
            }
            runOnIdle { nav.side = 2 }
            onNodeWithText("Queue item 0").assertDoesNotExist()
            runOnIdle { covered.value = false }
            onNode(hasScrollToIndexAction()).performScrollToIndex(43)
            onNodeWithText("Queue item 43").assertIsDisplayed()
            runOnIdle { covered.value = true }
            waitForIdle()
            runOnIdle { covered.value = false }
            onNodeWithText("Queue item 43").assertIsDisplayed()

            runOnIdle { covered.value = true }
            runOnIdle { nav.comments = queue.first() }
            onNode(hasSetTextAction()).assertDoesNotExist()
            runOnIdle { covered.value = false }
            onNode(hasSetTextAction()).performTextInput("未发出的评论")
            runOnIdle { covered.value = true }
            waitForIdle()
            runOnIdle { covered.value = false }
            onNode(hasSetTextAction()).assertTextEquals("未发出的评论")
        } finally {
            Store.profile.value = profile
            Engine.state.value = play
        }
    }

    @Test fun staticLyricBlurTracksPaletteAndTextChanges() {
        TestEnv.init()
        val wide = Screen.wide
        val lowMem = UiPref.lowMem
        val blur = UiPref.lyricBlur
        fun frames(software: Boolean): List<ByteArray> {
            val theme = mutableStateOf(Dark)
            val line = mutableStateOf(LyricLine(0L, "夏夜里的月光 111", "Moonlight"))
            val scene = ImageComposeScene(380, 120, Density(1f)) {
                CompositionLocalProvider(LocalPal provides theme.value, LocalSoftwareRendering provides software) {
                    LyricLineItem(
                        line.value, nextTime = 1000L, distBand = 3, browsing = false, centered = false, showTr = true,
                        offset = 0L, sMax = 1.06f, gapDp = 8.dp, shift = { 0f }, visible = { true }, barOn = true,
                        onCopy = { _, _ -> }, onSeek = {},
                    )
                }
            }
            try {
                return List(30) { i ->
                    if (i == 4) theme.value = Light
                    if (i == 8) line.value = line.value.copy(text = "秋夜里的月光 888")
                    // 按下期间换主题，松手后的回弹也要逐帧一致。
                    if (i == 12 || i == 20) {
                        val event = if (i == 12) PointerEventType.Press else PointerEventType.Release
                        scene.sendPointerEvent(event, Offset(52f, 16f), timeMillis = i * 1000L / 60, type = PointerType.Mouse)
                    }
                    if (i == 16) theme.value = Dark
                    scene.render(i * 16_666_667L).use { image ->
                        image.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes }
                    }
                }
            } finally {
                scene.close()
            }
        }
        try {
            Screen.wide = true
            UiPref.lowMem = false
            UiPref.lyricBlur = true
            val original = frames(false)
            val cached = frames(true)
            assertTrue(!original[3].contentEquals(original[7]) && !original[7].contentEquals(original[11]))
            for (i in original.indices) assertContentEquals(original[i], cached[i], "第 $i 帧")
        } finally {
            Screen.wide = wide
            UiPref.lowMem = lowMem
            UiPref.lyricBlur = blur
        }
    }
}
