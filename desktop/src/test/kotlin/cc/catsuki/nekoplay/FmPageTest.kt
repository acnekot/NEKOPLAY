package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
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
import kotlin.test.assertEquals

/** 私人 FM：松手手势判定；手机深浅色 / 线框主题 / 拖动中 / 撤销条 / 未开播、宽屏几种画面能画出来（设了 SHOT_DIR 时存图） */
class FmPageTest {
    @Test fun swipeDecision() {
        val card = 400f
        assertEquals(FmSwipe.NEXT, fmSwipeOf(-130f, 10f, 0f, 0f, card), "左拖过 28% 是跳过")
        assertEquals(FmSwipe.NONE, fmSwipeOf(-60f, 0f, 0f, 0f, card), "拖得不够弹回")
        assertEquals(FmSwipe.NEXT, fmSwipeOf(-40f, 0f, -1500f, 0f, card), "快速左甩也算跳过")
        assertEquals(FmSwipe.LIKE, fmSwipeOf(140f, 0f, 0f, 0f, card), "右拖过 28% 是喜欢")
        assertEquals(FmSwipe.LIKE, fmSwipeOf(40f, 5f, 1500f, 0f, card), "快速右甩也算喜欢")
        assertEquals(FmSwipe.TRASH, fmSwipeOf(20f, 100f, 0f, 0f, card), "下拉过 22% 是不喜欢")
        assertEquals(FmSwipe.TRASH, fmSwipeOf(0f, 40f, 0f, 1500f, card), "快速下甩也算不喜欢")
        assertEquals(FmSwipe.NONE, fmSwipeOf(0f, -200f, 0f, -3000f, card), "往上推不触发")
        assertEquals(FmSwipe.NONE, fmSwipeOf(-5f, 0f, -3000f, 0f, card), "只是轻碰一下不算甩")
    }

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

    @Test fun fmScreensRender() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val pngs = listOf(0xE2556B to 0x1E8FD8, 0xF2A541 to 0xC2412D, 0x2BB673 to 0x1D4E89, 0x8E5BD8 to 0xE05AA0, 0x3A3F58 to 0x9CC5D8)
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
        val q = listOf("夜航船" to "白鹭", "雨后的街角" to "林间", "风停在海边" to "南岸乐队", "Lament Rain" to "Ashrount", "晚风信箱" to "陈小树", "海盐汽水" to "七月")
            .mapIndexed { i, (n, a) -> Track("fm$i", n, a, "专辑", (186 + i * 17) * 1000L, "$base/c${i % pngs.size}.png") }
        val keep = Engine.state.value; val keepPos = Engine.position.value; val keepLiked = Store.likedIds.value; val keepLook = Look.style
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        Engine.position.value = 71_000L
        data class Shot(val tag: String, val pal: Pal, val look: Int, val fm: Boolean, val w: Int, val h: Int, val dens: Float, val drag: Offset? = null, val liked: Boolean = false, val undo: Boolean = false)
        val shots = listOf(
            Shot("phone-dark", Dark, 1, true, 412, 892, 2f),
            Shot("phone-light", Light, 1, true, 412, 892, 2f, liked = true),
            Shot("phone-benchlab", Light, 0, true, 412, 892, 2f),
            Shot("phone-swipe-next", Dark, 1, true, 412, 892, 2f, drag = Offset(-26f, -2f)),
            Shot("phone-swipe-like", Light, 1, true, 412, 892, 2f, drag = Offset(26f, 2f)),
            Shot("phone-swipe-trash", Dark, 1, true, 412, 892, 2f, drag = Offset(1f, 22f)),
            Shot("phone-undo", Dark, 1, true, 412, 892, 2f, undo = true),
            Shot("phone-start", Light, 1, false, 412, 892, 2f),
            Shot("wide-dark", Dark, 1, true, 1280, 800, 1.5f),
        )
        try {
            for (sh in shots) {
                Look.style = sh.look
                Store.likedIds.value = if (sh.liked) setOf("fm1") else emptySet()
                // 撤销条：假装刚把上一首（index 0）标了不喜欢
                FmTrash.pending.value = if (sh.undo) q[0] else null
                Engine.state.value = if (sh.fm) PlayState(queue = q, index = 1, playing = true, fm = true, format = "flac") else PlayState()
                val nav = Nav()
                val s = ImageComposeScene((sh.w * sh.dens).toInt(), (sh.h * sh.dens).toInt(), Density(sh.dens)) {
                    CompositionLocalProvider(LocalPal provides sh.pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(sh.pal.page)) { FmPage() }
                    }
                }
                try {
                    s.pump(0, 1_600)
                    var t = 1_616L
                    sh.drag?.let { step ->
                        // 手指按在封面中间，往一个方向拖一段不松手，画出提示章
                        val from = Offset(180f * sh.dens, 380f * sh.dens)
                        s.sendPointerEvent(PointerEventType.Press, from, timeMillis = t, type = PointerType.Touch); s.pump(t, t + 16); t += 32
                        for (i in 1..6) { s.sendPointerEvent(PointerEventType.Move, from + step * (i * sh.dens), timeMillis = t, type = PointerType.Touch); s.pump(t, t); t += 16 }
                        s.pump(t, t + 200); t += 216
                    }
                    val img = s.render(t * 1_000_000)
                    dir?.let { File(it, "fm-${sh.tag}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); FmTrash.pending.value = null; TestEnv.init(); I18n.set(keepLang); Look.style = keepLook
            Engine.state.value = keep; Engine.position.value = keepPos; Store.likedIds.value = keepLiked
        }
    }
}
