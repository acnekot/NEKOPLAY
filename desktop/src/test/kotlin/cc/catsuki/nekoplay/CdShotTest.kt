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

/** CD 页出图：放了盘（查到专辑 / 没查到）、光驱是空的，深浅色宽屏（设了 SHOT_DIR 才跑） */
class CdShotTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    private fun coverPng(): ByteArray = Surface.makeRasterN32Premul(400, 400).run {
        for (k in 0 until 800 step 6) {
            val f = k / 800f
            val r = (0x1E + (0xE2 - 0x1E) * f).toInt(); val g = (0x3A + (0x55 - 0x3A) * f).toInt(); val b = (0x8A + (0x6B - 0x8A) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b; strokeWidth = 8f })
        }
        canvas.drawCircle(200f, 200f, 120f, Paint().apply { color = 0x33FFFFFF })
        canvas.drawCircle(200f, 200f, 24f, Paint().apply { color = 0x88FFFFFF.toInt() })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val png = coverPng()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val cover = "http://127.0.0.1:${srv.address.port}/cover.png"
        val lens = listOf(251, 238, 274, 219, 263, 241, 296, 228, 255, 312, 247)
        val starts = lens.runningFold(0) { a, s -> a + s * 75 }
        val toc = CdToc(1, lens.size, starts.dropLast(1), starts.last())
        val id = CdId.musicBrainz(toc)
        val names = listOf("夜航船", "风停在海边", "月台", "晚风信箱", "旧照片", "雨后的街角", "海盐汽水", "慢车", "城市夜晚", "灯塔", "回声")
        val album = CdAlbum("夜航船", "南岸乐队", names.mapIndexed { i, n -> i + 1 to CdSong(n, "南岸乐队") }.toMap(), cover, "musicbrainz", "2003")
        var inserted = true
        var known = true
        val host = object : CdHost {
            override fun drives() = listOf("E:")
            override fun read(drive: String) = if (inserted) CdDisc(drive, toc) else null
            override fun url(drive: String, track: Int): String? = null
            override val canEject = true
        }
        val real = Plat.impl
        val withCd = object : PlatImpl by real { override val cd: CdHost = host }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val keepState = Engine.state.value
        val keepFetch = CdMeta.fetch; val keepBorrow = CdMeta.borrowCover
        data class Shot(val name: String, val dark: Boolean, val disc: Boolean, val known: Boolean, val playing: Boolean = false)
        val shots = listOf(
            Shot("cd-light", false, disc = true, known = true, playing = true), Shot("cd-dark", true, disc = true, known = true, playing = true),
            Shot("cd-unknown-light", false, disc = true, known = false), Shot("cd-empty-dark", true, disc = false, known = false),
        )
        try {
            Plat.impl = withCd
            for (sh in shots) {
                inserted = sh.disc; known = sh.known
                if (known) Plat.prefs("cd").edit().putString(id, album.toJson().toString()).apply() else CdMeta.forget(id)
                CdMeta.fetch = { null }; CdMeta.borrowCover = { null }
                CdLib.discs.value = emptyMap(); CdLib.drives.value = emptyList()
                CdLib.refresh()
                Thread.sleep(400)
                val tracks = CdLib.discs.value.values.firstOrNull()?.tracks.orEmpty()
                Engine.state.value = if (sh.playing && tracks.isNotEmpty()) PlayState(tracks, 2) else keepState
                Engine.position.value = 71_000L
                ThemePref.set(if (sh.dark) 2 else 1)
                val w = 1280; val h = 800; val dens = 1.5f
                val s = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav -> nav.stack.clear(); nav.push(Page.Cd) }
                    s.pump(216, 1_800)
                    val img = s.render(1_816L * 1_000_000)
                    File(out, "${sh.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); ThemePref.set(0); CdMeta.forget(id)
            Engine.state.value = keepState; CdMeta.fetch = keepFetch; CdMeta.borrowCover = keepBorrow; CdLib.discs.value = emptyMap(); CdLib.drives.value = emptyList()
        }
    }
}
