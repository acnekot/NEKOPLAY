package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 私人 FM 打开播放页后点歌手：播放页收起、歌手页推进来。
 * 封面不能飞回正在退场的私人 FM 卡片（那样会停在歌手页上留下残影），要飞到迷你条。
 * 设了 SHOT_DIR 时把收起后的逐帧拼成一张图。
 */
@OptIn(ExperimentalComposeUiApi::class)
class CoverResidueShotTest {
    private val w = 412
    private val h = 892
    private val dens = 2f

    private fun coverPng(): ByteArray = Surface.makeRasterN32Premul(600, 600).run {
        for (k in 0 until 1200 step 6) {
            val f = k / 1200f
            val r = (0x1E + (0xE2 - 0x1E) * f).toInt(); val g = (0x8F + (0x55 - 0x8F) * f).toInt(); val b = (0xD8 + (0x6B - 0xD8) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b; strokeWidth = 8f })
        }
        canvas.drawCircle(420f, 200f, 120f, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun closeToArtistDoesNotLeaveCoverOnFmCard() {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val png = coverPng()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val track = Track("residue-1", "17 yo silly EDM artist", "yax03", "专辑", 329_000, "http://127.0.0.1:${srv.address.port}/c.png", artists = listOf("ar1" to "yax03"))
        val keepState = Engine.state.value
        val keepStyle = PlayerLayout.style
        Engine.state.value = PlayState(queue = listOf(track), index = 0, playing = true, fm = true, format = "mp3", kbps = 320)
        PlayerLayout.setStyle(1) // 封面沉浸，和录屏一致
        SharedHero.resetForTest()
        val nav = Nav()
        nav.push(Page.Fm)
        val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Dark.page)) {
                    val sub = remember { Animatable(1f) }
                    SubLayer(sub, w * dens)
                    PlayerOverlay()
                    SharedHeroHost()
                }
            }
        }
        val frames = mutableListOf<Image>()
        try {
            var t = 0L
            fun pump(toMs: Long) {
                while (t <= toMs) { scene.render(t * 1_000_000); Thread.sleep(16); t += 16 }
            }
            pump(1_200)
            // 点私人 FM 的封面打开播放页
            SharedHero.capture("now:${track.id}", track.cover, track.title, tag = "fm")
            nav.lyrics = false; nav.player = true
            pump(2_400)
            // 点歌手名：收起播放页，同时推进歌手页
            nav.player = false; nav.push(Page.Artist("ar1", "yax03"))
            val closeAt = t
            var badTarget = false
            var n = 0
            while (t <= closeAt + 640) {
                val img = scene.render(t * 1_000_000)
                if (n % 3 == 0) frames += img
                SharedHero.flight?.let { f -> if (f.lastTo.top < h * dens / 2f) badTarget = true }
                n++; Thread.sleep(16); t += 16
            }
            dir?.let { d -> File(d, "close-to-artist.png").writeBytes(strip(frames)) }
            assertTrue(!badTarget, "封面不能飞回正在退场的私人 FM 卡片")
        } finally {
            scene.close(); srv.stop(0)
            SharedHero.resetForTest()
            PlayerLayout.setStyle(keepStyle)
            Engine.state.value = keepState
        }
    }

    /** 每帧缩到四分之一，横着排一排 */
    private fun strip(frames: List<Image>): ByteArray {
        val tw = frames.first().width / 4
        val th = frames.first().height / 4
        val gap = 6
        val s = Surface.makeRasterN32Premul(frames.size * (tw + gap) - gap, th)
        s.canvas.clear(0xFFFFFFFF.toInt())
        frames.forEachIndexed { i, img ->
            val x = (i * (tw + gap)).toFloat()
            s.canvas.drawImageRect(img, Rect.makeXYWH(x, 0f, tw.toFloat(), th.toFloat()))
        }
        return s.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }
}
