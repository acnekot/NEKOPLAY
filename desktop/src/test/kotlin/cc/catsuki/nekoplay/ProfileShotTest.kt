package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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

/** 临时：曲库个人资料出图（设了 SHOT_DIR 才跑） */
class ProfileShotTest {
    private fun png(a: Int, b: Int): ByteArray = Surface.makeRasterN32Premul(400, 400).run {
        for (k in 0 until 800 step 6) {
            val f = k / 800f
            val r = ((a shr 16 and 255) + ((b shr 16 and 255) - (a shr 16 and 255)) * f).toInt()
            val g = ((a shr 8 and 255) + ((b shr 8 and 255) - (a shr 8 and 255)) * f).toInt()
            val bl = ((a and 255) + ((b and 255) - (a and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl; strokeWidth = 8f })
        }
        canvas.drawCircle(200f, 200f, 90f, Paint().apply { color = 0x55FFFFFF })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private fun script(id: String, name: String, base: String, body: String) = """
        // @id $id
        // @name $name
        // @type source
        // @version 1.0.0
        // @api 4
        const AV = '$base/av.png', AV2 = '$base/av2.png', CV = '$base/cv.png';
        nk.register({
          search() { return []; }, stream() { return null; },
          loginQr() { return null; }, loginCheck() { return null; },
          $body
        });
    """.trimIndent()

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        val av = png(0xF2A65A, 0xD9485F); val av2 = png(0x7A5AF2, 0x48B9D9); val cv = png(0x3A6FD8, 0x58C4A8)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> val b = when { ex.requestURI.path.contains("av2") -> av2; ex.requestURI.path.contains("av") -> av; else -> cv }; ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll(script("_pshot", "网易云音乐", base, """
              account() { return { uid: '1', name: '好奇猫a', avatar: AV }; },
              user(id) { return { uid: id, name: '好奇猫a', avatar: AV, bg: CV, signature: '写代码，听歌，学画画', level: 9, listened: 4821, follows: 36, fans: 52, createDays: 1234 }; },
              profileInfo() { return { name: '好奇猫a', avatar: AV, signature: '写代码，听歌，学画画', gender: 1 }; },
              updateProfile(info) {}, avatarUpload(b64) {},
              vipInfo() { return { name: '黑胶 VIP', level: 6, expireAt: Date.UTC(2027, 2, 1) }; },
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
                repeat(90) { scene.render(t * 1_000_000); Thread.sleep(20); t += 20 }
                File(out, "$name-${if (dark) "dark" else "light"}.png").writeBytes(scene.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            } finally { scene.close() }
        }
        try {
            Stats.days.value = mapOf("2026-12-20" to 30_000L, "2026-12-21" to 16_000L)
            Store.profile.value = Profile(uid, "好奇猫a", "$base/av.png")
            PluginStore.accounts.value = mapOf(s.id to "好奇猫a")
            for (d in listOf(false, true)) {
                render("library", false, d) { LibraryPage() }
                render("library-wide", true, d) { LibraryPage() }
            }
            // 设置项和关掉后的曲库
            for (d in listOf(false, true)) {
                render("settings-layout", false, d) { val n = LocalNav.current; val pal = c; LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) { settingsLayoutSection(n, pal) } }
            }
            UiPref.libProfile = false
            render("library-off", false, false) { LibraryPage() }
            UiPref.libProfile = true
            // 第二个音源：登录着，资料格子不同（投稿数、大会员）
            s2 = kotlinx.coroutines.runBlocking { Plugins.importAll(script("_pshot2", "哔哩哔哩", base, """
                  account() { return { uid: '77', name: '猫猫看番', avatar: AV2 }; },
                  user(id) { return { uid: id, name: '猫猫看番', avatar: AV2, signature: '只看番不投稿', level: 6, listened: 12, listenedLabel: '投稿', listenedUnit: '个', follows: 208, fans: 31 }; },
                  vipInfo() { return { name: '年度大会员', level: 0, expireAt: Date.UTC(2027, 5, 18) }; },
            """)).also { it.start() } }
            PluginStore.accounts.value = mapOf(s.id to "好奇猫a", s2!!.id to "猫猫看番")
            for (d in listOf(false, true)) {
                libProfileStartPage = 0
                render("multi-0", false, d) { LibraryPage() }
                libProfileStartPage = 1
                render("multi-1", false, d) { LibraryPage() }
                render("multi-wide-1", true, d) { LibraryPage() }
            }
            libProfileStartPage = 0
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0); UiPref.libProfile = true
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id); s2?.let { Plugins.delete(it.id) }
            Screen.wide = false; Stats.days.value = emptyMap(); libProfileStartPage = 0
        }
    }
}
