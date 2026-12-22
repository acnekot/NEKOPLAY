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

/** 临时：私人 FM 改动前后对比出图（main 和本分支各跑一次），拿到图后删掉 */
class FmShotsTest {
    private fun ImageComposeScene.pump(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t <= toMs) { render(t * 1_000_000); Thread.sleep(16); t += 16 }
    }
    /** 渐变色块当封面：每首一个色调，本机小 HTTP 服务给 Coil 和取色用 */
    private fun coverPng(a: Int, b: Int): ByteArray = Surface.makeRasterN32Premul(600, 600).run {
        for (k in 0 until 1200 step 6) {
            val f = k / 1200f
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            canvas.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), Paint().apply { color = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0); strokeWidth = 8f })
        }
        canvas.drawCircle(420f, 200f, 120f, Paint().apply { color = 0x55FFFFFF })
        canvas.drawCircle(160f, 430f, 90f, Paint().apply { color = 0x33000000 })
        makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun fmCompareShots() {
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        TestEnv.init()
        val pngs = listOf(0x6A3FC8 to 0xB07AE8, 0xF2A541 to 0xC2412D, 0x2BB673 to 0x1D4E89, 0xE2556B to 0x1E8FD8, 0x3A3F58 to 0x9CC5D8)
            .map { (a, b) -> coverPng(a, b) }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val i = ex.requestURI.path.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, pngs.lastIndex) ?: 0
                ex.responseHeaders.add("Content-Type", "image/png"); ex.sendResponseHeaders(200, pngs[i].size.toLong()); ex.responseBody.use { it.write(pngs[i]) }
            }
            start()
        }
        SingletonImageLoader.setUnsafe { ctx -> ImageLoader.Builder(ctx).components { add(OkHttpNetworkFetcherFactory()) }.build() }
        val base = "http://127.0.0.1:${srv.address.port}"
        val q = listOf("AscensiO" to "Raphiiel", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "Lament Rain" to "Ashrount", "晚风信箱" to "陈小树", "海盐汽水" to "七月")
            .mapIndexed { i, (n, a) -> Track("fm$i", n, a, "专辑", (186 + i * 17) * 1000L, "$base/c${i % pngs.size}.png") }
        val keep = Engine.state.value; val keepPos = Engine.position.value; val keepLook = Look.style
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        Engine.position.value = 1_000L
        try {
            for ((tag, pal) in listOf("dark" to Dark, "light" to Light)) {
                Look.style = 1
                Engine.state.value = PlayState(queue = q, index = 0, playing = true, fm = true, format = "flac")
                val nav = Nav()
                val s = ImageComposeScene((412 * 2f).toInt(), (892 * 2f).toInt(), Density(2f)) {
                    CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(pal.page)) { PageContent(Page.Fm) }
                    }
                }
                fun save(name: String, t: Long) { File(dir, "fm-$tag-$name.png").writeBytes(s.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                try {
                    s.pump(0, 2_000)
                    save("still", 2_016)
                    // 切到下一首（相当于左甩飞出去之后队列往前走一首），按时间截几帧看颜色怎么过渡
                    Engine.state.value = Engine.state.value.copy(index = 1)
                    var t = 2_032L
                    for (at in listOf(0L, 80L, 160L, 260L, 400L, 600L, 1_000L)) {
                        s.pump(t, 2_032L + at); t = 2_032L + at + 16
                        save("switch-${at.toString().padStart(4, '0')}", t)
                    }
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); I18n.set(keepLang); Look.style = keepLook
            Engine.state.value = keep; Engine.position.value = keepPos
        }
    }
}
