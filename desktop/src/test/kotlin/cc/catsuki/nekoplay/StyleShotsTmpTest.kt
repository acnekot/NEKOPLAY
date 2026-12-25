package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

/** 临时出图，开 PR 前删 */
class StyleShotsTmpTest {
    private fun coverPng(a: Int, b: Int): ByteArray = Surface.makeRasterN32Premul(400, 400).run {
        for (k in 0 until 800 step 6) {
            val f = k / 800f
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0); strokeWidth = 8f })
        }
        canvas.drawCircle(280f, 130f, 80f, Paint().apply { color = 0x55FFFFFF })
        canvas.drawCircle(120f, 300f, 120f, Paint().apply { color = 0x33000000 })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init(); Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val png = coverPng(0xE2556B, 0x1E8FD8)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val t = Track("ss0", "风停在海边", "南岸乐队", "海", 222_000, "http://127.0.0.1:${srv.address.port}/c.png")
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        I18n.set(I18n.ZH_CN)
        data class S(val name: String, val page: Page?, val style: Int = 0, val wide: Boolean = false, val song: Boolean = true, val h: Int = 892, val step: Int = -1, val player: Boolean = false)
        val list = buildList {
            for (w in listOf(false, true)) {
                val n = if (w) "pc" else "phone"; val h = if (w) 800 else 892
                add(S("$n-player", Page.StylePick("player"), 1, w, h = if (w) 1300 else 1180))
                add(S("$n-ctrl", Page.StylePick("ctrl"), 1, w, h = h)); add(S("$n-zoom", Page.StyleZoom(3), 1, w, h = h))
                add(S("$n-lyric", Page.SetSub("lyric"), 0, w, h = h)); add(S("$n-layout", Page.SetSub("layout"), 1, w, h = h))
                add(S("$n-onboard", null, 0, w, song = false, h = h, step = 3))
            }
            add(S("phone-blank", Page.StylePick("player"), 2, song = false, h = 1180)); add(S("phone-ctrl0", Page.StylePick("ctrl"), 0))
            add(S("phone-ctrl4", Page.StylePick("ctrl"), 4)); add(S("phone-zoom0", Page.StyleZoom(0), 1))
            for (i in 0..4) { add(S("real-phone-$i", null, i, player = true)); add(S("real-pc-$i", null, i, true, h = 800, player = true)) }
        }
        try {
            for (sh in list) for (dark in listOf(false, true)) {
                if (sh.player && !dark) continue
                Plat.impl = if (sh.wide) real else phone
                Screen.wide = sh.wide; ThemePref.set(if (dark) 2 else 1); AppTheme.set(0); PlayerLayout.setStyle(sh.style); PlayerLayout.setCtrl(-1)
                Engine.state.value = if (sh.song) PlayState(listOf(t), 0, playing = true) else PlayState()
                Engine.position.value = 71_000L; PlayerBus.openSeq.value = 0
                val w = if (sh.wide) 1280 else 412; val d = if (sh.wide) 1.5f else 2f
                val s = ImageComposeScene((w * d).toInt(), (sh.h * d).toInt(), Density(d)) { NekoTheme { Root() } }
                try {
                    var ms = 0L
                    fun pump(n: Long) { val e = ms + n; while (ms < e) { s.render(ms * 1_000_000).close(); Thread.sleep(12); ms += 16 } }
                    pump(200)
                    if (sh.step >= 0) { Onboard.open(); repeat(sh.step) { Onboard.next() } } else if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav -> nav.stack.clear(); nav.tab = 0; if (sh.page != null) { nav.push(Page.Settings); nav.push(sh.page) } }
                    if (sh.player) PlayerBus.openSeq.value = 1
                    val cost = ArrayList<Long>()
                    repeat(60) { val a = System.nanoTime(); s.render(ms * 1_000_000).close(); cost += (System.nanoTime() - a) / 1_000_000; Thread.sleep(4); ms += 16 }
                    println("FRAMEMS ${sh.name} $dark $cost")
                    pump(1_600)
                    s.render(ms * 1_000_000).use { File(out, "${sh.name}-${if (dark) "dark" else "light"}.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } catch (e: Throwable) { println("SHOTFAIL ${sh.name} $dark"); e.printStackTrace(System.out) } finally { runCatching { s.close() }; if (sh.step >= 0) Onboard.finish() }
            }
        } finally { srv.stop(0); Plat.impl = real; Screen.wide = false; ThemePref.set(0); PlayerBus.openSeq.value = 0; Engine.state.value = PlayState() }
    }
}
