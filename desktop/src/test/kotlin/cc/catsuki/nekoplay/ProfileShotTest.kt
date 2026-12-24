package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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

/** 临时：编辑资料页出图（设了 SHOT_DIR 才跑），资料全是编的 */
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
        val av = png(0xF2A65A, 0xD9485F)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, av.size.toLong()); ex.responseBody.use { it.write(av) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val s = kotlinx.coroutines.runBlocking { Plugins.importAll("""
            // @id _pshot
            // @name 网易云音乐
            // @type source
            // @version 1.0.0
            // @api 4
            const AV = '$base/av.png';
            nk.register({
              search() { return []; }, stream() { return null; },
              loginQr() { return null; }, loginCheck() { return null; },
              account() { return { uid: '1', name: '橘子汽水', avatar: AV }; },
              profileInfo() { return { name: '橘子汽水', avatar: AV, signature: '下雨天适合听歌', gender: 2, uid: '20480001',
                birthday: new Date(2002, 4, 20).getTime(), province: 330000, city: 330100, region: '浙江 杭州市',
                createTime: new Date(2018, 8, 3).getTime(), level: 8, fields: ['name', 'signature', 'gender', 'birthday', 'region'] }; },
              regions() { return [
                { code: '320000', name: '江苏省', cities: [{ code: '320100', name: '南京市' }, { code: '320500', name: '苏州市' }] },
                { code: '330000', name: '浙江省', cities: [{ code: '330100', name: '杭州市' }, { code: '330200', name: '宁波市' }, { code: '330300', name: '温州市' }, { code: '330400', name: '嘉兴市' }] },
                { code: '340000', name: '安徽省', cities: [{ code: '340100', name: '合肥市' }] },
                { code: '350000', name: '福建省', cities: [{ code: '350100', name: '福州市' }] },
              ]; },
              updateProfile(info) {}, avatarUpload(b64) {},
            });
        """.trimIndent()).also { it.start() } }
        val real = Plat.impl
        val phone = object : PlatImpl by real { override val name = "android" }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        val keepProf = Store.profile.value
        val keepAcc = PluginStore.accounts.value
        I18n.set(I18n.ZH_CN)
        val uid = Plugins.wrap(s.id, "1")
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
            Store.profile.value = Profile(uid, "橘子汽水", "$base/av.png")
            PluginStore.accounts.value = mapOf(s.id to "橘子汽水")
            for (d in listOf(false, true)) {
                for (f in listOf(null, "NAME", "GENDER", "BIRTHDAY", "REGION")) {
                    profileEditStartField = f
                    render("edit-${f?.lowercase() ?: "list"}", false, d) { ProfileEditView(uid) {} }
                }
                profileEditStartField = null
                render("edit-wide", true, d) { ProfileEditView(uid) {} }
            }
        } finally {
            srv.stop(0); Plat.impl = real; I18n.set(keepLang); AppTheme.set(0); ThemePref.set(0); profileEditStartField = null
            Store.profile.value = keepProf; PluginStore.accounts.value = keepAcc; Plugins.delete(s.id)
            Screen.wide = false
        }
    }
}
