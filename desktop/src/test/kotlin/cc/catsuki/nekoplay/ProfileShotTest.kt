package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test

/** 临时：曲库个人资料背景图（横幅）出图（设了 SHOT_DIR 才跑），图和资料都是程序画的、编的 */
class ProfileShotTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** 亮色的示例主页图：斜向渐变加几个圆，故意画得花一点，看字清不清楚 */
    private fun bg(a: Int, b: Int, w: Int = 1200, h: Int = 640): ByteArray = Surface.makeRasterN32Premul(w, h).run {
        for (k in 0 until w + h step 6) {
            val f = k / (w + h).toFloat()
            val r = ((a shr 16 and 255) + ((b shr 16 and 255) - (a shr 16 and 255)) * f).toInt()
            val g = ((a shr 8 and 255) + ((b shr 8 and 255) - (a shr 8 and 255)) * f).toInt()
            val bl = ((a and 255) + ((b and 255) - (a and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = rgb(r, g, bl); strokeWidth = 8f })
        }
        canvas.drawCircle(w * .78f, h * .3f, h * .32f, Paint().apply { color = 0x66FFFFFF })
        canvas.drawCircle(w * .2f, h * .75f, h * .22f, Paint().apply { color = 0x55FFF2A0 })
        canvas.drawCircle(w * .5f, h * .15f, h * .12f, Paint().apply { color = 0x4400E0FF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        val imgs = mapOf(
            "/av.png" to bg(0xF2A65A, 0xD9485F, 400, 400), "/av2.png" to bg(0x7A5AF2, 0x48B9D9, 400, 400),
            "/bg.png" to bg(0xFFD166, 0xEF476F), "/bg2.png" to bg(0x06D6A0, 0x118AB2),
        )
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> val b = imgs[ex.requestURI.path] ?: imgs["/bg.png"]!!; ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        fun script(id: String, name: String, body: String) = """
            // @id $id
            // @name $name
            // @type source
            // @version 1.0.0
            // @api 4
            const B = '$base';
            nk.register({
              search() { return []; }, stream() { return null; },
              loginQr() { return null; }, loginCheck() { return null; },
              $body
            });
        """.trimIndent()
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll(script("_pshot", "网易云音乐", """
              account() { return { uid: '1', name: '橘子汽水', avatar: B + '/av.png' }; },
              user(id) { return { uid: id, name: '橘子汽水', avatar: B + '/av.png', bg: B + '/bg.png', signature: '下雨天适合听歌', level: 8, listened: 3620, follows: 42, fans: 97, createDays: 2300 }; },
              vipInfo() { return { name: '黑胶 VIP', level: 5 }; },
        """)).also { it.start() } }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepProf = Store.profile.value
        val keepAcc = PluginStore.accounts.value
        I18n.set(I18n.ZH_CN)
        val uid = Plugins.wrap(s.id, "1")
        var s2: JsSource? = null
        fun render(name: String, wide: Boolean, dark: Boolean, content: @Composable () -> Unit) {
            ThemePref.set(if (dark) 2 else 1)
            AppTheme.set(0)
            Plat.impl = if (wide) real else phone
            Screen.wide = wide
            val nav = Nav()
            val (w, h, dens) = if (wide) Triple(1100, 760, 1.5f) else Triple(412, 892, 2f)
            val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) {
                NekoTheme { CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(c.page)) { content() } } }
            }
            try {
                var t = 0L
                repeat(110) { scene.render(t * 1_000_000); Thread.sleep(20); t += 20 }
                File(out, "$name-${if (dark) "dark" else "light"}.png").writeBytes(scene.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } finally { scene.close() }
        }
        try {
            Stats.days.value = mapOf("2026-12-20" to 30_000L, "2026-12-21" to 16_000L)
            Store.profile.value = Profile(uid, "橘子汽水", "$base/av.png")
            PluginStore.accounts.value = mapOf(s.id to "橘子汽水")
            val settings: @Composable () -> Unit = { val pal = c; androidx.compose.foundation.lazy.LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp)) { settingsLayoutSection(Nav(), pal) } }
            for (d in listOf(false, true)) render("default", false, d) { LibraryPage() }
            UiPref.libProfileBlur = 30
            render("blur", false, false) { LibraryPage() }
            render("blur", false, true) { LibraryPage() }
            render("me-blur", false, true) { UserPage(Page.User(uid, "橘子汽水")) }
            UiPref.libProfileBlur = 0
            UiPref.libProfileFade = 10
            render("fade-narrow", false, false) { LibraryPage() }
            UiPref.libProfileFade = 100
            render("fade-wide", false, false) { LibraryPage() }
            render("fade-wide", false, true) { LibraryPage() }
            UiPref.libProfileFade = PROFILE_FADE_DEFAULT
            render("settings", false, false, settings)
            for (d in listOf(false, true)) render("page", false, d) { ProfileBgPage() }
            // 调过的样子：高一点、放大、往右下挪、轻微模糊
            UiPref.libProfileH = 210; UiPref.libProfileZoom = 160; UiPref.libProfileX = 60; UiPref.libProfileY = 40; UiPref.libProfileBlur = 8
            render("page-tuned", false, false) { ProfileBgPage() }
            render("tuned", false, true) { LibraryPage() }
            render("me-tuned", false, false) { UserPage(Page.User(uid, "橘子汽水")) }
            UiPref.libProfileH = PROFILE_H_DEFAULT; UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileY = 0; UiPref.libProfileBlur = 0
            render("wide", true, true) { LibraryPage() }
            render("wide", true, false) { LibraryPage() }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0); UiPref.libProfile = true
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id); s2?.let { Plugins.delete(it.id) }
            Screen.wide = false; Stats.days.value = emptyMap(); libProfileStartPage = 0; UiPref.libProfileBg = 0; ProfileBg.image = null; UiPref.libProfileBlur = 0; UiPref.libProfileFade = PROFILE_FADE_DEFAULT; UiPref.libProfileH = PROFILE_H_DEFAULT; UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileY = 0
        }
    }
}
