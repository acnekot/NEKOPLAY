package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 像素块过渡：方块次序、新旧两层不叠不漏、手机和宽屏真的切页（设了 SHOT_DIR 时存每一帧和更新页截图） */
class PixelTurnTest {
    private lateinit var real: PlatImpl
    private var reduce = false
    private val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }

    @BeforeTest fun setUp() {
        TestEnv.init(); real = Plat.impl; CrashLog.markSeen(); PlayerBus.openSeq.value = 0
        // 打包机的系统可能关着动画，这里按需要摆
        Plat.impl = object : PlatImpl by real { override val reduceMotion get() = reduce }
        MotionEffects.pixelPage = true; updAutoCheckOnOpen = false
    }

    @AfterTest fun tearDown() {
        Plat.impl = real; Screen.wide = false; MotionEffects.pixelPage = true; updAutoCheckOnOpen = true
        Updater.preview(null, null, busy = false, beta = false, at = 0L); Updater.dialog = null; UpdateDownload.preview(null); ThemePref.set(0)
    }

    private class UiThread : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private class Ui(val scene: ImageComposeScene, val nav: Nav, val thread: UiThread) {
        var now = 0L
        var clip: File? = null
        var frame = 0
        fun run(ms: Long) {
            val end = now + ms
            while (now < end) {
                thread.drain(); val img = scene.render(now * 1_000_000)
                clip?.let { File(it, "%04d.png".format(frame++)).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                img.close(); now += STEP
            }
        }
        fun pixels(): IntArray = scene.render(now * 1_000_000).use { img -> Bitmap.makeFromImage(img).use { b -> IntArray(b.width * b.height) { b.getColor(it % b.width, it / b.width) } } }
        fun send(type: PointerEventType, at: Offset) { scene.sendPointerEvent(type, at, timeMillis = now, type = PointerType.Touch); run(STEP) }
    }

    private fun app(w: Int, h: Int, dens: Float = 1f, body: Ui.() -> Unit) {
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val thread = UiThread()
        val scene = ImageComposeScene((w * dens).toInt(), (h * dens).toInt(), Density(dens), thread) { NekoTheme { Root() } }
        try {
            thread.drain(); scene.render(0); thread.drain()
            if (Onboard.showing) Onboard.finish()
            val nav = assertNotNull(Keys.nav)
            nav.stack.clear(); nav.tab = 0
            Ui(scene, nav, thread).apply { now = STEP; run(800); body() }
        } finally { scene.close(); I18n.set(lang) }
    }

    @Test fun orderSweepsDownAndSpreadsOut() {
        val o = pixelOrder(34, 70)
        assertTrue(o.all { it in 0f..1f }); assertEquals(16, (0 until 16).map { o[it / 4 * 34 + it % 4] }.toSet().size)
        assertTrue((0 until 34).map { o[it] }.average() < (0 until 34).map { o[69 * 34 + it] }.average())
        assertEquals(0f, pixelEdge(0f)); assertTrue(o.all { it < pixelEdge(1f) }, "走完时一块不剩")
        assertEquals(12, blockPx(Size(412f, 892f), 1f, 22.dp)); assertEquals(22, blockPx(Size(1600f, 900f), 1f, 22.dp)); assertEquals(20, blockPx(Size(300f, 200f), 2f, 22.dp))
    }

    /** 新旧两层透明底叠在一起：中途每个点要么是新的、要么是旧的、要么是亮着的主题色，不会两层都露或者都没有 */
    @Test fun layersNeverOverlapOrLeaveHoles() {
        var key by mutableStateOf(0)
        val thread = UiThread()
        val s = ImageComposeScene(300, 500, Density(1f), thread) {
            CompositionLocalProvider(LocalPal provides Dark) {
                val turn = rememberPixelTurn(key)
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Box(Modifier.fillMaxSize().pixelLayer(turn) { key == 0 }.background(Color.Red))
                    if (key == 1) Box(Modifier.fillMaxSize().pixelLayer(turn) { key == 1 }.background(Color.Green))
                }
            }
        }
        fun at(ms: Long): Map<Int, Int> { thread.drain(); return s.render(ms * 1_000_000).use { i -> Bitmap.makeFromImage(i).use { b -> (0 until 300 * 500).groupingBy { k -> b.getColor(k % 300, k / 300) }.eachCount() } } }
        try {
            at(0); assertEquals(setOf(0xFFFF0000.toInt()), at(16).keys, "头一次不过渡")
            key = 1; at(32)
            val known = setOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF5580F7.toInt())
            var last = 0; var t = 48L; var mixed = 0
            while (t < 48 + PixelFx.ms + 100) {
                val m = at(t); assertTrue(known.containsAll(m.keys), "第 $t 毫秒：${m.keys.map { Integer.toHexString(it) }}")
                val g = m[0xFF00FF00.toInt()] ?: 0
                assertTrue(g >= last, "只增不减"); last = g; if (m.size > 1) mixed++
                t += 16
            }
            assertTrue(mixed > 10, "确实是一块块换的：$mixed"); assertEquals(setOf(0xFF00FF00.toInt()), at(t).keys)
        } finally { s.close() }
    }

    private fun Ui.turnsBothWays() {
        val home = pixels()
        nav.push(Page.Settings); run(STEP * 12)
        val mid = pixels(); assertNotEquals(home.toList(), mid.toList())
        run(700); val settings = pixels()
        val fromHome = mid.indices.count { mid[it] == home[it] && home[it] != settings[it] }; val fromNew = mid.indices.count { mid[it] == settings[it] && home[it] != settings[it] }
        assertTrue(fromHome > 500 && fromNew > 500, "中途新旧都有、都在原位：旧 $fromHome 新 $fromNew")
        nav.push(Page.SetSub("update")); run(3_000)
        nav.back(); run(900); assertEquals(settings.toList(), pixels().toList(), "返回后和原来一样")
        nav.back(); run(900); assertEquals(home.toList(), pixels().toList(), "主页回到原位、没有留下遮罩")
    }

    @Test fun phoneTurns() = app(412, 892) { turnsBothWays() }
    @Test fun wideTurns() = app(1280, 800) { turnsBothWays() }

    /** 从左边缘滑返照旧整页跟着手指走，松手推出去 */
    @Test fun edgeSwipeStillSlides() = app(412, 892) {
        val home = pixels()
        nav.push(Page.Settings); run(900); val settings = pixels()
        send(PointerEventType.Press, Offset(8f, 500f))
        for (i in 1..10) send(PointerEventType.Move, Offset(8f + 26f * i, 500f))
        val drag = pixels(); val w = 412; val y = 24
        val dx = (100..300).firstOrNull { d -> (d + 4 until w).all { x -> drag[y * w + x] == settings[y * w + x - d] } }
        assertNotNull(dx, "整页平移，没有方块")
        send(PointerEventType.Release, Offset(268f, 500f)); run(900)
        assertTrue(nav.stack.isEmpty()); assertEquals(home.toList(), pixels().toList())
        // 刚打开还没显完就滑返
        nav.push(Page.Settings); run(96)
        send(PointerEventType.Press, Offset(8f, 500f))
        for (i in 1..10) send(PointerEventType.Move, Offset(8f + 30f * i, 500f))
        send(PointerEventType.Release, Offset(308f, 500f)); run(900)
        assertTrue(nav.stack.isEmpty()); assertEquals(home.toList(), pixels().toList())
        nav.push(Page.Settings); run(900); assertEquals(settings.toList(), pixels().toList())
    }

    /** 关掉开关、系统减少动态效果、关掉界面动效时都不用像素块 */
    @Test fun skippedWhenAsked() {
        val style = AnimStyle.style
        try {
            assertTrue(MotionEffects.pixelOn)
            MotionEffects.pixelPage = false; assertTrue(!MotionEffects.pixelOn); MotionEffects.pixelPage = true
            reduce = true; assertTrue(!MotionEffects.pixelOn); reduce = false
            AnimStyle.style = 3; assertTrue(!MotionEffects.pixelOn)
        } finally { AnimStyle.style = style; reduce = false }
    }

    @Test fun clips() {
        val out = dir ?: return
        val found = Updater.Info(true, "v0.8.6-nightly.20261225.4", NOTES, "https://example.invalid/a.msi", "https://github.com/acnekot/NEKOPLAY/releases", null, "4d344bba0ebfd2d25b36d27057d017440c82d65f")
        val now = System.currentTimeMillis()
        val latest = Updater.Info(false, "v$APP_VERSION", "", null, "", null, null)
        fun still(ui: Ui, name: String) = File(out, "$name.png").writeBytes(ui.scene.render(ui.now * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        for (dark in listOf(true, false)) for (wide in listOf(false, true)) {
            ThemePref.set(if (dark) 2 else 1)
            val tag = (if (wide) "wide" else "phone") + if (dark) "-dark" else "-light"
            app(if (wide) 1280 else 412, if (wide) 800 else 892, if (wide) 1f else 1.5f) {
                Updater.preview(found, beta = true, at = now)
                if (dark) { clip = File(out, "clip-$tag").apply { mkdirs() }; run(400) }
                nav.push(Page.Settings); run(1000); nav.push(Page.SetSub("update")); run(2600)
                still(this, "update-found-$tag")
                nav.back(); run(900); nav.back(); run(900)
                if (wide) { nav.tab = 1; run(900) }
                clip = null
                nav.push(Page.SetSub("update")); run(2600)
                Updater.preview(latest, beta = true, at = now); run(2600); still(this, "update-latest-$tag")
                Updater.preview(Updater.Info(true, found.title, NOTES, null, "", null, null), beta = true, at = now); run(2600); still(this, "update-nocommit-$tag")
                Updater.preview(found, beta = true, at = now); nav.back(); run(900); Updater.dialog = found; run(2600); still(this, "dialog-$tag"); Updater.dialog = null; run(600)
            }
        }
        sheet(File(out, "prints.png"))
    }

    /** 几个真实版本的热力图拼一张：上半深色底，下半浅色底 */
    private fun sheet(f: File) {
        val v = listOf("20261225.4" to "4d344bb", "20261225.3" to "8141bb2", "20261225.2" to "4be0369", "20261225.1" to "cd6ed41", "20261224.6" to "fa4b233", "20261224.5" to "8f06b66", "v0.8.6" to "0ed267a")
        val s = ImageComposeScene(1180, 460, Density(1f)) {
            Column {
                for (p in listOf(Dark, Light)) CompositionLocalProvider(LocalPal provides p) {
                    Row(Modifier.background(p.page)) {
                        for ((name, sha) in v) Column(Modifier.padding(18.dp)) {
                            VersionPrintView(sha, 132.dp); T(name, 13, p.k, 700, mono = true); T(sha, 12, p.s, mono = true)
                        }
                    }
                }
            }
        }
        try {
            var t = 0L
            while (t < 2600) { s.render(t * 1_000_000); Thread.sleep(6); t += 16 }
            f.writeBytes(s.render(t * 1_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        } finally { s.close() }
    }

    private companion object {
        const val STEP = 16L
        const val NOTES = "## 改进\n- 播放页五种样式都能在电脑上调音量，能拖也能滚轮调\n- 面板都能往下拉收起，右上角统一成 ×\n\n## 修复\n- 控制别的设备时，Ctrl+↑/↓ 调的是那台设备的音量"
    }
}
