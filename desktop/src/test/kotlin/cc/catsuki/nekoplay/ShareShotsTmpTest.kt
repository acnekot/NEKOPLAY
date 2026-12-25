package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

class ShareShotsTmpTest {
    private val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private fun fill(c: Int) = Paint().apply { color = c; isAntiAlias = true }
    private fun face() = Surface.makeRasterN32Premul(200, 200).run {
        canvas.clear(0xFFF2A541.toInt()); canvas.drawCircle(100f, 78f, 40f, fill(0xFFFFF3DC.toInt())); canvas.drawCircle(100f, 200f, 72f, fill(0xFFFFF3DC.toInt()))
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private inner class Ui(val scene: UiScene, val d: Float) {
        val nav get() = Keys.nav!!
        var now = 0L
        fun run(ms: Long) { val end = now + ms; while (now < end) { scene.render(now).close(); Thread.sleep(8); now += 16 } }
        fun click(x: Int, y: Int) {
            val at = Offset(x * d, y * d)
            scene.send(PointerEventType.Move, at, now); run(32)
            scene.send(PointerEventType.Press, at, now); run(64)
            scene.send(PointerEventType.Release, at, now)
            scene.send(PointerEventType.Move, Offset(-10f, -10f), now); run(1100)
        }
        fun shot(n: String) { run(300); scene.render(now).use { File(dir, "$n.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
    }

    @Composable private fun Bar() = Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 26.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        T("NEKOPLAY", Fs.HEAD + 2, w = 900, ls = .01f); Spacer(Modifier.weight(1f)); TopActions(40.dp, 20.dp, 28.dp); Spacer(Modifier.width(10.dp))
        NIcon("s|M5 12h14", 18.dp); Spacer(Modifier.width(26.dp)); NIcon("s|M5 5h14v14H5z", 16.dp); Spacer(Modifier.width(26.dp)); NIcon(NIcons.close, 14.dp); Spacer(Modifier.width(16.dp))
    }

    private fun ui(w: Int, h: Int, d: Float, pc: Boolean = false, body: Ui.() -> Unit) {
        Screen.wide = w >= 900
        val s = UiScene((w * d).toInt(), (h * d).toInt(), Density(d)) { NekoTheme { if (pc) Root(chrome = { Bar() }) else Root() } }
        try {
            Ui(s, d).apply {
                run(64); if (Onboard.showing) Onboard.finish()
                nav.stack.clear(); nav.tab = 0; nav.player = false; run(900); body()
            }
        } finally { s.close() }
    }

    @Test fun shots() {
        dir ?: return
        val pic = face()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pic.size.toLong()); ex.responseBody.use { it.write(pic) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val songs = listOf(Track("sh0", "雨后的街角", "林间", "雨季", 200_000, null))
        TestEnv.boot(PlayState(songs, 0, playing = false, format = "flac", queueGen = -1))
        I18n.set(I18n.ZH_CN); ThemePref.set(2)
        runBlocking { for ((id, name) in listOf("shota" to "示例音源", "shotb" to "另一个音源")) Plugins.importAll("// @id $id\n// @name $name\n// @version 1.0.0\n// @api 4\nnk.register({ setCookie(c) { return { ok: true }; }, search() { return { items: [], total: 0 }; } });") }
        fun step(n: String, f: () -> Unit) = runCatching(f).onFailure { println("SHOTFAIL $n $it"); it.printStackTrace() }
        try {
            for (icon in listOf(false, true)) step("phone$icon") {
                UiPref.cornerMenu = icon
                val k = if (icon) "menu" else "avatar"
                ui(412, 892, 2f) {
                    Store.profile.value = Profile("@shota:1", "好奇猫", "$base/av.png"); run(600)
                    shot("m-$k-home"); click(382, 27); shot("m-$k-tap"); println("SHOTFAIL? stack ${nav.stack.toList()}")
                    click(382, 27); println("SHOTFAIL? twice ${nav.stack.toList()}")
                }
            }
            UiPref.cornerMenu = false
            step("out") { ui(412, 892, 2f) { Store.profile.value = null; run(300); click(382, 27); shot("m-out-tap") } }
            step("pc") {
                ui(1280, 760, 1.5f, pc = true) {
                    Store.profile.value = Profile("@shota:1", "好奇猫", "$base/av.png"); run(600)
                    shot("pc-home"); click(1280 - 8 - 16 - 14 - 26 - 16 - 26 - 18 - 10 - 20, 30); shot("pc-tap"); println("SHOTFAIL? pc ${nav.stack.toList()}")
                }
            }
        } finally { srv.stop(0); Screen.wide = false; ThemePref.set(0); I18n.set(I18n.AUTO); Store.profile.value = null; Engine.state.value = PlayState() }
    }
}
