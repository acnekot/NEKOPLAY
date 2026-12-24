package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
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

/** 临时：编辑资料入口和编辑页出图（设了 SHOT_DIR 才跑） */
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

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        val av = png(0xF2A65A, 0xD9485F); val cv = png(0x3A6FD8, 0x58C4A8)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> val b = if (ex.requestURI.path.contains("av")) av else cv; ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val script = """
            // @id _pshot
            // @name 网易云音乐
            // @type source
            // @version 1.0.0
            // @api 4
            const AV = '$base/av.png', CV = '$base/cv.png';
            nk.register({
              search() { return []; }, stream() { return null; },
              account() { return { uid: '1', name: '好奇猫a', avatar: AV }; },
              user(id) { return { uid: id, name: '好奇猫a', avatar: AV, bg: CV, signature: '写代码，听歌，学画画', level: 9, listened: 4821, follows: 36, fans: 52, followed: false, createDays: 1234 }; },
              userPlaylists(id) { return [
                { id: '10', name: '好奇猫a喜欢的音乐', count: 312, cover: CV, liked: true, mine: true },
                { id: '11', name: '写代码的时候听', count: 86, cover: CV, mine: true },
                { id: '12', name: '晚上骑车', count: 41, cover: AV, mine: true },
                { id: '13', name: '日系城市流行', count: 120, cover: CV, mine: false, creator: '某人' },
              ]; },
              profileInfo() { return { name: '好奇猫a', avatar: AV, signature: '写代码，听歌，学画画', gender: 1 }; },
              updateProfile(info) {}, avatarUpload(b64) {},
              vipInfo() { return { name: '黑胶 VIP', level: 6, expireAt: Date.UTC(2027, 2, 1) }; },
              loginQr() { return null; }, loginCheck() { return null; },
            });
        """.trimIndent()
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll(script).also { it.start() } }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepProf = Store.profile.value
        I18n.set(I18n.ZH_CN)
        val uid = Plugins.wrap(s.id, "1")
        try {
            Plat.impl = phone
            Store.profile.value = Profile(uid, "好奇猫a", "$base/av.png")
            Stats.days.value = mapOf("2026-12-20" to 30_000L, "2026-12-21" to 16_000L)
            data class Shot(val name: String, val guest: Boolean, val wide: Boolean)
            val shots = listOf(Shot("library", false, false), Shot("library-guest", true, false), Shot("library-wide", false, true), Shot("library-guest-wide", true, true))
            for (sh in shots) for (d in listOf(false, true)) {
                Store.profile.value = if (sh.guest) null else Profile(uid, "好奇猫a", "$base/av.png")
                ThemePref.set(if (d) 2 else 1)
                AppTheme.set(0)
                Plat.impl = if (sh.wide) real else phone
                Screen.wide = sh.wide
                val nav = Nav()
                val (w, h, dens) = if (sh.wide) Triple(1100, 760, 1.5f) else Triple(412, 892, 2f)
                val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens)) {
                    NekoTheme { CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(c.page)) { LibraryPage() } } }
                }
                try {
                    var t = 0L
                    repeat(90) { scene.render(t * 1_000_000); Thread.sleep(20); t += 20 }
                    val img = scene.render(t * 1_000_000)
                    File(out, "${sh.name}-${if (d) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                } finally { scene.close() }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0)
            Store.profile.value = keepProf; Plugins.delete(s.id); Screen.wide = false; Stats.days.value = emptyMap()
        }
    }
}
