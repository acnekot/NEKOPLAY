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
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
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
class PixelBenchTmpTest {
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

    @Test fun bench() {
        for ((w, h, tag) in listOf(Triple(1280, 800, "wide"), Triple(412, 892, "phone"))) for (on in listOf(true, false, true, false)) {
            MotionEffects.pixelPage = on
            app(w, h, 2f) {
                val ms = ArrayList<Double>()
                fun go() { repeat(24) { thread.drain(); val t0 = System.nanoTime(); scene.render(now * 1_000_000).close(); ms += (System.nanoTime() - t0) / 1e6; now += STEP }; run(500) }
                repeat(8) { nav.push(Page.Settings); go(); nav.push(Page.SetSub("look")); go(); nav.back(); go(); nav.back(); go() }
                ms.sort(); println("BENCH $tag pixel=$on median=%.1f p95=%.1f max=%.1f".format(ms[ms.size / 2], ms[ms.size * 95 / 100], ms.last()))
            }
        }
    }

    private companion object {
        const val STEP = 16L
        const val NOTES = "## 改进\n- 播放页五种样式都能在电脑上调音量，能拖也能滚轮调\n- 面板都能往下拉收起，右上角统一成 ×\n\n## 修复\n- 控制别的设备时，Ctrl+↑/↓ 调的是那台设备的音量"
    }
}
