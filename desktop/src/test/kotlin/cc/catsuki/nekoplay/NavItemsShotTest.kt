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

/** 底栏自定义出图：没改过、放满五个、几种外观主题、编辑页和设置入口（设了 SHOT_DIR 才跑） */
class NavItemsShotTest {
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
        data class Shot(val name: String, val dark: Boolean, val nav: String = "", val tab: Int = 0, val pages: List<Page> = emptyList(), val theme: Int = 0, val topBar: Boolean = true)
        val five = "home:1,search:1,recent:1,library:1,stats:1"
        val home = listOf(Page.Settings, Page.SetSub("home"))
        val shots = listOf(
            Shot("b-default-dark", true), Shot("b-default-light", false), Shot("b-five-dark", true, five), Shot("b-five-light", false, five),
            Shot("b-five-library", true, five, tab = 1), Shot("b-three-order", false, "library:1,home:1,local:1"),
            Shot("b-disc", true, five, theme = 1), Shot("b-spotify", true, theme = 2), Shot("b-spotify-five", true, five, theme = 2),
            Shot("b-ytm", false, theme = 3), Shot("b-ytm-five", false, five, theme = 3),
            Shot("b-edit-default", true, pages = home + Page.NavBar), Shot("b-edit-five", true, five, pages = home + Page.NavBar), Shot("b-edit-light", false, five, pages = home + Page.NavBar),
            Shot("b-edit-kept", true, "home:1,search:1", pages = home + Page.NavBar, topBar = false), Shot("b-settings", true, pages = home),
        )
        try {
            for (sh in shots) {
                Plat.impl = phone; UiPref.showTopBar = sh.topBar
                ThemePref.set(if (sh.dark) 2 else 1)
                Plat.prefs("ui").edit().putString("nav_items", sh.nav).apply(); NavItems.load()
                AppTheme.set(sh.theme)
                SpHome.filter = 0
                Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                Engine.state.value = PlayState(tracks, 0)
                Engine.position.value = 71_000L
                PlayerBus.openSeq.value = 0
                val s = ImageComposeScene(412 * 2, 892 * 2, Density(2f)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav ->
                        nav.stack.clear(); nav.tab = sh.tab; nav.lyrics = false
                        sh.pages.forEach { nav.push(it) }
                    }
                    Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                    s.pump(216, 2_700)
                    val img = s.render(2_716 * 1_000_000L)
                    File(out, "${sh.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0); UiPref.showTopBar = true
            Plat.prefs("ui").edit().remove("nav_items").apply(); NavItems.load()
            Engine.state.value = keepState
        }
    }
}
