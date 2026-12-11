package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 播放页抽屉式开合：长按后才能拖、没长按往下划只提示、松手按距离和速度决定收起还是弹回 */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerSheetTest {
    private class Rec { var armed = 0; var dy = 0f; var ended: Float? = null }

    private fun scene(r: Rec): ImageComposeScene = ImageComposeScene(400, 800, Density(1f)) {
        Box(Modifier.fillMaxSize().holdToDrag(true, { r.armed++ }, { r.dy += it }, { r.ended = it }))
    }

    /** 按时间推进画面，让手势里的等待能走完 */
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    @Test fun closeThreshold() {
        assertTrue(PlayerSheet.shouldClose(200f, 1000f, 0f))
        assertFalse(PlayerSheet.shouldClose(100f, 1000f, 0f))
        assertTrue(PlayerSheet.shouldClose(10f, 1000f, 1200f))
        assertFalse(PlayerSheet.shouldClose(10f, 1000f, -3000f))
    }

    @Test fun quickSwipeOnlyHints() {
        PlayerSheet.showHint(null)
        val r = Rec(); val s = scene(r)
        try {
            s.pump(0, 16)
            s.sendPointerEvent(PointerEventType.Press, Offset(200f, 300f), timeMillis = 20)
            s.pump(20, 40)
            for (i in 1..6) { s.sendPointerEvent(PointerEventType.Move, Offset(200f, 300f + i * 30f), timeMillis = 40L + i * 16); s.pump(40L + i * 16, 40L + i * 16) }
            s.sendPointerEvent(PointerEventType.Release, Offset(200f, 480f), timeMillis = 160)
            s.pump(160, 200)
            assertEquals(0, r.armed); assertEquals(0f, r.dy); assertNull(r.ended)
            assertEquals(PlayerSheet.HINT_HOLD, PlayerSheet.hint)
        } finally { s.close(); PlayerSheet.showHint(null) }
    }

    @Test fun longPressThenDragFollowsFinger() {
        PlayerSheet.showHint(null)
        val r = Rec(); val s = scene(r)
        try {
            s.pump(0, 16)
            s.sendPointerEvent(PointerEventType.Press, Offset(200f, 300f), timeMillis = 20)
            s.pump(20, 900)
            assertEquals(1, r.armed)
            assertEquals(PlayerSheet.HINT_ARMED, PlayerSheet.hint)
            for (i in 1..5) { s.sendPointerEvent(PointerEventType.Move, Offset(200f, 300f + i * 40f), timeMillis = 900L + i * 16); s.pump(900L + i * 16, 900L + i * 16) }
            s.sendPointerEvent(PointerEventType.Release, Offset(200f, 500f), timeMillis = 1000)
            s.pump(1000, 1040)
            assertEquals(200f, r.dy, 0.5f)
            assertTrue(r.ended != null)
            assertNull(PlayerSheet.hint)
        } finally { s.close(); PlayerSheet.showHint(null) }
    }

    /** 真的播放页：长按封面后往下拖，整页跟着走、上方出现小字；画出来给人看 */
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
            s.sendPointerEvent(PointerEventType.Press, Offset(206f, 300f), timeMillis = 420)
            s.pump(420, 1100)
            for (i in 1..6) { s.sendPointerEvent(PointerEventType.Move, Offset(206f, 300f + i * 30f), timeMillis = 1100L + i * 16); s.pump(1100L + i * 16, 1100L + i * 16) }
            s.pump(1200, 1300)
            File(out, "dragging.png").writeBytes(s.render(1_316_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertTrue(nav.player)
            s.sendPointerEvent(PointerEventType.Release, Offset(206f, 480f), timeMillis = 1320)
            s.pump(1320, 1800)
            assertFalse(nav.player, "拖过门槛松手应当收起")
        } finally { s.close(); Engine.state.value = keep; PlayerSheet.showHint(null) }
    }
}
