package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

/** 临时：横幅边缘和右上角按钮出图 */
class CornerShotsTmpTest {
    private fun scene(w: Int, h: Int, sky: Int, low: Int, sun: Int, hill: Int): ByteArray = Surface.makeRasterN32Premul(w, h).run {
        for (y in 0 until h) {
            fun ch(b: Int) = ((sky shr b and 255) * (h - y) + (low shr b and 255) * y) / h shl b
            canvas.drawRect(Rect.makeXYWH(0f, y * 1f, w * 1f, 1f), Paint().apply { color = 0xFF000000.toInt() or ch(16) or ch(8) or ch(0) })
        }
        canvas.drawCircle(w * .7f, h * .32f, h * .16f, Paint().apply { color = sun })
        for ((i, x) in listOf(.1f, .42f, .85f).withIndex()) canvas.drawCircle(w * x, h * (1.12f + i * .05f), h * .52f, Paint().apply { color = hill + i * 0x0A0A0A })
        for (i in 0..8) canvas.drawRect(Rect.makeXYWH(w * (.04f + i * .11f), h * (.5f + (i * 7 % 5) * .05f), w * .05f, h * .5f), Paint().apply { color = 0xFF2A3350.toInt() + i * 0x060402 })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val out = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.init(); Boot.initFast(); I18n.set(I18n.ZH_CN); Bg.init()
        val custom = scene(1200, 700, 0xFF4F86D9.toInt(), 0xFFF3C48A.toInt(), 0xFFFFF1C4.toInt(), 0xFF3F6B57.toInt())
        val home = scene(1200, 700, 0xFF7A4FB0.toInt(), 0xFFF08FA0.toInt(), 0xFFFFE0D0.toInt(), 0xFF4A3C74.toInt())
        val art = scene(700, 700, 0xFF7A5A36.toInt(), 0xFFC79A5C.toInt(), 0xFFF6E3B8.toInt(), 0xFF5A4326.toInt())
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val b = when (ex.requestURI.path) { "/bg.png" -> home; "/custom.png" -> custom; else -> art }
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val src = runBlocking {
            Plugins.importAll(
                """
                // @id _corner
                // @name 测试音源
                // @type source
                // @version 1.0.0
                // @api 4
                const B = '$base';
                nk.register({
                  search() { return []; }, stream() { return null; },
                  loginQr() { return null; }, loginCheck() { return null; },
                  account() { return { uid: '1', name: '好奇猫', avatar: B + '/av.png' }; },
                  user(id) { return { uid: id, name: '好奇猫', avatar: B + '/av.png', bg: B + '/bg.png', signature: '化作虚无', level: 10, follows: 42, fans: 17 }; },
                });
                """.trimIndent(),
            ).also { it.start() }
        }
        Store.profile.value = Profile(Plugins.wrap(src.id, "1"), "好奇猫", "$base/av.png")
        PluginStore.accounts.value = mapOf(src.id to "好奇猫")
        runBlocking { ProfileBg.set(custom) }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android"; override val notifyButtons = true; override val supportsTaskbarLyric = false }
        val t = Track("corner1", "slic.hertz", "Sobrem", "Album", 122_000, "$base/art.png")
        val words = listOf(
            "In the pla-pla-pla" to "在这个地方", "All the fellas" to "每个小伙子", "In the place to be" to "在这个地方都应该成为",
            "Everybody" to "每个人", "In the pl-pla-pla" to "在这个地方", "All the people" to "每个人",
        )
        val lines = words.mapIndexed { i, (a, b) -> LyricLine(i * 5_000L, a, b) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, t.id, lines)
        Engine.state.value = PlayState(listOf(t), 0)
        AppTheme.set(0); PlayerBus.openSeq.value = 0

        fun shot(name: String, wide: Boolean = false, setup: (Nav) -> Unit) {
            Plat.impl = if (wide) real else phone
            Screen.wide = wide; ThemePref.set(2)
            val d = if (wide) 1.4f else 2f
            val s = ImageComposeScene(((if (wide) 1280 else 412) * d).toInt(), ((if (wide) 800 else 892) * d).toInt(), Density(d)) { NekoTheme { Root() } }
            var ms = 0L
            fun pump(x: Long) { val e = ms + x; while (ms < e) { s.render(ms * 1_000_000).close(); Thread.sleep(10); ms += 16 } }
            try {
                pump(200)
                if (Onboard.showing) Onboard.finish()
                Keys.nav?.let { n -> n.stack.clear(); n.sheet = null; n.tab = 0; n.player = false; n.lyrics = false; setup(n) }
                pump(2500)
                File(out, "$name.png").writeBytes(s.render(ms * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } catch (e: Throwable) { File(out, "$name.txt").writeText(e.stackTraceToString()) } finally { s.close() }
        }
        for (edge in 0..1) {
            UiPref.bannerEdge = edge; UiPref.libProfileBg = 1; UiPref.save()
            shot("library-$edge") { it.tab = 1 }
            shot("user-$edge") { n -> n.tab = 1; n.push(Page.User(Plugins.wrap(src.id, "1"), "好奇猫")) }
        }
        shot("settings") { n -> n.push(Page.Settings); n.push(Page.SetSub("home")) }
        shot("cover-page") { n -> n.push(Page.Settings); n.push(Page.ProfileBg) }
        PlayerLayout.reset(false)
        for ((style, id) in listOf(1 to "immersive", 4 to "spotify", 0 to "classic", 3 to "ytm")) {
            PlayerLayout.setStyle(style)
            val open: (Nav) -> Unit = { n -> n.player = true; n.lyrics = true }
            shot("$id-tr", setup = open)
            if (id == "ytm") continue
            shot("$id-pick") { n -> open(n); topBtnSheet(n, "tr") }
            PlayerLayout.swap(false, "tr", "dl"); shot("$id-dl", setup = open); PlayerLayout.reset(false)
            PlayerLayout.swap(false, "tr", "like"); shot("$id-like", setup = open); PlayerLayout.reset(false)
        }
        PlayerLayout.setStyle(4); shot("spotify-wide", wide = true) { n -> n.player = true; n.lyrics = true }
        srv.stop(0); Plat.impl = real; Screen.wide = false; PlayerLayout.setStyle(0)
    }
}
