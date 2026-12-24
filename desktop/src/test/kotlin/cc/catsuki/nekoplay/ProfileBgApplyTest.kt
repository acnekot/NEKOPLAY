package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

/**
 * 个人资料背景：在设置页里换图、调位置后，回到曲库和「我的主页」要立刻生效，重启后也一样。
 * 主页图画成红色，自定义图画成蓝色，看横幅那一块是什么颜色。
 */
class ProfileBgApplyTest {
    private fun solid(color: Int, w: Int = 900, h: Int = 480): ByteArray = Surface.makeRasterN32Premul(w, h).run {
        canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), Paint().apply { this.color = color })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    /** 整张图里偏红 / 偏蓝的像素各占多少（千分比） */
    private fun tint(img: Image): Pair<Int, Int> {
        val b = Bitmap.makeFromImage(img)
        var red = 0; var blue = 0; var n = 0
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) {
            val c = b.getColor(x, y); val r = c shr 16 and 255; val g = c shr 8 and 255; val bl = c and 255
            n++
            if (r > 150 && r > bl + 80 && r > g + 60) red++
            if (bl > 150 && bl > r + 80 && bl > g + 40) blue++
        }
        return red * 1000 / n to blue * 1000 / n
    }

    @Test fun appliesOutsideAndAfterRestart() {
        TestEnv.init()
        val shots = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val imgs = mapOf("/av.png" to solid(0xFF808080.toInt(), 200, 200), "/bg.png" to solid(0xFFE0402A.toInt()))
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> val b = imgs[ex.requestURI.path] ?: imgs["/bg.png"]!!; ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val s = kotlinx.coroutines.runBlocking {
            Plugins.importAll(
                """
                // @id _pbgapply
                // @name 测试音源
                // @type source
                // @version 1.0.0
                // @api 4
                const B = '$base';
                nk.register({
                  search() { return []; }, stream() { return null; },
                  loginQr() { return null; }, loginCheck() { return null; },
                  account() { return { uid: '1', name: '测试用户', avatar: B + '/av.png' }; },
                  user(id) { return { uid: id, name: '测试用户', avatar: B + '/av.png', bg: B + '/bg.png', signature: '', level: 1, follows: 1, fans: 1 }; },
                });
                """.trimIndent(),
            ).also { it.start() }
        }
        val keepProf = Store.profile.value
        val keepAcc = PluginStore.accounts.value
        val uid = Plugins.wrap(s.id, "1")
        var which by mutableIntStateOf(0)
        val nav = Nav()
        fun scene() = ImageComposeScene(824, 1784, Density(2f)) {
            NekoTheme {
                CompositionLocalProvider(LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(c.page)) {
                        when (which) {
                            0 -> LibraryPage()
                            1 -> ProfileBgPage()
                            else -> UserPage(Page.User(uid, "测试用户"))
                        }
                    }
                }
            }
        }
        var t = 0L
        fun ImageComposeScene.settle(name: String): Pair<Int, Int> {
            repeat(90) { render(t * 1_000_000); Thread.sleep(20); t += 20 }
            val img = render(t * 1_000_000)
            shots?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            return tint(img).also { println("PBG $name red=${it.first}‰ blue=${it.second}‰") }
        }
        try {
            Store.profile.value = Profile(uid, "测试用户", "$base/av.png")
            PluginStore.accounts.value = mapOf(s.id to "测试用户")
            UiPref.libProfileBg = 0; UiPref.save()
            val sc = scene()
            val home = try {
                val lib0 = sc.settle("1-library-home")
                which = 1
                sc.settle("2-page-home")
                // 和选图回调做的一样：存图、切到自定义、存设置
                kotlinx.coroutines.runBlocking { ProfileBg.set(solid(0xFF2050F0.toInt())) }
                UiPref.libProfileBg = 1; UiPref.save()
                val page1 = sc.settle("3-page-custom")
                which = 0
                val lib1 = sc.settle("4-library-custom")
                which = 2
                val me1 = sc.settle("5-me-custom")
                listOf(lib0, page1, lib1, me1)
            } finally { sc.close() }
            // 重启：内存里的设置和图都清掉，从磁盘重新读
            UiPref.libProfileBg = 0; ProfileBg.image = null; ProfileBg.forget()
            UiPref.load()
            which = 0
            val sc2 = scene()
            val after = try { sc2.settle("6-library-restart") } finally { sc2.close() }
            val (lib0, page1, lib1, me1) = home
            kotlin.test.assertTrue(lib0.first > 20, "曲库一开始应显示红色主页图：$lib0")
            kotlin.test.assertTrue(page1.second > 20, "设置页预览应显示蓝色自定义图：$page1")
            kotlin.test.assertTrue(lib1.second > 20 && lib1.first < 5, "回到曲库应换成蓝色自定义图：$lib1")
            kotlin.test.assertTrue(me1.second > 20 && me1.first < 5, "我的主页应换成蓝色自定义图：$me1")
            kotlin.test.assertTrue(after.second > 20 && after.first < 5, "重启后曲库应还是蓝色自定义图：$after")
        } finally {
            srv.stop(0)
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id)
            ProfileBg.clear(); UiPref.libProfileBg = 0; UiPref.save()
        }
    }
}
