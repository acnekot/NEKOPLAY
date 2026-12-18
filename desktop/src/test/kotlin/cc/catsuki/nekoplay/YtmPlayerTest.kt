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
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** YT Music 样式播放页：样式存得住、几何不出界；真的播放页上划拉开队列、下拉收起播放页；三个画面能画出来（设了 SHOT_DIR 时存图） */
class YtmPlayerTest {
    @AfterTest fun tearDown() { TestEnv.init(); PlayerLayout.setStyle(0); YtmPanel.open = false }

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
            assertTrue(g.fullTop < g.queueTop && g.range2 > 0f, "拉到顶时队列比半开更高：$w×$h")
            for (v in listOf(0f, .4f, 1f, 1.5f, 2f)) assertEquals(v, g.q(g.px(v)), .001f)
        }
    }

    @Test fun releaseTargets() {
        assertEquals(1, ytmTarget(.6f, 0f)); assertEquals(0, ytmTarget(.4f, 0f))
        assertEquals(1, ytmTarget(.3f, -9999f)); assertEquals(2, ytmTarget(1.1f, -9999f))
        assertEquals(1, ytmTarget(1.9f, 9999f)); assertEquals(0, ytmTarget(.95f, 9999f)); assertEquals(1, ytmTarget(1f, 0f))
    }

    @Test fun swipeOpensQueueAndPullCloses() {
        TestEnv.init()
        val keep = Engine.state.value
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
                // 封面上往上拉：半开队列，不打开评论、不收起播放页
                s.swipe(Offset(206f, 300f), Offset(0f, -20f), 8, 420)
                s.pump(700, 1400)
                assertEquals(1, YtmPanel.level, "上拉封面应半开队列")
                assertTrue(nav.player && nav.comments == null)
                // 再往上拉：队列顶到最上
                s.swipe(Offset(206f, 300f), Offset(0f, -20f), 8, 1420)
                s.pump(1700, 2400)
                assertEquals(2, YtmPanel.level, "再上拉应把队列拉到顶")
                // 迷你条上往下拉：回到半开
                s.swipe(Offset(206f, 40f), Offset(0f, 20f), 8, 2420)
                s.pump(2700, 3400)
                assertEquals(1, YtmPanel.level, "顶上往下拉应回到半开")
                // 半开时在封面上往下拉：收回队列
                s.swipe(Offset(206f, 80f), Offset(0f, 30f), 8, 3420)
                s.pump(3700, 4400)
                assertFalse(YtmPanel.open, "半开后往下拉应收回队列")
                assertTrue(nav.player, "收回队列不该收起播放页")
                // 歌词页
                nav.lyrics = true
                s.pump(4420, 5200)
                nav.lyrics = false
                s.pump(5220, 6000)
                // 收起状态往下拉封面：收起播放页
                s.swipe(Offset(206f, 200f), Offset(0f, 40f), 10, 6020)
                s.pump(6400, 7000)
                assertFalse(nav.player, "收起状态下拉封面应收起播放页")
            } finally { s.close() }
        } finally { Engine.state.value = keep }
    }

    /** 一张渐变色块当封面（本机起个小 HTTP 服务给 Coil 和取色用），歌词塞进缓存，按手机尺寸 2 倍图画主页面 / 拉开队列 / 歌词页 */
    @Test fun ytmScreensRender() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val png = Surface.makeRasterN32Premul(600, 600).run {
            // 从左上的玫红渐变到右下的蓝紫：一条条斜着画
            for (k in 0 until 1200 step 6) {
                val f = k / 1200f
                val r = (226 + (30 - 226) * f).toInt(); val g = (85 + (143 - 85) * f).toInt(); val b = (107 + (216 - 107) * f).toInt()
                canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b; strokeWidth = 8f })
            }
            canvas.drawCircle(420f, 200f, 120f, Paint().apply { color = 0x55FFFFFF })
            canvas.drawCircle(160f, 430f, 90f, Paint().apply { color = 0x33000000 })
            makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val cover = "http://127.0.0.1:${srv.address.port}/cover.png"
        val q = listOf("雨后的街角" to "林间", "风停在海边" to "南岸乐队", "Lament Rain" to "Ashrount", "夜航船" to "白鹭", "晚风信箱" to "陈小树")
            .mapIndexed { i, (n, a) -> Track("ys$i", n, a, "专辑", (180 + i * 17) * 1000L, cover) }
        val lines = listOf("街灯一盏一盏亮起来" to "One by one the street lights come on", "雨停在你走过的转角" to "The rain stops at the corner you passed",
            "我把伞留在了门口" to "I left the umbrella by the door", "等风把云吹散" to "Waiting for the wind to clear the clouds", "就能看见你说的那片海" to "Then I'll see the sea you told me about")
            .mapIndexed { i, (a, b) -> LyricLine(i * 6_000L, a, b) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, "ys0", lines)
        val keep = Engine.state.value; val keepPos = Engine.position.value
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        Engine.state.value = PlayState(queue = q, index = 0, playing = true, format = "flac")
        Engine.position.value = 13_000L
        PlayerLayout.setStyle(3)
        try {
            for ((tag, level, lyrics) in listOf(Triple("player", 0, false), Triple("queue", 1, false), Triple("queue-full", 2, false), Triple("lyrics", 0, true), Triple("lyrics-noblur", 0, true))) {
                YtmPanel.level = level
                UiPref.lyricBlur = tag != "lyrics-noblur"
                val nav = Nav().apply { player = true; this.lyrics = lyrics }
                val s = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) {
                    CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(Dark.page)) { PlayerOverlay() }
                    }
                }
                try {
                    s.pump(0, 2_000)
                    val img = s.render(2_016_000_000)
                    dir?.let { File(it, "ytm2x-$tag.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
            UiPref.lyricBlur = true
            // 临时排查：歌词页单独画
            val solo = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides Nav().apply { player = true; lyrics = true }) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) { YtmLyricsPage(q[0], Engine.state.value, false, 0.dp) {} }
                }
            }
            try { solo.pump(0, 1_000); val img = solo.render(1_016_000_000); dir?.let { File(it, "ytm2x-lyrics-solo.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) } } finally { solo.close() }
        } finally { srv.stop(0); I18n.set(keepLang); Engine.state.value = keep; Engine.position.value = keepPos }
    }
}
