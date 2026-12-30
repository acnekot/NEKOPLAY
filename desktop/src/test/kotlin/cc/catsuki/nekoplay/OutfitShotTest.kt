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

/** 新主题系统出图：每套装扮的主页、曲库、播放页，尝鲜开关、装扮页、底栏编辑和宽屏（设了 SHOT_DIR 才跑） */
class OutfitShotTest {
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

    private fun shardCount() = System.getenv("SHOT_SHARDS")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    private fun shardIndex() = System.getenv("SHOT_SHARD")?.toIntOrNull() ?: 0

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
        data class Shot(
            val name: String, val kit: String, val dark: Boolean, val tab: Int = 0, val player: Boolean = false, val lyrics: Boolean = false,
            val wide: Boolean = false, val pages: List<Page> = emptyList(), val nav: String = "", val theme: Int = 0, val style: Int = 0, val lab: Boolean = true,
        )
        val shots = buildList {
            for (k in listOf("night", "sunset", "pine", "plain")) for (d in listOf(true, false)) {
                val n = "o-$k-${if (d) "dark" else "light"}"
                add(Shot("$n-home", k, d)); add(Shot("$n-library", k, d, tab = 1)); add(Shot("$n-player", k, d, player = true))
            }
            add(Shot("o-night-dark-disc", "night", true, player = true, style = 2)); add(Shot("o-sunset-light-disc", "sunset", false, player = true, style = 2))
            add(Shot("o-night-dark-lyrics", "night", true, player = true, lyrics = true))
            val labs = listOf(Page.Settings, Page.SetSub("labs"))
            add(Shot("o-labs-off", "night", true, pages = labs, lab = false)); add(Shot("o-labs-on", "night", true, pages = labs))
            add(Shot("o-page", "night", true, pages = labs + Page.Outfit)); add(Shot("o-page-light", "sunset", false, pages = labs + Page.Outfit))
            add(Shot("o-look", "night", true, pages = listOf(Page.Settings, Page.SetSub("look"))))
            val bar = "home:1,search:1,recent:1,library:1,stats:1"
            add(Shot("o-bar-edit", "night", true, pages = labs + Page.NavBar, nav = bar))
            add(Shot("o-bar-night", "night", true, nav = bar)); add(Shot("o-bar-sunset", "sunset", false, nav = bar)); add(Shot("o-bar-pine", "pine", true, nav = bar))
            add(Shot("o-photo-dark", Outfit.PHOTO, true)); add(Shot("o-photo-light", Outfit.PHOTO, false)); add(Shot("o-photo-page", Outfit.PHOTO, true, pages = labs + Page.Outfit))
            add(Shot("o-spotify", "night", true, theme = 2)); add(Shot("o-ytm", "pine", false, theme = 3))
            add(Shot("o-wide-home", "night", false, wide = true)); add(Shot("o-wide-player", "night", true, wide = true, player = true)); add(Shot("o-wide-sunset", "sunset", true, wide = true))
            add(Shot("o-off-dark", "night", true, lab = false)); add(Shot("o-off-light", "night", false, lab = false))
        }.filterIndexed { i, _ -> i % shardCount() == shardIndex() }
        // 一张渐变加圆的「照片」，代替用户自己的图
        val photo = Surface.makeRasterN32Premul(900, 1400).run {
            for (y in 0 until 1400) { val f = y / 1400f; canvas.drawLine(0f, y.toFloat(), 900f, y.toFloat(), Paint().apply { color = (0xFF shl 24) or ((243 - 150 * f).toInt() shl 16) or ((190 - 70 * f).toInt() shl 8) or (120 + 40 * f).toInt(); strokeWidth = 2f }) }
            canvas.drawCircle(620f, 420f, 130f, Paint().apply { color = 0xFFFFF1CF.toInt() }); canvas.drawCircle(260f, 1150f, 420f, Paint().apply { color = 0xFF46607A.toInt() })
            makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes
        }
        if (shots.any { it.kit == Outfit.PHOTO }) kotlinx.coroutines.runBlocking { Outfit.setPhoto(photo) }
        try {
            for (sh in shots) {
                Plat.impl = if (sh.wide) real else phone
                ThemePref.set(if (sh.dark) 2 else 1)
                Labs.set(Labs.OUTFIT, sh.lab); Outfit.pick(sh.kit)
                Plat.prefs("ui").edit().putString("nav_items", sh.nav).apply(); NavItems.load()
                AppTheme.set(sh.theme); PlayerLayout.setStyle(if (sh.theme == 0) sh.style else PlayerLayout.style)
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
                        nav.stack.clear(); nav.tab = sh.tab; nav.lyrics = false
                        sh.pages.forEach { nav.push(it) }
                    }
                    if (sh.player) PlayerBus.openSeq.value = 1
                    Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                    s.pump(216, 1_800)
                    if (sh.lyrics) Keys.nav?.lyrics = true
                    // 画在后台出图，慢的机器上多等一会儿
                    var t = 1_816L
                    while (sh.lab && Outfit.baked?.key?.let { it.id == sh.kit && it.dark == sh.dark } != true && t < 12_000) { s.pump(t, t + 200); t += 216 }
                    s.pump(t, t + 900)
                    val img = s.render((t + 916) * 1_000_000)
                    File(out, "${sh.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0); PlayerLayout.setStyle(0)
            Labs.set(Labs.OUTFIT, false); Outfit.pick("night"); Plat.prefs("ui").edit().remove("nav_items").apply(); NavItems.load()
            Engine.state.value = keepState; PlayerBus.openSeq.value = 0
        }
    }
}
