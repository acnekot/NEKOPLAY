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

/** 外观主题出图：四套主题 × 深浅色的主页和播放页，Spotify / YT Music 的第三个标签和宽屏主页（设了 SHOT_DIR 才跑） */
class ThemeShotTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }

    private fun coverPng(a: Int, b: Int): ByteArray = Surface.makeRasterN32Premul(400, 400).run {
        for (k in 0 until 800 step 6) {
            val f = k / 800f
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0); strokeWidth = 8f })
        }
        canvas.drawCircle(280f, 130f, 80f, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val pngs = listOf(0xE2556B to 0x1E8FD8, 0xF2A541 to 0xC2412D, 0x2BB673 to 0x1D4E89, 0x8E5BD8 to 0xE05AA0, 0x3A3F58 to 0x9CC5D8, 0x14B8A6 to 0x0F3D3E)
            .map { (a, b) -> coverPng(a, b) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val songs = listOf("风停在海边" to "南岸乐队", "雨后的街角" to "林间", "夜航船" to "白鹭", "月台" to "木马", "晚风信箱" to "陈小树", "海盐汽水" to "七月",
            "Lament Rain" to "Ashrount", "城市夜晚" to "霓虹", "旧照片" to "阿梨", "慢车" to "北站")
        val tracks = songs.mapIndexed { i, (n, a) -> Track("ts$i", n, a, "专辑", (186 + i * 17) * 1000L, "$base/c${i % pngs.size}.png") }
        val pls = listOf("我喜欢的音乐" to true, "通勤路上" to false, "雨天专属" to false, "夜里写代码" to false, "周末慢慢听" to false, "老歌回放" to false)
            .mapIndexed { i, (n, l) -> Playlist("pl$i", n, 20 + i * 7, "$base/c${(i + 2) % pngs.size}.png", liked = l) }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val keepState = Engine.state.value
        data class Shot(val name: String, val theme: Int, val dark: Boolean, val player: Boolean = false, val tab: Int = 0, val wide: Boolean = false, val settings: Boolean = false)
        val shots = buildList {
            for (th in 0..3) for (d in listOf(false, true)) {
                add(Shot("t$th-${if (d) "dark" else "light"}-home", th, d))
                add(Shot("t$th-${if (d) "dark" else "light"}-player", th, d, player = true))
            }
            add(Shot("t2-dark-search", 2, true, tab = 2)); add(Shot("t2-dark-library", 2, true, tab = 1))
            add(Shot("t3-dark-explore", 3, true, tab = 2)); add(Shot("t3-light-library", 3, false, tab = 1))
            add(Shot("t2-dark-wide", 2, true, wide = true)); add(Shot("t3-light-wide", 3, false, wide = true))
            add(Shot("settings-look-light", 0, false, settings = true)); add(Shot("settings-look-dark", 2, true, settings = true))
        }
        try {
            for (sh in shots) {
                Plat.impl = if (sh.wide) real else phone
                ThemePref.set(if (sh.dark) 2 else 1)
                AppTheme.set(sh.theme)
                SpHome.filter = 0
                Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                Engine.state.value = PlayState(tracks, 0)
                Engine.position.value = 71_000L
                PlayerBus.openSeq.value = 0
                val w = if (sh.wide) 1280 else 412; val h = if (sh.wide) 800 else 892; val dens = if (sh.wide) 1.5f else 2f
                val s = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav ->
                        nav.stack.clear(); nav.tab = sh.tab
                        if (sh.settings) { nav.push(Page.Settings); nav.push(Page.SetSub("look")) }
                    }
                    if (sh.player) PlayerBus.openSeq.value = 1
                    Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                    s.pump(216, 1_800)
                    val img = s.render(1_816L * 1_000_000)
                    File(out, "${sh.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0)
            Engine.state.value = keepState; PlayerBus.openSeq.value = 0
        }
    }
}
