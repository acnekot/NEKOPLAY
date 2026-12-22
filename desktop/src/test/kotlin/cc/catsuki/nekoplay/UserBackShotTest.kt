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
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test

/** 临时：出 PR 对比图用，出完删 */
class UserBackShotTest {
    private val keepUser = userPageFetch
    private val keepPls = userPlsFetch

    @AfterTest fun tearDown() { userPageFetch = keepUser; userPlsFetch = keepPls }

    /** 从粉丝页返回用户主页、接口还没回来时的那一帧（设了 SHOT_DIR 时存图，PR 里的对比图） */
    @Test fun userPageBackFrame() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val png = Surface.makeRasterN32Premul(64, 64).run {
            canvas.clear(0xFF1E8FD8.toInt()); canvas.drawCircle(32f, 32f, 20f, Paint().apply { color = 0xFFF2A541.toInt() })
            makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        fun shot(name: String?, ms: Long, page: @Composable () -> Unit) {
            val nav = Nav()
            val s = ImageComposeScene(824, 1784, Density(2f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Dark.page)) { page() } }
            }
            try {
                var t = 0L
                while (t < ms) { s.render(t * 1_000_000); Thread.sleep(16); t += 16 }
                val img = s.render(t * 1_000_000)
                if (name != null) dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            } finally { s.close() }
        }
        try {
            userPageFetch = { uid -> User(uid, "好奇猫a", "$base/a.png", "$base/bg.png", "听歌、写代码", 10, 23598, 42, 17) }
            userPlsFetch = { listOf(Playlist("p0", "好奇猫a喜欢的音乐", 882, "$base/c.png", liked = true)) }
            shot("user-first-open", 1_600) { UserPage(Page.User("42", "好奇猫a")) }
            // 返回：这次接口一直不回来，看第一帧
            userPageFetch = { awaitCancellation() }
            userPlsFetch = { awaitCancellation() }
            shot("user-back-first-frame", 48) { UserPage(Page.User("42", "好奇猫a")) }
        } finally { srv.stop(0); I18n.set(keepLang) }
    }
}
