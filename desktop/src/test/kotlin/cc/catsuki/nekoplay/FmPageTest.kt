package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 私人 FM：松手手势判定、底部按钮布局、光晕渐变；手机深浅色 / 线框主题 / 拖动中 / 撤销条 / 未开播 / 自定义底栏 + 电台模式、宽屏几种画面能画出来（设了 SHOT_DIR 时存图） */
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

    @Test fun dockLayout() {
        TestEnv.init()
        assertEquals(null, FmDockLayout.dec(null))
        assertEquals(null, FmDockLayout.dec("bogus,,"))
        assertEquals(listOf("next", "trash", "play"), FmDockLayout.dec("next,trash"), "播放键拿不掉：存的串里没有就补回去")
        assertEquals(listOf("prev", "play", "next"), FmDockLayout.dec("prev,play,prev,next"), "重复的去掉")
        assertEquals(5, FmDockLayout.dec("prev,trash,next,like,comment,more,play")!!.size, "超出的截掉，播放键留着")
        assertTrue("play" in FmDockLayout.dec("prev,trash,next,like,comment,more,play")!!)
        FmDockLayout.reset()
        assertEquals(FmDockLayout.DEF, FmDockLayout.shown())
        assertTrue(FmDockLayout.titleHeart)
        assertTrue(FmDockLayout.add("like")); assertFalse(FmDockLayout.titleHeart, "喜欢放进底栏后歌名旁边不再放")
        assertFalse(FmDockLayout.add("more"), "最多 5 个")
        FmDockLayout.remove("play"); assertTrue("play" in FmDockLayout.shown(), "播放键拿不掉")
        FmDockLayout.shift("like", -10); FmDockLayout.shift("like", -1)
        assertEquals(listOf("prev", "trash", "play", "like", "next"), FmDockLayout.shown())
        FmDockLayout.load(); assertEquals(listOf("prev", "trash", "play", "like", "next"), FmDockLayout.shown(), "存下来再读回来一样")
        FmDockLayout.reset()
    }

    @Test fun dialFling() {
        assertEquals(2, fmDialFling(1.8f, 0f, 80f, 6), "不甩：四舍五入到最近一档")
        assertEquals(4, fmDialFling(2f, -1000f, 80f, 6), "往上甩：多转两档")
        assertEquals(0, fmDialFling(1f, 3000f, 80f, 6), "往下甩到头停在第一档")
        assertEquals(5, fmDialFling(4.6f, -5000f, 80f, 6), "往上甩到头停在最后一档")
    }

    @Test fun glowFadesSmoothly() {
        val st = fmGlowStops(.55f)
        assertEquals(0f, st.first().first); assertEquals(0f, st.first().second, 1e-4f, "最顶上完全透明，不在返回栏下沿切出硬边")
        assertEquals(0f, st.last().second, 1e-4f, "末端完全透明")
        val up = st.filter { it.first <= FM_GLOW_IN }; val down = st.filter { it.first >= FM_GLOW_IN }
        assertEquals(.55f, up.last().second, 1e-4f, "到峰值")
        up.zipWithNext().forEach { (a, b) -> assertTrue(b.first > a.first && b.second >= a.second, "往下先变浓：$a → $b") }
        down.zipWithNext().forEach { (a, b) -> assertTrue(b.first > a.first && b.second <= a.second, "过了峰值一路变淡：$a → $b") }
        // smoothstep：开头和结尾两段斜率都小，中间最陡，不会在结尾处拐出一条色带
        val drops = down.zipWithNext { a, b -> a.second - b.second }
        assertTrue(drops.last() < drops[drops.size / 2] && drops.first() < drops[drops.size / 2])
        assertEquals(0f, fmDimOf(0f)); assertEquals(.4f, fmDimOf(1f), 1e-4f)
        assertTrue(fmDimOf(2f) > fmDimOf(1f) && fmDimOf(2f) <= .7f)
    }

    /** 电脑上把渐变存成一条横着铺，画出来要和直接画渐变一样 */
    @Test fun glowStripLooksTheSame() {
        for ((w, h) in listOf(1050 to 620, 333 to 517)) for (color in listOf(Color(0xFF7A2E3F), Color(0xFFBFD8E8))) {
            val shots = listOf(true, false).map { strip ->
                val scene = ImageComposeScene(w, h, Density(1f)) { Box(Modifier.fillMaxSize().background(Color(0xFF15151A)).fmGlowBack(color, .55f, strip)) }
                try { scene.render(0).toComposeImageBitmap().toPixelMap() } finally { scene.close() }
            }
            var worst = 0f
            for (y in 0 until h) for (x in listOf(0, 1, w / 2, w - 1)) {
                val a = shots[0][x, y]; val b = shots[1][x, y]
                worst = maxOf(worst, abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
            }
            assertTrue(worst <= 1.01f / 255, "$w×$h 最多差 ${worst * 255} 级")
        }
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
        data class Shot(
            val tag: String, val pal: Pal, val look: Int, val fm: Boolean, val w: Int, val h: Int, val dens: Float,
            val drag: Offset? = null, val liked: Boolean = false, val undo: Boolean = false, val custom: Boolean = false,
            val dial: Boolean = false,
        )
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
            // 底栏改成 上一首 / 喜欢 / 播放 / 下一首 / 更多，并且插件给了电台模式
            Shot("phone-custom-dark", Dark, 1, true, 412, 892, 2f, custom = true),
            Shot("phone-custom-light", Light, 1, true, 412, 892, 2f, liked = true, custom = true),
            Shot("wide-custom-dark", Dark, 1, true, 1280, 800, 1.5f, custom = true),
            // 电台模式拨轮：点一下把手展开 → 在拨轮上往上推两档 → 松手吸附、换成「探索」→ 收起
            Shot("phone-dial-dark", Dark, 1, true, 412, 892, 2f, custom = true, dial = true),
            Shot("phone-dial-light", Light, 1, true, 412, 892, 2f, custom = true, dial = true),
            Shot("wide-dial-dark", Dark, 1, true, 1280, 800, 1.5f, custom = true, dial = true),
        )
        val modes = listOf("推荐" to "DEFAULT", "熟悉" to "FAMILIAR", "探索" to "EXPLORE", "运动" to "SCENE_RCMD:EXERCISE", "专注" to "SCENE_RCMD:FOCUS", "夜晚" to "SCENE_RCMD:NIGHT_EMO")
            .map { (n, id) -> FmMode(id, n) }
        try {
            for (sh in shots) {
                Look.style = sh.look
                FmDockLayout.reset()
                if (sh.custom) { FmDockLayout.remove("trash"); FmDockLayout.add("like"); FmDockLayout.shift("like", -1); FmDockLayout.shift("like", -1); FmDockLayout.add("more") }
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
                    // 进页面时会去问插件有没有电台模式（测试里没有插件，会读成空的），读完再塞假的进去
                    s.pump(0, 400)
                    if (sh.custom) { FmModes.pid = "netease"; FmModes.list = modes } else { FmModes.pid = null; FmModes.list = emptyList() }
                    s.pump(416, 1_600)
                    var t = 1_616L
                    sh.drag?.let { step ->
                        // 手指按在封面中间，往一个方向拖一段不松手，画出提示章
                        val from = Offset(180f * sh.dens, 380f * sh.dens)
                        s.sendPointerEvent(PointerEventType.Press, from, timeMillis = t, type = PointerType.Touch); s.pump(t, t + 16); t += 32
                        for (i in 1..6) { s.sendPointerEvent(PointerEventType.Move, from + step * (i * sh.dens), timeMillis = t, type = PointerType.Touch); s.pump(t, t); t += 16 }
                        s.pump(t, t + 200); t += 216
                    }
                    fun save(name: String) { val img = s.render(t * 1_000_000); dir?.let { File(it, "fm-$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
                    if (sh.dial) {
                        Plat.prefs("ui").edit().remove("fm_mode_netease").apply()
                        fmDialNoIdleHide = true
                        val dial = fmDialLast!!
                        val item = 40f * sh.dens
                        val from = dial.anchor.center
                        save("${sh.tag}-0-closed")
                        // 点一下把手：拨轮展开
                        s.sendPointerEvent(PointerEventType.Press, from, timeMillis = t, type = PointerType.Touch); s.pump(t, t + 48); t += 64
                        s.sendPointerEvent(PointerEventType.Release, from, timeMillis = t, type = PointerType.Touch); s.pump(t, t + 300); t += 316
                        assertTrue(dial.open && !dial.grabbed, "点一下拨轮展开")
                        save("${sh.tag}-1-open")
                        // 在拨轮上（当前档正好盖在把手上）慢慢往上推两档，不甩
                        s.sendPointerEvent(PointerEventType.Press, from, timeMillis = t, type = PointerType.Touch); s.pump(t, t + 16); t += 32
                        var y = from.y
                        var k = 0
                        while (y > from.y - item * 2f) {
                            y -= 2f; k++
                            s.sendPointerEvent(PointerEventType.Move, Offset(from.x, y), timeMillis = t, type = PointerType.Touch); s.pump(t, t); t += 16
                            if (k == (item / 2f).toInt() + 8) save("${sh.tag}-2-drag-one")
                        }
                        save("${sh.tag}-3-drag-two")
                        assertEquals(2, dial.index, "推了两档")
                        s.sendPointerEvent(PointerEventType.Release, Offset(from.x, y), timeMillis = t, type = PointerType.Touch)
                        s.pump(t, t + 160); t += 176
                        save("${sh.tag}-4-release")
                        assertEquals("EXPLORE", FmModes.current, "松手换成第三档")
                        s.pump(t, t + 1_100); t += 1_116
                        assertFalse(dial.open, "换好后自动收起")
                        save("${sh.tag}-5-closed")
                        fmDialNoIdleHide = false
                        Plat.prefs("ui").edit().remove("fm_mode_netease").apply()
                    } else save(sh.tag)
                } finally { s.close() }
            }
        } finally {
            srv.stop(0); fmDialNoIdleHide = false; FmTrash.pending.value = null; FmDockLayout.reset(); FmModes.pid = null; FmModes.list = emptyList(); TestEnv.init(); I18n.set(keepLang); Look.style = keepLook
            Engine.state.value = keep; Engine.position.value = keepPos; Store.likedIds.value = keepLiked
        }
    }
}
