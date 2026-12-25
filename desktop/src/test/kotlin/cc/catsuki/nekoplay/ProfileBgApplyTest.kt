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
 * 个人封面：在设置页里换图、调位置后，回到曲库要立刻生效，重启后也一样；「我的主页」一直是账号自己的原图。
 * 主页图画成红色，自定义图画成蓝色，看横幅那一块是什么颜色。
 */
class ProfileBgApplyTest {
    private var lastGreen = 0
    private fun solid(color: Int, w: Int = 900, h: Int = 480): ByteArray = Surface.makeRasterN32Premul(w, h).run {
        canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), Paint().apply { this.color = color })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    /** 左半红、右半绿的主页图：看位置和缩放有没有生效 */
    private fun halves(w: Int = 900, h: Int = 480): ByteArray = Surface.makeRasterN32Premul(w, h).run {
        canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w / 2f, h.toFloat()), Paint().apply { color = 0xFFE0402A.toInt() })
        canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(w / 2f, 0f, w / 2f, h.toFloat()), Paint().apply { color = 0xFF20C040.toInt() })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    /** 图里偏红 / 偏蓝的像素各占多少（千分比）；[top] 只看最上面这么多像素，用户主页下面的歌单行带主色图标，不该算进来 */
    private fun tint(img: Image, top: Int = Int.MAX_VALUE): Pair<Int, Int> {
        val b = Bitmap.makeFromImage(img)
        var red = 0; var blue = 0; var n = 0; var green = 0
        for (y in 0 until minOf(b.height, top) step 4) for (x in 0 until b.width step 4) {
            val c = b.getColor(x, y); val r = c shr 16 and 255; val g = c shr 8 and 255; val bl = c and 255
            n++
            if (r > 150 && r > bl + 80 && r > g + 60) red++
            if (bl > 150 && bl > r + 80 && bl > g + 40) blue++
            if (g > 140 && g > r + 60 && g > bl + 60) green++
        }
        lastGreen = green * 1000 / n
        return red * 1000 / n to blue * 1000 / n
    }

    @Test fun appliesOutsideAndAfterRestart() {
        TestEnv.init()
        val shots = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val imgs = mapOf("/av.png" to solid(0xFF808080.toInt(), 200, 200), "/bg.png" to solid(0xFFE0402A.toInt()))
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val b = imgs[ex.requestURI.path] ?: imgs["/bg.png"]!!
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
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
        fun ImageComposeScene.settle(name: String, top: Int = Int.MAX_VALUE): Pair<Int, Int> {
            repeat(90) { render(t * 1_000_000); Thread.sleep(20); t += 20 }
            val img = render(t * 1_000_000)
            shots?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            return tint(img, top).also { println("PBG $name red=${it.first}‰ blue=${it.second}‰ green=$lastGreen‰") }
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
                val me1 = sc.settle("5-me-custom", top = BANNER_PX)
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
            kotlin.test.assertTrue(me1.first > 20 && me1.second < 5, "我的主页不跟自定义封面走，应还是红色主页图：$me1")
            kotlin.test.assertTrue(after.second > 20 && after.first < 5, "重启后曲库应还是蓝色自定义图：$after")
        } finally {
            srv.stop(0)
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id)
            ProfileBg.clear(); UiPref.libProfileBg = 0; UiPref.save()
        }
    }

    /** 主页图模式下在设置页调缩放、位置、高度、模糊，回到曲库要跟着变，「我的主页」保持原样；调完马上离开页面、再重启也不丢 */
    @Test fun tuningAppliesOutside() {
        TestEnv.init()
        val shots = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val split = halves()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val b = if (ex.requestURI.path == "/bg.png") split else solid(0xFF808080.toInt(), 200, 200)
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val s = kotlinx.coroutines.runBlocking {
            Plugins.importAll(
                """
                // @id _pbgtune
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
        fun ImageComposeScene.settle(name: String, frames: Int = 90, top: Int = Int.MAX_VALUE): Pair<Int, Int> {
            repeat(frames) { render(t * 1_000_000); Thread.sleep(20); t += 20 }
            val img = render(t * 1_000_000)
            shots?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            return tint(img, top).also { println("PBG $name red=${it.first}‰ blue=${it.second}‰ green=$lastGreen‰") }
        }
        try {
            Store.profile.value = Profile(uid, "测试用户", "$base/av.png")
            PluginStore.accounts.value = mapOf(s.id to "测试用户")
            UiPref.libProfileBg = 0; UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileY = 0; UiPref.save()
            val sc = scene()
            val g0: Int; val g1: Int; val gMe0: Int; val gMe: Int
            try {
                sc.settle("t1-library-default"); g0 = lastGreen
                which = 2
                sc.settle("t1-me-default", top = BANNER_PX); gMe0 = lastGreen
                which = 1
                sc.settle("t2-page")
                // 像在预览里拖到最右、放大：拖完马上返回，不等停手存盘
                UiPref.libProfileZoom = 250; UiPref.libProfileX = 100
                sc.settle("t3-page-tuned", 2)
                which = 0
                sc.settle("t4-library-tuned"); g1 = lastGreen
                which = 2
                sc.settle("t5-me-tuned", top = BANNER_PX); gMe = lastGreen
            } finally { sc.close() }
            UiPref.libProfileZoom = 100; UiPref.libProfileX = 0
            UiPref.load()
            which = 0
            val sc2 = scene()
            val g2 = try { sc2.settle("t6-library-restart"); lastGreen } finally { sc2.close() }
            kotlin.test.assertTrue(g1 > g0 + 20, "曲库应跟着往右挪、放大，绿色变多：$g0 → $g1")
            kotlin.test.assertTrue(gMe0 > 5, "我的主页右半边是绿色：$gMe0")
            kotlin.test.assertEquals(gMe0, gMe, "调封面不该动到我的主页")
            kotlin.test.assertEquals(250, UiPref.libProfileZoom, "调完马上离开，重启后缩放也该在")
            kotlin.test.assertEquals(100, UiPref.libProfileX, "调完马上离开，重启后位置也该在")
            kotlin.test.assertTrue(g2 > g0 + 20, "重启后曲库还是挪过的样子：$g0 → $g2")
        } finally {
            srv.stop(0)
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id)
            UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileBg = 0; UiPref.save()
        }
    }

    /**
     * 曲库常驻不重建（手机和电脑都是）：主页图在别处换了（官方 App 里改了背景），
     * 进「我的主页」或这一页拿到新图后，回到曲库也要换成新图，不能一直停在启动时那张。
     */
    @Test fun residentLibraryFollowsNewHomeImage() {
        TestEnv.init()
        val shots = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val red = solid(0xFFE0402A.toInt()); val green = solid(0xFF20C040.toInt())
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val b = when (path) { "/red.png" -> red; "/green.png" -> green; else -> solid(0xFF808080.toInt(), 200, 200) }
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val s = kotlinx.coroutines.runBlocking {
            Plugins.importAll(
                """
                // @id _pbgres
                // @name 测试音源
                // @type source
                // @version 1.0.0
                // @api 4
                const B = '$base';
                let n = 0;
                nk.register({
                  search() { return []; }, stream() { return null; },
                  loginQr() { return null; }, loginCheck() { return null; },
                  account() { return { uid: '1', name: '测试用户', avatar: B + '/av.png' }; },
                  user(id) { n++; return { uid: id, name: '测试用户', avatar: B + '/av.png', bg: B + (n == 1 ? '/red.png' : '/green.png'), signature: '', level: 1, follows: 1, fans: 1 }; },
                });
                """.trimIndent(),
            ).also { it.start() }
        }
        val keepProf = Store.profile.value
        val keepAcc = PluginStore.accounts.value
        val uid = Plugins.wrap(s.id, "1")
        var which by mutableIntStateOf(0)
        val nav = Nav()
        // 和应用里一样：曲库一直在，子页面盖在上面
        val sc = ImageComposeScene(824, 1784, Density(2f)) {
            NekoTheme {
                CompositionLocalProvider(LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().background(c.page)) {
                        LibraryPage()
                        if (which != 0) Box(Modifier.fillMaxSize().background(c.page)) { if (which == 1) ProfileBgPage() else UserPage(Page.User(uid, "测试用户")) }
                    }
                }
            }
        }
        var t = 0L
        fun settle(name: String): Pair<Int, Int> {
            repeat(90) { sc.render(t * 1_000_000); Thread.sleep(20); t += 20 }
            val img = sc.render(t * 1_000_000)
            shots?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            return tint(img).also { println("PBG $name red=${it.first}‰ blue=${it.second}‰ green=$lastGreen‰") }
        }
        try {
            Store.profile.value = Profile(uid, "测试用户", "$base/av.png")
            PluginStore.accounts.value = mapOf(s.id to "测试用户")
            UiPref.libProfileBg = 0; UiPref.save()
            val r0 = settle("r1-library-red")
            // 主页图在别处换了：音源下一次再给就是新的绿色图
            which = 2
            val rMe = settle("r2-me-green"); val gMe = lastGreen
            which = 1
            settle("r3-page"); val gPage = lastGreen
            which = 0
            val r1 = settle("r4-library-after"); val g1 = lastGreen
            kotlin.test.assertTrue(r0.first > 20, "一开始曲库是红色主页图：$r0")
            kotlin.test.assertTrue(gMe > 20, "我的主页拿到新的绿色主页图：$rMe")
            kotlin.test.assertTrue(gPage > 20, "设置页预览也是新的绿色主页图")
            kotlin.test.assertTrue(g1 > 20 && r1.first < 5, "回到曲库要换成新的绿色主页图：$r1 green=$g1")
        } finally {
            sc.close(); srv.stop(0)
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id)
        }
    }

    private companion object {
        /** 用户主页顶上的横幅，头像上缘以上那一段：2 倍屏 100dp */
        const val BANNER_PX = 200
    }
}
