package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertNotNull

/** 临时：出静态图 */
class CoverShotsTmpTest {
    private val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }

    @Test fun shots() {
        if (dir == null) return
        TestEnv.init(); CrashLog.markSeen(); PlayerBus.openSeq.value = 0; updAutoCheckOnOpen = false; Boot.initFast(); Updater.setAuto(false)
        val covers = (0..3).map { File(System.getenv("SHOT_COVERS"), "c$it.png").readBytes() }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val b = covers[ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 3) ?: 0]
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll("""
            // @id _cvshot
            // @name 示例音源
            // @type source
            // @version 1.0.0
            // @api 4
            const B = '$base';
            nk.register({
              search() { return []; }, stream() { return null; },
              loginQr() { return null; }, loginCheck() { return null; },
              account() { return { uid: '1', name: '好奇猫', avatar: B + '/c3.png' }; },
              user(id) { return { uid: id, name: '好奇猫', avatar: B + '/c3.png', bg: B + '/c2.png', signature: '听歌，写代码', level: 8, follows: 128, fans: 36 }; },
            });
        """.trimIndent()).also { it.start() } }
        val uid = Plugins.wrap(s.id, "1")
        val tracks = listOf("风停在海边" to "南岸乐队", "雨后的街角" to "林间", "夜航船" to "白鹭", "月台" to "木马", "晚风信箱" to "陈小树", "海盐汽水" to "七月", "旧照片" to "阿梨", "慢车" to "北站")
            .mapIndexed { i, (n, a) -> Track("px$i", n, a, "专辑", (186 + i * 17) * 1000L, "$base/c${i % 4}.png") }
        val pls = listOf("我喜欢的音乐" to true, "通勤路上" to false, "雨天专属" to false, "写代码听" to false).mapIndexed { i, (n, l) -> Playlist(Plugins.wrap(s.id, "pl$i"), n, 20 + i * 7, "$base/c${(i + 2) % 4}.png", liked = l) }
        try {
            Store.profile.value = Profile(uid, "好奇猫", "$base/c3.png"); PluginStore.accounts.value = mapOf(s.id to "好奇猫"); PluginStore.playlists.value = mapOf(s.id to pls)
            Bg.init()
            fun bg(on: Boolean) = if (!on) Bg.clear() else kotlinx.coroutines.runBlocking { Bg.apply(BgDraft().apply { src = Bg.decodeBytes(covers[0]); shown = src; newImage = true; blur = 0f; alpha = .6f; scale = 1f; ox = 0f; oy = 0f }) }
            fun cover(on: Boolean) {
                if (on) kotlinx.coroutines.runBlocking { ProfileBg.set(covers[1]) }
                UiPref.libProfileBg = if (on) 1 else 0; UiPref.libProfileZoom = if (on) 180 else 100; UiPref.libProfileX = if (on) -60 else 0; UiPref.libProfileBlur = if (on) 6 else 0
            }
            for (dark in listOf(true, false)) for (wide in listOf(false, true)) {
                ThemePref.set(if (dark) 2 else 1)
                val tag = (if (wide) "wide" else "phone") + if (dark) "-dark" else "-light"
                app(if (wide) 1280 else 412, if (wide) 800 else 892, if (wide) 1.5f else 2f) {
                    fun still(n: String) = File(dir, "$n-$tag.png").writeBytes(scene.render(now * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                    for (g in listOf(false, true)) for (cv in listOf(false, true)) {
                        bg(g); cover(cv); val n = "bg${if (g) 1 else 0}-cover${if (cv) 1 else 0}"
                        nav.tab = 1; run(1300, 12); still("lib-$n")
                        nav.push(Page.User(uid, "好奇猫")); run(1300, 12); still("me-$n"); nav.back(); run(500)
                        if (cv) {
                            nav.push(Page.User(Plugins.wrap(s.id, "2"), "别人")); run(1300, 12); still("other-$n"); nav.back(); run(500)
                            nav.push(Page.ProfileBg); run(1300, 12); still("set-$n"); nav.back(); run(500)
                        }
                    }
                    if (!wide) { CustomBg.set(false); run(800, 10); still("lib-switchoff"); CustomBg.set(true); nav.push(Page.SetSub("layout")); run(1200, 10); still("layout"); nav.back(); run(500) }
                }
            }
        } finally { srv.stop(0); Bg.clear(); ProfileBg.clear(); cover0() }
    }

    private fun cover0() { UiPref.libProfileBg = 0; UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileBlur = 0; UiPref.save() }

    private class UiThread : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private class Ui(val scene: ImageComposeScene, val nav: Nav, val thread: UiThread) {
        var now = 0L
        var clip: File? = null
        var frame = 0
        fun run(ms: Long, nap: Long = 0) {
            val end = now + ms
            while (now < end) { thread.drain()
                val im = scene.render(now * 1_000_000)
                clip?.let { File(it, "%04d.png".format(frame++)).writeBytes(im.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                im.close(); now += STEP; if (nap > 0) Thread.sleep(nap) }
        }
        fun pixels(): IntArray = scene.render(now * 1_000_000).use { img -> Bitmap.makeFromImage(img).use { b -> IntArray(b.width * b.height) { b.getColor(it % b.width, it / b.width) } } }
    }

    private fun app(w: Int, h: Int, dens: Float = 1f, body: Ui.() -> Unit) {
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val thread = UiThread()
        val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens), thread) { NekoTheme { Root() } }
        try {
            thread.drain(); scene.render(0); thread.drain()
            if (Onboard.showing) Onboard.finish()
            val nav = assertNotNull(Keys.nav)
            nav.stack.clear(); nav.tab = 0
            Ui(scene, nav, thread).apply { now = STEP; run(800); body() }
        } finally { scene.close(); I18n.set(lang) }
    }

    private companion object {
        const val STEP = 16L
    }
}
