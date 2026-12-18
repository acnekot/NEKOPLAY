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
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** YT Music 样式播放页：样式存得住、几何不出界；真的播放页上划拉开队列、下拉收起播放页、歌词页能画（设了 SHOT_DIR 时存图） */
class YtmPlayerTest {
    @AfterTest fun tearDown() { PlayerLayout.setStyle(0); YtmPanel.open = false }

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

    @Test fun styleSavesAndLoads() {
        TestEnv.init()
        PlayerLayout.setStyle(3)
        assertTrue(PlayerLayout.ytm && PlayerLayout.tinted)
        assertFalse(PlayerLayout.cover || PlayerLayout.disc)
        PlayerLayout.load()
        assertEquals(3, PlayerLayout.style)
        assertEquals("YT Music", PlayerLayout.STYLES[3])
        PlayerLayout.setStyle(0)
        assertFalse(PlayerLayout.tinted)
    }

    @Test fun geometryFits() {
        for ((w, h) in listOf(412f to 860f, 360f to 640f, 1080f to 2280f)) {
            val dp = w / 412f
            val g = YtmGeo(w, h, dp, 24 * dp)
            assertTrue(g.small <= w - 48 * dp + .5f, "收起时封面左右要留边：$w×$h")
            assertTrue(g.big >= g.small && g.big <= w + .5f, "拉开时封面不比收起小、不超出宽度：$w×$h")
            assertTrue(g.y0 + g.small <= g.info0 + .5f || g.small <= 120 * dp + .5f, "收起时封面不压到歌名：$w×$h")
            assertTrue(g.queueTop < h, "拉开后要露出队列：$w×$h")
            assertTrue(g.info1 < g.info0 && g.range > 0f)
        }
    }

    @Test fun swipeOpensQueueAndPullCloses() {
        TestEnv.init()
        val keep = Engine.state.value
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val q = listOf(Track("y1", "Lament Rain", "Ashrount", "A", 165_000, null), Track("y2", "雨后的街角", "林间", "雨季", 198_000, null))
        Engine.state.value = PlayState(queue = q, index = 0, playing = true, format = "mp3", kbps = 192)
        PlayerLayout.setStyle(3)
        try {
            val nav = Nav().apply { player = true }
            val s = ImageComposeScene(412, 860, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(Light.page)) { PlayerOverlay() }
                }
            }
            try {
                s.pump(0, 400)
                dir?.let { File(it, "ytm-player.png").writeBytes(s.render(400_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                // 封面上往上拉：拉开队列，不打开评论、不收起播放页
                s.swipe(Offset(206f, 300f), Offset(0f, -30f), 8, 420)
                s.pump(700, 1400)
                assertTrue(YtmPanel.open, "上拉封面应拉开队列")
                assertTrue(nav.player && nav.comments == null)
                dir?.let { File(it, "ytm-queue.png").writeBytes(s.render(1_400_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                // 拉开后在封面上往下拉：收回队列
                s.swipe(Offset(206f, 80f), Offset(0f, 30f), 8, 1420)
                s.pump(1700, 2400)
                assertFalse(YtmPanel.open, "拉开后往下拉应收回队列")
                assertTrue(nav.player, "收回队列不该收起播放页")
                // 歌词页
                nav.lyrics = true
                s.pump(2420, 3200)
                dir?.let { File(it, "ytm-lyrics.png").writeBytes(s.render(3_200_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                nav.lyrics = false
                s.pump(3220, 4000)
                // 收起状态往下拉封面：收起播放页
                s.swipe(Offset(206f, 200f), Offset(0f, 40f), 10, 4020)
                s.pump(4400, 5000)
                assertFalse(nav.player, "收起状态下拉封面应收起播放页")
            } finally { s.close() }
        } finally { Engine.state.value = keep }
    }
}
