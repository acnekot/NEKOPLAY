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

/** 临时：播放页顶栏出图 */
class DevShotsTmpTest {
    private fun art(): ByteArray = Surface.makeRasterN32Premul(700, 700).run {
        for (y in 0 until 700) canvas.drawRect(Rect.makeXYWH(0f, y * 1f, 700f, 1f), Paint().apply { color = 0xFF000000.toInt() or ((40 + y / 12) shl 16) or ((90 + y / 9) shl 8) or (150 + y / 8) })
        canvas.drawCircle(480f, 230f, 110f, Paint().apply { color = 0xFFF3F7FF.toInt() })
        for (i in 0..5) canvas.drawCircle(80f + i * 130f, 760f - (i % 3) * 40f, 210f, Paint().apply { color = 0xFF1D3A52.toInt() + i * 0x060804 })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val out = File(System.getenv("SHOT_DIR") ?: return).apply { mkdirs() }
        TestEnv.init(); Boot.initFast(); I18n.set(I18n.ZH_CN)
        val b = art()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        runBlocking {
            Plugins.importAll(
                """
                // @id _devshot
                // @name 投放
                // @type feature
                // @version 1.0.0
                // @api 4
                // @permissions storage
                nk.registerFeature({
                  async castDevices() { return [{ id: 'tv', name: '客厅电视', sub: 'DLNA', active: nk.store.get('on') === 'tv' }]; },
                  async onCast(e) { nk.store.set('on', e.id); return { ok: true }; },
                });
                """.trimIndent(),
            ).start()
        }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android"; override val notifyButtons = true; override val supportsTaskbarLyric = false }
        val t = Track("dev1", "No Eyes", "RoughSketch", "Album", 288_000, "http://127.0.0.1:${srv.address.port}/art.png")
        val lines = listOf("In the pla-pla-pla" to "在这个地方", "All the fellas" to "每个小伙子", "Everybody" to "每个人", "All the people" to "所有人")
            .mapIndexed { i, (x, y) -> LyricLine(i * 5_000L, x, y) }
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
                Keys.nav?.let { n -> n.stack.clear(); n.sheet = null; n.devices = false; n.tab = 0; n.player = false; n.lyrics = false; setup(n) }
                pump(2500)
                File(out, "$name.png").writeBytes(s.render(ms * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } catch (e: Throwable) { File(out, "$name.txt").writeText(e.stackTraceToString()) } finally { s.close() }
        }
        PlayerLayout.reset(false)
        for ((style, id) in listOf(1 to "cover", 0 to "classic", 2 to "disc", 3 to "ytm", 4 to "spotify")) {
            PlayerLayout.setStyle(style)
            shot(id) { n -> n.player = true }
            shot("$id-ly") { n -> n.player = true; n.lyrics = true }
        }
        PlayerLayout.setStyle(4); shot("spotify-wide", wide = true) { n -> n.player = true }
        PlayerLayout.setStyle(1); shot("cover-wide", wide = true) { n -> n.player = true }
        shot("more") { n -> n.player = true; playerMore(n, t) }
        // 顶栏放两个按钮
        PlayerLayout.move(false, "card", "top"); shot("cover-two") { n -> n.player = true }; shot("cover-two-ly") { n -> n.player = true; n.lyrics = true }; PlayerLayout.reset(false)
        CastTargets.devices.value = listOf(CastDevice("_devshot", "tv", "客厅电视", "DLNA", true))
        shot("more-cast") { n -> n.player = true; playerMore(n, t) }
        runBlocking { Plugins.get("_devshot")!!.call("onCast", org.json.JSONObject().put("id", "tv")) }
        shot("panel-cast") { n -> n.player = true; deviceSheet(n) }
        srv.stop(0); Plat.impl = real; Screen.wide = false; PlayerLayout.setStyle(0)
        Plugins.delete("_devshot")
    }
}
