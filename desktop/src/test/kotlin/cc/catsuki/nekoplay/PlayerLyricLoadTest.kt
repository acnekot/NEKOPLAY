package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class PlayerLyricLoadTest {
    private class Lines(override val size: Int) : AbstractList<LyricLine>() {
        val read = mutableSetOf<Int>()
        override fun get(index: Int): LyricLine {
            read.add(index)
            return LyricLine(index * 1200L, "第 $index 行", "Line $index")
        }
    }

    @Test fun measuredHeightsKeepTheAnchorAndUpdateHitPositions() {
        val rows = LyricRows(6, 50)
        assertEquals(0, rows.indexAt(-100f))
        assertEquals(5, rows.indexAt(340f))
        assertTrue(rows.resize(2, 80))
        assertTrue(rows.resize(3, 100))
        rows.align(3)
        assertEquals(150f, rows.tops[3])
        assertEquals(70f, rows.tops[2])
        assertEquals(250f, rows.tops[4])
        assertEquals(2, rows.indexAt(149.5f))
        assertEquals(3, rows.indexAt(150f))
        assertEquals(90f, rows.lineHeight(3, 10f))
        assertTrue(!rows.resize(3, 100))
    }

    @Test fun spotifyCardStartsAtThePlayingLineWithoutLayingOutTheBeginning() {
        TestEnv.init()
        val lines = Lines(180)
        val current = mutableIntStateOf(90)
        java.awt.EventQueue.invokeAndWait {
            val scene = ImageComposeScene(360, 400, Density(1f)) {
                CompositionLocalProvider(LocalNav provides Nav(), LocalPal provides Dark) {
                    SpLyricsCard("card", lines, current)
                }
            }
            try {
                scene.render(0L).close()
                assertTrue(90 in lines.read && 0 !in lines.read, "首帧直接排当前句，实际读取 ${lines.read}")
                current.intValue = 170
                repeat(4) { scene.render((it + 1) * 16_000_000L).close() }
                assertTrue(170 in lines.read && 0 !in lines.read, "跳转后应定位到新句")
                current.intValue = -1
                repeat(4) { scene.render((it + 5) * 16_000_000L).close() }
                assertTrue(0 in lines.read, "未知进度时从第一行开始")
            } finally {
                scene.close()
            }
        }
    }

    @Test fun firstLayoutMeasuresTheVisibleWindowOnce() {
        TestEnv.init()
        val oldAnchor = LyricPref.anchor
        val rows = LyricRows(180, 50)
        val measured = mutableStateOf(false)
        val manual = mutableStateOf(0f)
        val ready = mutableStateOf(false)
        val built = mutableSetOf<Int>()
        var passes = 0
        LyricPref.anchor = 1
        val scene = ImageComposeScene(360, 600, Density(1f)) {
            val scope = rememberCoroutineScope()
            val scroll = remember { LyricScroll(180, scope) }
            LyricViewport(rows, 90, scroll, manual, ready, 600f, Modifier.fillMaxSize(), onMeasured = {
                passes++
                if (!measured.value) measured.value = true
            }) { i ->
                SideEffect { built.add(i) }
                Box(Modifier.height(100.dp))
            }
        }
        try {
            scene.render(0L).close()
            assertEquals(1, passes, "标记测量完成不应触发同一帧重新排版")
            assertTrue(built.containsAll((89..94).toList()), "上一句与首屏歌词应完整显示")
            assertTrue(built.size <= 10, "屏幕可放 6 行，初次不必预排整屏以外的歌词，实际 $built")
        } finally {
            scene.close()
            LyricPref.anchor = oldAnchor
        }
    }

    @Test fun coverDoesNotBuildTheWholeSongOnEntry() {
        TestEnv.init()
        val oldStyle = LyricPref.style
        val oldWide = Screen.wide
        val before = Engine.fastPos
        try {
            Screen.wide = false
            for (style in listOf(0, 3)) {
                LyricPref.style = style
                val t = Track("lyric-load-$style", "雨后", "林间", "雨季", 216_000, null)
                val lines = Lines(180)
                val showing = mutableStateOf(false)
                val shared = PlayerLyrics(t.id, mutableStateOf(lines), showing)
                val active = mutableStateOf(false)
                val scene = ImageComposeScene(360, 640, Density(1f)) {
                    CompositionLocalProvider(LocalPal provides Dark, LocalPlayerLyrics provides shared) {
                        assertSame(shared.lines, rememberLyricLines(t.id))
                        assertNotSame(shared.lines, rememberLyricLines(null))
                        Lyrics(t, true, active.value)
                    }
                }
                try {
                    scene.render(0L).close()
                    assertEquals(0, lines.read.size, "封面首帧不应读取歌词行，样式 $style")
                    assertEquals(before, Engine.fastPos)
                    active.value = true
                    repeat(5) { scene.render((it + 1) * 16_000_000L).close() }
                    assertTrue(lines.read.isNotEmpty())
                    assertTrue(lines.read.size < lines.size / 2, "切到歌词读取了 ${lines.read.size} 行，样式 $style")
                    assertEquals(before + 1, Engine.fastPos)
                    showing.value = true
                    active.value = false
                    scene.render(96_000_000L).use { image ->
                        Bitmap.makeFromImage(image).use { bmp -> assertTrue(hasText(bmp), "淡出中途歌词不能消失") }
                    }
                    showing.value = false
                    scene.render(112_000_000L).use { image ->
                        Bitmap.makeFromImage(image).use { bmp -> assertTrue(!hasText(bmp), "淡出后卸载") }
                    }
                    assertEquals(before, Engine.fastPos)
                } finally {
                    scene.close()
                }
            }
        } finally {
            LyricPref.style = oldStyle
            Screen.wide = oldWide
        }
    }

    private fun hasText(bmp: Bitmap): Boolean =
        (0 until bmp.height step 4).any { y -> (45 until bmp.width step 4).any { x -> (bmp.getColor(x, y) and 255) > 36 } }

    @Test fun keepLyricsVisibleAcrossDistantSeeksAndDrags() {
        TestEnv.init()
        val oldStyle = LyricPref.style
        val oldAnchor = LyricPref.anchor
        val oldWide = Screen.wide
        try {
            Screen.wide = false
            for (style in listOf(0, 3)) {
                LyricPref.style = style
                LyricPref.anchor = if (style == 0) 1 else 3
                val lines = Lines(180)
                val cur = mutableIntStateOf(61)
                val scene = ImageComposeScene(360, 636, Density(1f)) {
                    CompositionLocalProvider(LocalPal provides Dark) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            if (style == 3) AmllLyricsFlow(lines, cur.intValue, true, 0)
                            else LyricsFlow(lines, cur.intValue, true, 0, null, 0)
                        }
                    }
                }
                try {
                    for (f in 0..109) {
                        fun event(type: PointerEventType, y: Float) =
                            scene.sendPointerEvent(type, Offset(148f, y), timeMillis = f * 1000L / 60, type = PointerType.Touch)
                        when (f) {
                            14 -> cur.intValue = 146
                            40 -> cur.intValue = 4
                            68 -> event(PointerEventType.Press, 545f)
                            in 69..89 -> event(PointerEventType.Move, 545f - (f - 68) * 22)
                            90 -> event(PointerEventType.Release, 83f)
                        }
                        scene.render(f * 1_000_000_000L / 60).use { image ->
                            if (f > 5) Bitmap.makeFromImage(image).use { bmp ->
                                assertTrue(hasText(bmp), "跳转或拖动时空白，样式 $style 第 $f 帧")
                            }
                        }
                    }
                    assertTrue(146 in lines.read && 4 in lines.read)
                    assertTrue(lines.read.size < lines.size)
                } finally {
                    scene.close()
                }
            }
        } finally {
            LyricPref.style = oldStyle
            LyricPref.anchor = oldAnchor
            Screen.wide = oldWide
        }
    }

    @Test fun shorterLyricsNeverUseAnIndexFromThePreviousList() {
        TestEnv.init()
        val lines = mutableStateOf(List(50) { LyricLine(0L, "第 $it 行", null) })
        val observed = mutableListOf<Pair<Int, Int>>()
        val scene = ImageComposeScene(360, 640, Density(1f)) {
            val rows = lines.value
            val index = rememberLyricIndex(rows, 0L).value
            SideEffect { observed.add(rows.size to index) }
        }
        try {
            repeat(4) { scene.render(it * 16_000_000L).close() }
            lines.value = lines.value.take(2)
            repeat(4) { scene.render((it + 4) * 16_000_000L).close() }
            assertTrue(50 to 49 in observed)
            assertTrue(2 to 1 in observed)
            assertTrue(observed.all { (size, index) -> index in 0 until size }, observed.toString())
        } finally {
            scene.close()
        }
    }

    @Test fun centerReturnsAfterNewLinesAreMeasuredWhileDragging() {
        TestEnv.init()
        val oldStyle = LyricPref.style
        val oldAnchor = LyricPref.anchor
        val oldAlign = LyricPref.align
        val oldBar = LyricPref.accentBar
        val oldDelay = LyricPref.idleBackMs
        val oldWide = Screen.wide
        try {
            Screen.wide = false
            LyricPref.anchor = 3
            LyricPref.align = 0
            LyricPref.accentBar = true
            LyricPref.idleBackMs = 0
            val lines = List(180) { i ->
                val text = if (i % 5 == 2) "风里有些雨，旁边就是海岸，沿着路一直走到尽头 $i" else "夏夜里的月光 $i"
                LyricLine(i * 1200L, text, "Moonlight on a summer night $i")
            }
            for (style in listOf(0, 3)) {
                LyricPref.style = style
                val scene = ImageComposeScene(360, 636, Density(1f)) {
                    CompositionLocalProvider(LocalPal provides Dark) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            if (style == 3) AmllLyricsFlow(lines, 110, true, 0)
                            else LyricsFlow(lines, 110, true, 0, null, 0)
                        }
                    }
                }
                try {
                    var initial = -1
                    var returned = -1
                    for (f in 0..130) {
                        fun event(type: PointerEventType, y: Float) =
                            scene.sendPointerEvent(type, Offset(140f, y), timeMillis = f * 1000L / 60, type = PointerType.Touch)
                        when (f) {
                            39 -> event(PointerEventType.Press, 50f)
                            40 -> event(PointerEventType.Move, 124f)
                            41 -> event(PointerEventType.Move, 778f)
                            50 -> event(PointerEventType.Release, 778f)
                        }
                        scene.render(f * 1_000_000_000L / 60).use { image ->
                            if (f == 35 || f == 130) Bitmap.makeFromImage(image).use { bmp ->
                                // x = 24 落在两种排版共有的当前句指示条内。
                                val bar = (0 until bmp.height).first { y -> (bmp.getColor(24, y) and 255) > 26 }
                                if (f == 35) initial = bar else returned = bar
                            }
                        }
                    }
                    assertEquals(initial, returned, "松手后指示条应回到原位，样式 $style")
                } finally {
                    scene.close()
                }
            }
        } finally {
            LyricPref.style = oldStyle
            LyricPref.anchor = oldAnchor
            LyricPref.align = oldAlign
            LyricPref.accentBar = oldBar
            LyricPref.idleBackMs = oldDelay
            Screen.wide = oldWide
        }
    }
}
