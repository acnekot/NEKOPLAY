package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 播放页抽屉式开合：往下划直接跟手、横着划不接管、松手按距离和速度决定收起还是弹回；设置滑条没长按就横划会提示 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerSheetTest {
    private class Rec { var dy = 0f; var ended: Float? = null }

    private fun scene(r: Rec): ImageComposeScene = ImageComposeScene(400, 800, Density(1f)) {
        Box(Modifier.fillMaxSize().pullToClose(true, { r.dy += it }, { r.ended = it }))
    }

    /** 按时间推进画面，让手势里的等待能走完 */
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    private fun ImageComposeScene.swipe(from: Offset, step: Offset, n: Int, t0: Long) {
        sendPointerEvent(PointerEventType.Press, from, timeMillis = t0, type = PointerType.Touch)
        pump(t0, t0 + 16)
        for (i in 1..n) { val t = t0 + 16 + i * 16L; sendPointerEvent(PointerEventType.Move, from + step * i.toFloat(), timeMillis = t, type = PointerType.Touch); pump(t, t) }
        val te = t0 + 32 + n * 16L
        sendPointerEvent(PointerEventType.Release, from + step * n.toFloat(), timeMillis = te, type = PointerType.Touch)
        pump(te, te + 32)
    }

    @Test fun closeThreshold() {
        assertTrue(PlayerSheet.shouldClose(200f, 1000f, 0f))
        assertFalse(PlayerSheet.shouldClose(100f, 1000f, 0f))
        assertTrue(PlayerSheet.shouldClose(10f, 1000f, 1200f))
        assertFalse(PlayerSheet.shouldClose(10f, 1000f, -3000f))
    }

    @Test fun downSwipeFollowsFingerRightAway() {
        val r = Rec(); val s = scene(r)
        try {
            s.pump(0, 16)
            s.swipe(Offset(200f, 300f), Offset(0f, 40f), 5, 20)
            assertEquals(200f, r.dy, 0.5f)
            assertTrue((r.ended ?: 0f) > 0f, "往下划松手时速度朝下")
        } finally { s.close() }
    }

    @Test fun sidewaysOrUpSwipeIsLeftAlone() {
        val r = Rec(); val s = scene(r)
        try {
            s.pump(0, 16)
            s.swipe(Offset(200f, 300f), Offset(40f, 5f), 5, 20)
            s.swipe(Offset(200f, 500f), Offset(0f, -40f), 5, 300)
            assertEquals(0f, r.dy); assertNull(r.ended)
        } finally { s.close() }
    }

    /** 设置滑条：没长按横着划不改值、上方亮出提示；按住一下再拖才改值 */
    @Test fun sliderHintsWhenSwipedWithoutHold() {
        TestEnv.init()
        var v = .5f
        val s = ImageComposeScene(400, 200, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Light) {
                Box(Modifier.fillMaxSize().background(Color.White).padding(top = 100.dp)) { NSlider(v, 0f..1f) { v = it } }
            }
        }
        fun dark(img: org.jetbrains.skia.Image): Int {
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img); var n = 0
            for (x in 150..250) for (y in 82..98) if (Color(bmp.getColor(x, y)).red < .6f) n++
            return n
        }
        try {
            s.pump(0, 32)
            val before = dark(s.render(48_000_000L))
            s.swipe(Offset(200f, 116f), Offset(30f, 0f), 5, 60)
            assertEquals(.5f, v, "没长按横划不该改值")
            s.pump(200, 600)
            assertTrue(dark(s.render(616_000_000L)) > before + 20, "横划后滑条上方应出现提示")
            s.pump(620, 2700)
            assertEquals(before, dark(s.render(2_716_000_000L)), "提示过一会儿自己消失")
            s.sendPointerEvent(PointerEventType.Press, Offset(200f, 116f), timeMillis = 2720, type = PointerType.Touch)
            s.pump(2720, 3200)
            s.sendPointerEvent(PointerEventType.Move, Offset(300f, 116f), timeMillis = 3210, type = PointerType.Touch); s.pump(3210, 3240)
            s.sendPointerEvent(PointerEventType.Release, Offset(300f, 116f), timeMillis = 3250, type = PointerType.Touch); s.pump(3250, 3300)
            assertEquals(.75f, v, .01f)
        } finally { s.close() }
    }

    /** 真的播放页：在封面上往下拖，整页跟着走；画出来给人看 */
    @Test fun rendersDraggedPlayer() {
        TestEnv.init()
        val keep = Engine.state.value
        val t = Track("1", "Lament Rain", "打打だいず / Ashrount", "A", 165_000, null)
        Engine.state.value = PlayState(queue = listOf(t), index = 0, playing = true, format = "mp3", kbps = 192)
        val nav = Nav().apply { player = true }
        val s = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Light.page)) { PlayerOverlay() }
            }
        }
        val out = File("build/player-sheet").apply { mkdirs() }
        try {
            s.pump(0, 400)
            File(out, "open.png").writeBytes(s.render(416_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            s.sendPointerEvent(PointerEventType.Press, Offset(206f, 300f), timeMillis = 1084)
            s.pump(1084, 1100)
            for (i in 1..6) { s.sendPointerEvent(PointerEventType.Move, Offset(206f, 300f + i * 30f), timeMillis = 1100L + i * 16); s.pump(1100L + i * 16, 1100L + i * 16) }
            s.pump(1200, 1300)
            File(out, "dragging.png").writeBytes(s.render(1_316_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertTrue(nav.player)
            s.sendPointerEvent(PointerEventType.Release, Offset(206f, 480f), timeMillis = 1320)
            s.pump(1320, 1800)
            assertFalse(nav.player, "拖过门槛松手应当收起")
        } finally { s.close(); Engine.state.value = keep }
    }
}
