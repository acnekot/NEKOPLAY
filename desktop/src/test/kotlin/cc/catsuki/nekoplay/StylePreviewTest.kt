package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 看图挑样式：点卡片只换样式、碰不到预览里的按钮，长按看大图；预览停着不动，不跟播放进度走，也不去动真播放页的状态 */
class StylePreviewTest {
    private var keep = PlayState()
    private val song = Track("still-test", "风停在海边", "南岸乐队", "海", 222_000, null)

    @BeforeTest fun setUp() {
        TestEnv.init(); Store.init()
        keep = Engine.state.value
        Engine.state.value = PlayState(listOf(song), 0, playing = true)
        PlayerLayout.setStyle(0); PlayerLayout.setCtrl(-1); Screen.wide = false
    }

    @AfterTest fun tearDown() {
        PlayerLayout.setStyle(0); PlayerLayout.setCtrl(-1); LyricPref.applyPreset(0); Screen.wide = false
        YtmPanel.open = false; SpPanel.dismiss()
        Engine.state.value = keep; Engine.position.value = 0
    }

    private class Stage(val scene: ImageComposeScene, val nav: Nav) {
        var t = 0L
        fun pump(ms: Long, sleep: Long = 4) { val end = t + ms; while (t < end) { scene.render(t * 1_000_000).close(); Thread.sleep(sleep); t += 16 } }
        fun pixels(): ByteArray = scene.render(t * 1_000_000).use { it.encodeToData()!!.bytes }
        fun tap(x: Float, y: Float, holdMs: Long = 48) {
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), timeMillis = t, type = PointerType.Touch)
            pump(holdMs, 16) // 长按按真实时间算
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), timeMillis = t, type = PointerType.Touch)
            pump(400)
        }
    }

    private fun page(page: Page, w: Int = 360, h: Int = 1200, body: Stage.() -> Unit) {
        val nav = Nav().apply { stack.add(page) }
        val s = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Dark.page)) { PageContent(page) } }
        }
        try { Stage(s, nav).apply { pump(1_600) }.body() } finally { s.close() }
    }

    @Test fun tapPicksAndLongPressZooms() = page(Page.StylePick("player")) {
        // 两列：第一行 经典、封面沉浸，第二行 唱片、YT Music。点在预览的播放键上也只是换样式
        tap(265f, 300f)
        assertEquals(1, PlayerLayout.style)
        tap(265f, 640f)
        assertEquals(3, PlayerLayout.style)
        assertTrue(Engine.state.value.playing, "预览里的播放键不该真的按下去")
        tap(95f, 200f, holdMs = 900)
        assertEquals(3, PlayerLayout.style, "长按只看大图，不换样式")
        assertEquals(Page.StyleZoom(0), nav.stack.last())
    }

    @Test fun longPressOnTheTopKeyZoomsToo() = page(Page.StylePick("player")) {
        tap(162f, 78f, holdMs = 900) // 返回栏 48 + 边距 20，再往下是预览自己的顶栏；「经典」预览右上角的按钮，真播放页上长按是换按钮
        assertEquals(Page.StyleZoom(0), nav.stack.last(), "长按预览里的顶栏按钮也是看大图")
        assertEquals(null, nav.sheet)
    }

    @Test fun ctrlAndLyricCardsPick() {
        page(Page.StylePick("ctrl")) {
            tap(265f, 110f)
            assertEquals(0, PlayerLayout.ctrl, "第二张是经典")
            tap(95f, 110f)
            assertEquals(-1, PlayerLayout.ctrl, "第一张是跟随播放页")
        }
        LyricPref.PRESETS.forEachIndexed { i, look ->
            LyricPref.applyPreset(i)
            assertEquals(listOf(look.align, look.gap, look.staggerMs), listOf(LyricPref.align, LyricPref.gap, LyricPref.staggerMs))
        }
        assertEquals(LyricPref.STYLES.size, LyricPref.PRESETS.size)
    }

    @Test fun previewsStandStill() {
        YtmPanel.open = true; SpPanel.queue = true
        for (wide in listOf(false, true)) {
            Screen.wide = wide
            page(Page.StylePick("player"), if (wide) 1100 else 360, 1200) {
                val before = pixels()
                assertFalse(scene.hasInvalidations(), "停稳以后不该一直重画（宽屏=$wide）")
                Engine.position.value = 150_000; Engine.state.value = Engine.state.value.copy(playing = false)
                pump(400)
                assertContentEquals(before, pixels(), "播放进度和暂停不该让预览重画（宽屏=$wide）")
                Engine.position.value = 0; Engine.state.value = Engine.state.value.copy(playing = true)
            }
        }
        assertTrue(YtmPanel.open && SpPanel.queue, "关掉预览不该去收真播放页的队列")
    }

    @Test fun zoomPicksOnlyWithTheButton() = page(Page.StyleZoom(2), h = 760) {
        val x = 180f
        assertEquals(0, PlayerLayout.style)
        tap(x, 300f)
        assertEquals(0, PlayerLayout.style, "点大图不换")
        tap(x, 716f)
        assertEquals(2, PlayerLayout.style, "点「使用」才换上")
    }
}
