package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test

class ShareShotsTmpTest {
    private val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private fun fill(c: Int) = Paint().apply { color = c; isAntiAlias = true }
    private fun cover() = Surface.makeRasterN32Premul(900, 900).run {
        for (k in 0 until 1800 step 6) {
            val f = k / 1800f
            fun ch(a: Int, b: Int) = (a + (b - a) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(40, 24) shl 16) or (ch(170, 52) shl 8) or ch(160, 150); strokeWidth = 9f })
        }
        canvas.drawCircle(600f, 330f, 190f, fill(0x55FFFFFF)); canvas.drawCircle(255f, 630f, 150f, fill(0x33000000))
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }
    private fun face() = Surface.makeRasterN32Premul(200, 200).run {
        canvas.clear(0xFFF2A541.toInt()); canvas.drawCircle(100f, 78f, 40f, fill(0xFFFFF3DC.toInt())); canvas.drawCircle(100f, 200f, 72f, fill(0xFFFFF3DC.toInt()))
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private class UiThread : CoroutineDispatcher() {
        private val tasks = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private inner class Ui(val scene: ImageComposeScene, val thread: UiThread, val d: Float) {
        val nav get() = Keys.nav!!
        var now = 0L
        fun run(ms: Long) { val end = now + ms; while (now < end) { thread.drain(); scene.render(now * 1_000_000).close(); Thread.sleep(8); now += 16 } }
        fun click(x: Int, y: Int) {
            val at = Offset(x * d, y * d)
            scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = now); run(32)
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = now); run(64)
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = now)
            scene.sendPointerEvent(PointerEventType.Move, Offset(-10f, -10f), timeMillis = now); run(900)
        }
        fun shot(n: String) { run(300); scene.render(now * 1_000_000).use { File(dir, "$n.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
    }

    @Composable private fun Bar() = Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 26.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        T("NEKOPLAY", Fs.HEAD + 2, w = 900, ls = .01f); Spacer(Modifier.weight(1f)); TopActions(40.dp, 20.dp, 28.dp); Spacer(Modifier.width(10.dp))
        NIcon("s|M5 12h14", 18.dp); Spacer(Modifier.width(26.dp)); NIcon("s|M5 5h14v14H5z", 16.dp); Spacer(Modifier.width(26.dp)); NIcon(NIcons.close, 14.dp); Spacer(Modifier.width(16.dp))
    }

    private fun ui(w: Int, h: Int, d: Float, pc: Boolean = false, body: Ui.() -> Unit) {
        Screen.wide = w >= 900
        val th = UiThread()
        val s = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d), th) { NekoTheme { if (pc) Root(chrome = { Bar() }) else Root() } }
        try {
            Ui(s, th, d).apply {
                run(64); if (Onboard.showing) Onboard.finish()
                nav.stack.clear(); nav.tab = 0; nav.player = false; run(900); body()
            }
        } finally { s.close() }
    }

    @Test fun shots() {
        dir ?: return
        val pics = mapOf("/cover.png" to cover(), "/av.png" to face())
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> val b = pics[ex.requestURI.path] ?: pics["/cover.png"]!!; ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val songs = listOf("雨后的街角" to "林间", "风停在海边" to "南岸乐队", "夜航船" to "白鹭").mapIndexed { i, (n, a) -> Track("sh$i", n, a, "雨季", 200_000, "$base/cover.png") }
        TestEnv.boot(PlayState(songs, 0, playing = true, format = "flac", queueGen = -1))
        I18n.set(I18n.ZH_CN); ThemePref.set(2)
        Store.profile.value = Profile("1", "好奇猫", "$base/av.png")
        val ls = listOf("作词：林间" to null, "作曲：林间/白鹭" to null, "街灯一盏一盏亮起来" to "One by one the street lights come on", "雨停在你走过的转角" to "The rain stops at the corner you passed",
            "我把伞留在了门口" to "I left the umbrella by the door", "等风把云吹散" to "Waiting for the wind to clear the clouds", "就能看见你说的那片海" to "Then I'll see the sea you told me about",
            "潮水一遍遍退回去" to "The tide keeps going back", "把脚印也带走" to "Taking the footprints too", "夜色慢慢落下来，盖住了整座小城和远处的灯塔" to "Night falls slowly over the little town and the lighthouse far away",
            "归途还很远" to "The way home is still long").mapIndexed { i, (a, b) -> LyricLine(i * 5_000L, a, b) }
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, "sh0", ls)
        Engine.position.value = 16_000L
        fun step(n: String, f: () -> Unit) = runCatching(f).onFailure { println("SHOTFAIL $n $it"); it.printStackTrace() }
        try {
            step("phone") {
                PlayerLayout.setStyle(0)
                ui(412, 892, 2f) {
                    shot("m-home-avatar"); UiPref.cornerMenu = true; shot("m-home-menu")
                    click(382, 27); shot("m-home-menu-open"); nav.menu = false; UiPref.cornerMenu = false
                    nav.player = true; run(1200); shot("m-player-share"); UiPref.playerCorner = 1; shot("m-player-hide"); UiPref.playerCorner = 0; run(600)
                    click(382, 27); shot("m-share")
                    nav.share = null; run(500); nav.lyrics = true; run(900); shot("m-lyrics-share"); nav.lyrics = false; nav.player = false; run(600)
                    nav.push(Page.SetSub("home")); run(900); shot("m-set-home"); nav.pop(); nav.push(Page.SetSub("layout")); run(900); shot("m-set-player")
                }
            }
            step("cover") { PlayerLayout.setStyle(1); ui(412, 892, 2f) { nav.player = true; run(1500); shot("m-cover-share") } }
            step("spotify") {
                PlayerLayout.setStyle(4)
                ui(412, 892, 2f) { nav.player = true; run(1500); shot("m-sp"); nav.share = songs[0]; run(1200); shot("m-share-sp"); I18n.set(I18n.EN); shot("m-share-en"); I18n.set(I18n.ZH_CN); nav.share = songs[1]; run(900); shot("m-share-nolyric") }
                PlayerLayout.setStyle(0); ThemePref.set(1)
                ui(412, 892, 2f) { nav.share = songs[0]; run(1200); shot("m-share-light") }
                ThemePref.set(2)
                ui(860, 400, 2f) { nav.share = songs[0]; run(1200); shot("m-share-land") }
            }
            step("pc") {
                ui(1280, 760, 1.5f, pc = true) {
                    shot("pc-home"); nav.player = true; run(1200); shot("pc-player"); nav.share = songs[0]; run(1200); shot("pc-share")
                    UiPref.playerCorner = 1; nav.share = null; run(900); shot("pc-player-hide"); UiPref.playerCorner = 0
                }
                PlayerLayout.setStyle(4)
                ui(1280, 760, 1.5f, pc = true) { nav.player = true; run(1200); nav.share = songs[0]; run(1200); shot("pc-share-sp") }
            }
            step("cards") {
                val pick = ls.subList(3, 6); val many = ls.subList(2, 10)
                fun card(n: String, w: Int, h: Int, body: @Composable () -> Unit) {
                    val s = ImageComposeScene(1080, h, Density(1080f / w)) { NekoTheme { Box { body() } } }
                    var t = 0L
                    repeat(40) { s.render(t).close(); Thread.sleep(20); t += 16_000_000 }
                    s.render(t).use { File(dir, "$n.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }; s.close()
                }
                val b = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0xFF12544F), androidx.compose.ui.graphics.Color(0xFF101216)))
                card("card-neko", 340, 1200) { LyricCardFace(songs[0], pick, 0, true) }
                card("card-poster", 232, 1920) { LyricPoster(songs[0], pick, b, true) }
                card("card-poster-many", 232, 1920) { LyricPoster(songs[0], many, b, true) }
                card("card-poster-song", 232, 1920) { LyricPoster(songs[0], emptyList(), b, true) }
            }
        } finally { srv.stop(0); PlayerLayout.setStyle(0); Screen.wide = false; ThemePref.set(0); I18n.set(I18n.AUTO); Store.profile.value = null; Engine.state.value = PlayState() }
    }
}
