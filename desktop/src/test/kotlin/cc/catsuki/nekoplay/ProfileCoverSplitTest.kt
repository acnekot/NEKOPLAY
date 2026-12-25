package cc.catsuki.nekoplay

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
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 个人封面（只管曲库顶上）、全局背景图（整个应用的底图）和用户主页各管各的：
 * 主页图左红右绿，自定义封面是蓝色，全局背景图是黄色，看各处是什么颜色。
 */
class ProfileCoverSplitTest {
    private lateinit var srv: HttpServer
    private lateinit var src: JsSource
    private var which by mutableIntStateOf(0)
    private var clock = 0L
    private var keepProf: Profile? = null
    private var keepAcc = emptyMap<String, String>()

    private fun png(left: Int, right: Int = left, w: Int = 900, h: Int = 480): ByteArray = Surface.makeRasterN32Premul(w, h).run {
        canvas.drawRect(Rect.makeWH(w / 2f, h.toFloat()), Paint().apply { color = left })
        canvas.drawRect(Rect.makeXYWH(w / 2f, 0f, w / 2f, h.toFloat()), Paint().apply { color = right })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @BeforeTest fun setUp() {
        TestEnv.init(); Bg.init()
        val home = png(RED, GREEN); val avatar = png(0xFF808080.toInt())
        srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val b = if (ex.requestURI.path == "/bg.png") home else avatar
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        src = runBlocking {
            Plugins.importAll(
                """
                // @id _pcsplit
                // @name 测试音源
                // @type source
                // @version 1.0.0
                // @api 4
                const B = '$base';
                nk.register({
                  search() { return []; }, stream() { return null; },
                  loginQr() { return null; }, loginCheck() { return null; },
                  account() { return { uid: '1', name: '测试用户', avatar: B + '/av.png' }; },
                  user(id) { return { uid: id, name: '用户' + id, avatar: B + '/av.png', bg: B + '/bg.png', signature: '', level: 1, follows: 1, fans: 1 }; },
                });
                """.trimIndent(),
            ).also { it.start() }
        }
        keepProf = Store.profile.value; keepAcc = PluginStore.accounts.value
        Store.profile.value = Profile(Plugins.wrap(src.id, "1"), "测试用户", "$base/av.png")
        PluginStore.accounts.value = mapOf(src.id to "测试用户")
        resetCover(); Bg.clear()
    }

    @AfterTest fun tearDown() {
        srv.stop(0)
        Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(src.id)
        ProfileBg.clear(); resetCover(); Bg.clear(); Bg.blur = 0f; Bg.alpha = .6f; Bg.resetTransform()
    }

    private fun resetCover() {
        UiPref.libProfileBg = 0; UiPref.libProfileBlur = 0; UiPref.libProfileFade = PROFILE_FADE_DEFAULT; UiPref.libProfileH = PROFILE_H_DEFAULT
        UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileY = 0; UiPref.save()
    }

    private fun tuneCover() {
        runBlocking { ProfileBg.set(png(BLUE)) }
        UiPref.libProfileBg = 1; UiPref.libProfileBlur = 20; UiPref.libProfileFade = 20; UiPref.libProfileH = 240
        UiPref.libProfileZoom = 250; UiPref.libProfileX = 100; UiPref.libProfileY = -60; UiPref.save()
    }

    private fun globalBg() = runBlocking {
        Bg.apply(BgDraft().apply { src = Bg.decodeBytes(png(YELLOW)); shown = src; newImage = true; blur = 0f; alpha = 1f; scale = 1f; ox = 0f; oy = 0f })
    }

    /** 和应用里一样：底色 → 全局背景图 → 页面 */
    private fun <R> scene(body: (shot: (Int) -> IntArray) -> R): R {
        val nav = Nav()
        val sc = ImageComposeScene(W, H, Density(1f)) {
            NekoTheme {
                CompositionLocalProvider(LocalNav provides nav) {
                    Box(Modifier.fillMaxSize().backdrop()) {
                        BgLayer()
                        when (which) {
                            LIBRARY -> LibraryPage()
                            ME -> UserPage(Page.User(Plugins.wrap(src.id, "1"), "测试用户"))
                            else -> UserPage(Page.User(Plugins.wrap(src.id, "2"), "别人"))
                        }
                    }
                }
            }
        }
        return try {
            body { page ->
                which = page
                repeat(90) { sc.render(clock * 1_000_000).close(); Thread.sleep(12); clock += 20 }
                sc.render(clock * 1_000_000).use { img -> Bitmap.makeFromImage(img).use { b -> IntArray(W * H) { b.getColor(it % W, it / W) } } }
            }
        } finally { sc.close() }
    }

    private fun near(a: Int, b: Int, d: Int = 40) = listOf(16, 8, 0).all { abs((a shr it and 255) - (b shr it and 255)) <= d }
    private fun IntArray.at(x: Int, y: Int) = this[y * W + x]

    /** 顶上 150dp 横幅，头像和按钮都在这下面 */
    private fun IntArray.banner() = copyOf(W * 100)

    @Test fun userPagesKeepTheirOwnImage() = scene { shot ->
        val me = shot(ME); val other = shot(OTHER)
        assertTrue(near(me.at(20, 10), RED) && near(me.at(W - 20, 10), GREEN), "我的主页原来是左红右绿的主页图")
        tuneCover()
        val lib = shot(LIBRARY)
        assertTrue(near(lib.at(20, 10), BLUE), "曲库顶上换成蓝色自定义封面")
        assertContentEquals(me.banner(), shot(ME).banner(), "选了自定义封面、调了模糊和缩放，我的主页还是原图")
        assertContentEquals(other.banner(), shot(OTHER).banner(), "别人的主页也不受影响")
        UiPref.libProfileBg = 2
        assertContentEquals(me.banner(), shot(ME).banner(), "关掉个人封面，我的主页照样有主页图")
    }

    @Test fun coverAndGlobalBackgroundDoNotTouchEachOther() = scene { shot ->
        tuneCover()
        val cover = assertNotNull(ProfileBg.image); val look = BannerLook.cover; val mode = UiPref.libProfileBg
        val before = shot(LIBRARY)
        globalBg()
        val with = shot(LIBRARY)
        assertTrue(Bg.on)
        assertEquals(cover, ProfileBg.image, "设全局背景图不改封面图"); assertEquals(look, BannerLook.cover); assertEquals(mode, UiPref.libProfileBg)
        for (x in listOf(20, W / 2, W - 20)) assertTrue(near(before.at(x, 10), BLUE) && near(with.at(x, 10), BLUE), "全局背景开关前后，封面不渐隐的那一段都是封面本身的颜色")

        val g = assertNotNull(Bg.image); val bgState = listOf(Bg.blur, Bg.alpha, Bg.scale, Bg.ox, Bg.oy)
        UiPref.libProfileBlur = 5; UiPref.libProfileZoom = 180; UiPref.libProfileX = -40; UiPref.save()
        runBlocking { ProfileBg.set(png(RED)) }
        assertEquals(g, Bg.image, "换封面不改全局背景图"); assertEquals(bgState, listOf(Bg.blur, Bg.alpha, Bg.scale, Bg.ox, Bg.oy))
        ProfileBg.clear(); UiPref.libProfileBg = 0; UiPref.save()
        assertTrue(Bg.on && File(Plat.impl.filesDir, "bg.jpg").isFile, "清除封面不删全局背景图")
        runBlocking { ProfileBg.set(png(BLUE)) }
        Bg.clear()
        assertFalse(Bg.on); assertTrue(File(Plat.impl.filesDir, "profile_bg.jpg").isFile && ProfileBg.image != null, "移除全局背景图不删封面")
    }

    /** 横幅下缘以前盖的是页面底色：开着全局背景图时，头像后面会横着多出一条底色 */
    @Test fun bannerFadesIntoTheGlobalBackground() {
        tuneCover(); UiPref.libProfileFade = 60; UiPref.save()
        globalBg()
        scene { shot ->
            for ((page, name) in listOf(LIBRARY to "曲库", ME to "我的主页")) {
                val px = shot(page)
                // 最左边两列没有文字和头像：从横幅底到再往下一段，都该是黄色的全局背景图
                val h = if (page == LIBRARY) 240 else 150
                for (y in h - 4..h + 30) assertTrue(near(px.at(2, y), YELLOW, 14), "$name 横幅下缘 y=$y 应露出全局背景图，实际 ${Integer.toHexString(px.at(2, y))}")
            }
        }
    }

    private companion object {
        const val W = 412
        const val H = 892
        const val LIBRARY = 0
        const val ME = 1
        const val OTHER = 2
        const val RED = 0xFFE0402A.toInt()
        const val GREEN = 0xFF20C040.toInt()
        const val BLUE = 0xFF2050F0.toInt()
        const val YELLOW = 0xFFE8D030.toInt()
    }
}
