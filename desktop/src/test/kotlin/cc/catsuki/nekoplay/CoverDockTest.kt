package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 封面沉浸播放页切歌词：大封面缩小飞到底部歌名左边的小封面，切回时原路飞回；
 * 在歌词页收起播放页时，封面从小封面飞回底栏（以前是在看不见的大封面位置凭空淡入）。
 * 设了 SHOT_DIR 时存逐帧图。
 */
class CoverDockTest {
    @AfterTest fun tearDown() { PlayerLayout.setStyle(0); UiPref.lyricAutoHide = false; SharedHero.resetForTest() }

    @Test fun dockMath() {
        val from = Offset(0f, 40f)
        val to = androidx.compose.ui.geometry.Rect(18f, 700f, 66f, 748f)
        coverDockFx(0f, from, 400f, to).let { assertEquals(0f, it.dx); assertEquals(0f, it.dy); assertEquals(1f, it.scale); assertEquals(1f, it.mask) }
        coverDockFx(1f, from, 400f, to).let {
            assertEquals(to.left, from.x + it.dx, 1e-3f, "落点左边对齐小封面")
            assertEquals(to.top, from.y + it.dy, 1e-3f, "落点上边对齐小封面")
            assertEquals(to.width, 400f * it.scale, 1e-3f, "缩到小封面大小")
            assertEquals(0f, it.mask, "小封面不带上下渐隐")
        }
        assertEquals(coverDockFx(1f, from, 400f, to), coverDockFx(1.06f, from, 400f, to), "弹簧过冲不飞过头")
        val mid = coverDockFx(.5f, from, 400f, to)
        assertTrue(mid.scale in .1f..1f && mid.dy in 1f..(to.top - from.y) && mid.mask in .1f..<1f, "中途一半大小、走到一半")
    }

    /** 歌词状态下小封面格子在歌名左边，封面画在那里；点小封面回到封面 */
    @Test fun lyricsDocksCoverIntoTitleRow() {
        TestEnv.init()
        val t = Track("dock-1", "ディナーベル", "はるまきごはん / 初音ミク", "A", 214_000, null)
        val st = PlayState(queue = listOf(t), index = 0, playing = false, format = "flac")
        val pal = coverPal(coverBg(0xFF1B3A55.toInt()))
        val nav = Nav().apply { lyrics = true }
        val dock = CoverDock()
        val scene = ImageComposeScene(412, 860, Density(1f)) {
            CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(pal.page)) { CoverPlayerBody(t, st, false, { if (nav.lyrics) 1f else 0f }, dock) {} }
            }
        }
        try {
            var img = scene.render(0)
            repeat(6) { img = scene.render((it + 1) * 50_000_000L) }
            val s = assertNotNull(dock.slot, "小封面格子排好了")
            assertEquals(48f, s.width, .5f); assertEquals(48f, s.height, .5f)
            assertEquals(Sz.PAGE.value, s.left, .5f, "小封面靠左，和歌名原来的左边对齐")
            assertTrue(s.top > 860 / 2, "小封面在下面歌名那一行")
            val bmp = Bitmap.makeFromImage(img)
            val page = pal.page.value.toLong()
            fun px(x: Float, y: Float) = bmp.getColor(x.toInt(), y.toInt())
            val bg = px(4f, s.center.y)
            assertTrue(px(s.left + 4f, s.top + 4f) != bg, "小封面位置画着封面（page=$page）")
            // 点小封面回到封面
            scene.sendPointerEvent(PointerEventType.Press, s.center, timeMillis = 400)
            scene.sendPointerEvent(PointerEventType.Release, s.center, timeMillis = 460)
            scene.render(500_000_000L)
            assertFalse(nav.lyrics, "点小封面回到封面")
        } finally { scene.close() }
    }

    private fun coverPng(): ByteArray = Surface.makeRasterN32Premul(600, 600).run {
        for (k in 0 until 1200 step 6) {
            val f = k / 1200f
            val r = (0xF2 + (0x3A - 0xF2) * f).toInt(); val g = (0xA5 + (0x6E - 0xA5) * f).toInt(); val b = (0x41 + (0xC8 - 0x41) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b; strokeWidth = 8f })
        }
        canvas.drawCircle(420f, 200f, 120f, Paint().apply { color = 0x55FFFFFF })
        canvas.drawCircle(160f, 430f, 90f, Paint().apply { color = 0x33000000 })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    /**
     * 整个播放页（封面沉浸样式）：切歌词、切回封面、在歌词页收起播放页，各录一串帧。
     * 收起时封面要从小封面起飞（起点就是小封面那一格），并且不再走「从歌词页淡入」那条路。
     */
    @Test fun dockAndCloseFrames() {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val png = coverPng()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val track = Track("dock-2", "ディナーベル", "はるまきごはん / 初音ミク", "专辑", 214_000, "http://127.0.0.1:${srv.address.port}/c.png")
        val lines = listOf("ただ正常にただ正常に", "選べないのに", "選べないのに", "選べないのになぜ", "必要なんだろう", "選べないから", "仕方がなく愛だと言ってしまった?")
            .mapIndexed { i, a -> LyricLine(i * 5_000L, a, null) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, track.id, lines)
        val keepState = Engine.state.value; val keepPos = Engine.position.value
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        Engine.state.value = PlayState(queue = listOf(track), index = 0, playing = true, format = "flac")
        Engine.position.value = 2_000L
        PlayerLayout.setStyle(1)
        SharedHero.resetForTest()
        val nav = Nav().apply { player = true }
        val w = 412; val h = 892; val dens = 2f
        val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Dark.page)) {
                    // 代替底栏的小封面：收起播放页时封面飞回这里
                    Cover(track.cover, 40.dp, track.title, modifier = Modifier.align(Alignment.BottomStart).offset(12.dp, (-12).dp)
                        .heroAnchor("now:${track.id}", track.cover, track.title, tag = "mini", priority = 2))
                    PlayerOverlay()
                    SharedHeroHost()
                }
            }
        }
        var t = 0L
        fun pump(toMs: Long) { while (t <= toMs) { scene.render(t * 1_000_000); Thread.sleep(16); t += 16 } }
        fun record(ms: Long, every: Int = 2, check: (() -> Unit)? = null): List<Image> {
            val out = mutableListOf<Image>(); val end = t + ms; var n = 0
            while (t <= end) { val img = scene.render(t * 1_000_000); if (n % every == 0) out += img; check?.invoke(); n++; Thread.sleep(16); t += 16 }
            return out
        }
        try {
            pump(1_500)
            nav.lyrics = true
            val toLyrics = record(640)
            pump(t + 600)
            val settled = scene.render(t * 1_000_000)
            nav.lyrics = false
            val toCover = record(640)
            pump(t + 600)
            nav.lyrics = true
            pump(t + 1_200)
            // 在歌词页收起播放页
            nav.player = false
            var from: androidx.compose.ui.geometry.Rect? = null
            var fade: Boolean? = null
            val close = record(640) { SharedHero.flight?.let { f -> if (from == null) { from = f.from; fade = f.fadeFromLyrics } } }
            dir?.let { d ->
                File(d, "to-lyrics.png").writeBytes(strip(toLyrics))
                File(d, "to-cover.png").writeBytes(strip(toCover))
                File(d, "close-from-lyrics.png").writeBytes(strip(close))
                File(d, "lyrics-settled.png").writeBytes(settled.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                toLyrics.forEachIndexed { i, img -> File(d, "to-lyrics-${"%02d".format(i)}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
            val f0 = assertNotNull(from, "在歌词页收起时封面要飞回底栏")
            assertEquals(false, fade, "从小封面直接飞，不再从看不见的位置淡入")
            val side = 48f * dens
            assertTrue(abs(f0.width - side) < 4f && f0.left < Sz.PAGE.value * dens + 4f && f0.top > h * dens / 2f, "起点是底部的小封面：$f0")
        } finally {
            scene.close(); srv.stop(0)
            Engine.state.value = keepState; Engine.position.value = keepPos; I18n.set(keepLang)
        }
    }

    /** 每帧缩到三分之一，横着排一排 */
    private fun strip(frames: List<Image>): ByteArray {
        val tw = frames.first().width / 3
        val th = frames.first().height / 3
        val gap = 6
        val s = Surface.makeRasterN32Premul(frames.size * (tw + gap) - gap, th)
        s.canvas.clear(0xFFFFFFFF.toInt())
        frames.forEachIndexed { i, img ->
            val x = (i * (tw + gap)).toFloat()
            s.canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeXYWH(x, 0f, tw.toFloat(), th.toFloat()))
        }
        return s.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }
}
