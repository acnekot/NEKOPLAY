package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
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
class PixelShotsTmpTest {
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
            // @id _pxshot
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
        val found = Updater.Info(true, "v0.8.6-nightly.20261225.4", NOTES, "https://example.invalid/a.msi", "https://github.com/acnekot/NEKOPLAY/releases", null, "4d344bba0ebfd2d25b36d27057d017440c82d65f")
        val latest = Updater.Info(false, "v$APP_VERSION", "", null, "")
        val stable = Updater.Info(true, "v0.9.0", NOTES, "https://example.invalid/a.msi", "https://github.com/acnekot/NEKOPLAY/releases", null, "8141bb2ace7a151e4dbc9aae8780d6f3749c26d0")
        val noSha = Updater.Info(true, found.title, NOTES, null, "", null, null)
        try {
            Updater.useNightly(true)
            Store.profile.value = Profile(uid, "好奇猫", "$base/c3.png"); PluginStore.accounts.value = mapOf(s.id to "好奇猫"); PluginStore.playlists.value = mapOf(s.id to pls)
            val only = System.getenv("SHOT_ONLY")
            for (dark in listOf(true, false)) for (wide in listOf(false, true)) {
                if (only != null && only != (if (wide) "wide" else "phone") + if (dark) "-dark" else "-light") continue
                ThemePref.set(if (dark) 2 else 1)
                val tag = (if (wide) "wide" else "phone") + if (dark) "-dark" else "-light"
                app(if (wide) 1280 else 412, if (wide) 800 else 892, if (wide) 1.5f else 2f) {
                    fun still(n: String) = File(dir, "$n-$tag.png").writeBytes(scene.render(now * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    Store.daily.value = tracks; Store.recents.value = tracks.reversed(); Store.playlists.value = pls
                    Engine.state.value = PlayState(tracks, if (dark) 0 else 2); Engine.position.value = 71_000L
                    val now0 = System.currentTimeMillis()
                    for (px in 0..1) {
                        HomeLayout.pickCont(px); UiPref.libProfileEdge = px; UiPref.userEdge = px; val n = if (px == 1) "pixel" else "neko"
                        run(1600, 14); still("$n-home")
                        nav.tab = 1; run(1600, 14); still("$n-library")
                        nav.push(Page.User(uid, "好奇猫")); run(1600, 14); still("$n-me"); nav.back(); run(500)
                        nav.tab = 0; run(700)
                    }
                    AppTheme.set(1); run(1600, 14); still("disc-home"); AppTheme.set(0); run(500)
                    nav.push(Page.HomeLayout); run(1600, 10); still("set-home"); nav.back(); run(500)
                    nav.push(Page.SetSub("layout")); run(1600, 10); still("set-layout"); nav.back(); run(500)
                    nav.push(Page.ProfileBg); run(1600, 14); still("set-cover"); nav.back(); run(500)
                    // 从头图飞进播放页、收起飞回
                    if (dark) clip = File(dir, "clip-$tag").apply { mkdirs() }
                    run(300)
                    val at = if (wide) Offset(1000f, 150f) else Offset(200f, 180f); val dn = if (wide) 1.5f else 2f
                    scene.sendPointerEvent(PointerEventType.Press, at * dn, timeMillis = now); run(STEP); scene.sendPointerEvent(PointerEventType.Release, at * dn, timeMillis = now)
                    run(1100); nav.back(); run(1100); clip = null
                    Updater.preview(stable, beta = false, at = now0); nav.push(Page.SetSub("update")); run(2600); still("stable-found")
                    Updater.preview(latest, beta = false, at = now0); run(1600); still("stable-latest")
                    Updater.preview(found, beta = true, at = now0); run(2600); still("beta-found")
                    Updater.preview(latest, beta = true, at = now0); run(1600); still("beta-latest")
                    UiPref.updLook = 1; run(1600); still("beta-fixed-art"); UiPref.updLook = 0; run(500)
                    nav.back(); run(700)
                    Updater.preview(stable, beta = false, at = now0); Updater.dialog = stable; run(2600); still("stable-dialog"); Updater.dialog = null; run(500)
                    Updater.preview(found, beta = true, at = now0); Updater.dialog = found; run(2600); still("beta-dialog"); Updater.dialog = null; run(500)
                }
            }
        } finally { srv.stop(0); AppTheme.set(0); HomeLayout.pickCont(0); UiPref.libProfileEdge = 0; UiPref.userEdge = 0 }
    }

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
                clip?.let { f -> im.encodeToData(EncodedImageFormat.JPEG, 92)!!.use { File(f, "%04d.jpg".format(frame++)).writeBytes(it.bytes) } }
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
        const val NOTES = "## 改进\n- 播放页五种样式都能在电脑上调音量，能拖也能滚轮调\n- 面板都能往下拉收起，右上角统一成 ×\n\n## 修复\n- 控制别的设备时，Ctrl+↑/↓ 调的是那台设备的音量"
    }
}
