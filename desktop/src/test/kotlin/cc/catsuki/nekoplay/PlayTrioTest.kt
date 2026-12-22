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
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 播放控件样式：设置存得住、跟随时用播放页自己那套；五种播放页 × 五套播放键都画得出来（设了 SHOT_DIR 时出图） */
class PlayTrioTest {
    // 画过宽屏后 Screen.wide 会留成 true，后面按手机布局量位置的测试（PlayerSheetTest 等）就会错，这里收回
    @AfterTest fun tearDown() { PlayerLayout.setCtrl(-1); PlayerLayout.setStyle(0); Screen.wide = false }

    @Test fun ctrlSavesAndFollows() {
        TestEnv.init()
        PlayerLayout.setCtrl(-1)
        for (host in PlayerLayout.STYLES.indices) assertEquals(host, PlayerLayout.ctrlFor(host), "跟随时用播放页自己那套")
        PlayerLayout.setCtrl(4)
        for (host in PlayerLayout.STYLES.indices) assertEquals(4, PlayerLayout.ctrlFor(host))
        PlayerLayout.setCtrl(-1); Plat.prefs("ui").edit().putInt("player_ctrl", 3).apply()
        PlayerLayout.load()
        assertEquals(3, PlayerLayout.ctrl)
        Plat.prefs("ui").edit().putInt("player_ctrl", 99).apply()
        PlayerLayout.load()
        assertEquals(PlayerLayout.STYLES.lastIndex, PlayerLayout.ctrl, "存了越界的值时收回到范围里")
        PlayerLayout.setCtrl(-5)
        assertEquals(-1, PlayerLayout.ctrl)
        assertEquals(PlayerLayout.STYLES.size + 1, PlayerLayout.CTRL_STYLES.size)
    }

    @Test fun everyComboRenders() {
        TestEnv.init()
        Boot.initFast()
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val q = listOf(Track("pt1", "风停在海边", "南岸乐队", "海", 222_000, null), Track("pt2", "雨后的街角", "林间", "雨季", 198_000, null))
        val saved = Engine.state.value
        try {
            Engine.state.value = PlayState(q, 0)
            for (wide in listOf(false, true)) for (host in if (wide) listOf(0) else PlayerLayout.STYLES.indices.toList()) for (ctl in PlayerLayout.STYLES.indices) {
                Plat.impl = if (wide) real else phone
                Screen.wide = wide // 先对上这一帧的布局，不然第一帧在宽屏和手机之间切，Compose 会在摆放时出错
                PlayerLayout.setStyle(host); PlayerLayout.setCtrl(ctl)
                PlayerBus.openSeq.value = 0
                val s = if (wide) ImageComposeScene(1280, 800, Density(1f)) { NekoTheme { Root() } } else ImageComposeScene(412, 860, Density(1f)) { NekoTheme { Root() } }
                try {
                    var t = 0L
                    repeat(4) { s.render(t); t += 50_000_000L }
                    if (Onboard.showing) Onboard.finish()
                    PlayerBus.openSeq.value = 1
                    repeat(12) { s.render(t); t += 50_000_000L }
                } finally { s.close() }
            }
        } finally { Plat.impl = real; Screen.wide = false; Engine.state.value = saved; PlayerBus.openSeq.value = 0 }
    }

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

    /** 出图：每张是「播放页样式 + 播放控件样式 + 深浅色」，另有宽屏和设置页 */
    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        Boot.initFast()
        val out = File(dir).apply { mkdirs() }
        val pngs = listOf(0xE2556B to 0x1E8FD8, 0x2BB673 to 0x1D4E89, 0x8E5BD8 to 0xE05AA0).map { (a, b) -> coverPng(a, b) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val tracks = listOf("风停在海边" to "南岸乐队", "雨后的街角" to "林间", "夜航船" to "白鹭")
            .mapIndexed { i, (n, a) -> Track("pts$i", n, a, "专辑", (186 + i * 17) * 1000L, "$base/c$i.png") }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val keepState = Engine.state.value
        data class Shot(val host: Int, val ctl: Int, val dark: Boolean, val wide: Boolean = false, val settings: Boolean = false)
        val shots = buildList {
            add(Shot(0, -1, false))
            for (c in 1..4) for (d in listOf(false, true)) add(Shot(0, c, d))
            add(Shot(4, 0, true)); add(Shot(4, 2, false)); add(Shot(3, 4, true)); add(Shot(3, 0, true))
            add(Shot(1, 3, true)); add(Shot(2, 4, false)); add(Shot(2, 3, true))
            add(Shot(0, 4, true, wide = true)); add(Shot(0, 3, false, wide = true)); add(Shot(0, 2, true, wide = true))
            add(Shot(0, 4, false, settings = true)); add(Shot(0, 4, true, settings = true))
        }
        val names = listOf("classic", "cover", "disc", "ytm", "spotify")
        try {
            for (sh in shots) {
                Plat.impl = if (sh.wide) real else phone
                Screen.wide = sh.wide
                ThemePref.set(if (sh.dark) 2 else 1)
                AppTheme.set(0)
                PlayerLayout.setStyle(sh.host); PlayerLayout.setCtrl(sh.ctl)
                Engine.state.value = PlayState(tracks, 0)
                Engine.position.value = 71_000L
                PlayerBus.openSeq.value = 0
                val w = if (sh.wide) 1280 else 412; val h = if (sh.wide) 800 else 892; val dens = if (sh.wide) 1.5f else 2f
                val s = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) { NekoTheme { Root() } }
                try {
                    s.pump(0, 200)
                    if (Onboard.showing) Onboard.finish()
                    Keys.nav?.let { nav -> nav.stack.clear(); nav.tab = 0; if (sh.settings) { nav.push(Page.Settings); nav.push(Page.SetSub("layout")) } }
                    if (!sh.settings) PlayerBus.openSeq.value = 1
                    s.pump(216, 1_800)
                    val img = s.render(1_816L * 1_000_000)
                    val name = if (sh.settings) "settings-${if (sh.dark) "dark" else "light"}"
                    else "${if (sh.wide) "wide-" else ""}${names[sh.host]}-page__${if (sh.ctl < 0) "follow" else names[sh.ctl]}-ctrl__${if (sh.dark) "dark" else "light"}"
                    File(out, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; Screen.wide = false; I18n.set(keepLang); ThemePref.set(0)
            Engine.state.value = keepState; PlayerBus.openSeq.value = 0
        }
    }
}
