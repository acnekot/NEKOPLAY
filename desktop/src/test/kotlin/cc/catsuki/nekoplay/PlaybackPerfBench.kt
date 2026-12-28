package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.TrackAnalysis
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.Container
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test

/**
 * 播放时的 CPU 和重画次数（设了 PERF_OUT 才跑，要有显示器或 xvfb；PERF_ONLY 按正则挑场景）：开真窗口、软件渲染、模拟播放进度，
 * 每个场景先跑 4 秒热身再量 8 秒。CPU 是占单个核的百分比，帧数是窗口真正画了几次
 */
class PlaybackPerfBench {
    private class Case(
        val name: String, val w: Int = 1280, val h: Int = 800, val playing: Boolean = true, val fm: Boolean = false, val desk: Boolean = false,
        val theme: Int = 0, val style: Int = 0, val player: Boolean = false, val lyrics: Int = 0, val overlay: Boolean = false, val karaoke: Boolean = true,
        val cover: Boolean = false, val beat: Boolean = false,
    )

    /** 有颜色变化的方图，像真封面那样要缩放 */
    private val covers by lazy {
        List(4) { i ->
            val img = java.awt.image.BufferedImage(1024, 1024, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 1024) for (x in 0 until 1024) img.setRGB(x, y, java.awt.Color.HSBtoRGB(i * .23f + x / 4096f, .35f + y / 2048f, .4f + (x xor y) % 256 / 512f))
            File.createTempFile("bench-cover-$i", ".png").apply { deleteOnExit(); javax.imageio.ImageIO.write(img, "png", this) }.toURI().toString()
        }
    }

    /** 0 没歌词 / 1 逐行 / 2 逐字 */
    private fun lyrics(kind: Int): List<LyricLine> = if (kind == 0) emptyList() else (0 until 60).map { i ->
        val t = i * 4_000L
        val text = "雨后的街角灯还亮着第${i}句"
        LyricLine(t, text, null, if (kind == 1) null else text.mapIndexed { k, ch -> Word(t + k * 250L, 250L, ch.toString()) })
    }

    private fun seed(id: String, l: List<LyricLine>) =
        LyricCache::class.java.getDeclaredMethod("put", String::class.java, List::class.java).apply { isAccessible = true }.invoke(LyricCache, id, l)

    private fun layerOf(c: Container): SkiaLayer? = (c as? SkiaLayer) ?: c.components.firstNotNullOfOrNull { (it as? Container)?.let(::layerOf) }

    /** 临时：这一帧生成指令多久、软件画多久、每一格多久 */
    private fun costMap(w: Int, h: Int, draw: (Canvas) -> Unit): String {
        val rect = org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat())
        fun ms(n: Int, f: () -> Unit) = (0 until n).minOf { val t = System.nanoTime(); f(); System.nanoTime() - t } / 1e6
        var pic: org.jetbrains.skia.Picture? = null
        val rec = ms(5) { val r = org.jetbrains.skia.PictureRecorder(); draw(r.beginRecording(rect)); pic = r.finishRecordingAsPicture() }
        val surf = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        val all = ms(5) { surf.canvas.drawPicture(pic!!) }
        val out = StringBuilder("MAP %dx%d 生成 %.2f 画 %.2f 指令 %d\n".format(w, h, rec, all, pic!!.approximateOpCount))
        val cw = 128f; val ch = 80f
        for (y in 0 until (h / 80)) out.append("MAP ").append((0 until (w / 128)).joinToString(" ") { x ->
            "%5.2f".format(ms(3) { surf.canvas.save(); surf.canvas.clipRect(org.jetbrains.skia.Rect.makeXYWH(x * cw, y * ch, cw, ch)); surf.canvas.drawPicture(pic!!); surf.canvas.restore() })
        }).append("\n")
        return out.toString()
    }

    @Volatile private var dump: File? = null

    @Test fun bench() {
        val out = File(System.getenv("PERF_OUT") ?: return)
        System.setProperty("skiko.renderApi", "SOFTWARE_FAST")
        TestEnv.init()
        Boot.initFast()
        val cases = buildList {
            add(Case("主页 暂停", playing = false)); add(Case("主页 播放"))
            add(Case("主页 暂停 开性能浮窗", playing = false, overlay = true)); add(Case("主页 播放 开性能浮窗", overlay = true))
            add(Case("私人 FM", fm = true)); add(Case("私人 FM 有封面", fm = true, cover = true)); add(Case("私人 FM 有封面 跟拍", fm = true, cover = true, beat = true))
            for (s in PlayerLayout.STYLES.indices) add(Case("播放页 ${PlayerLayout.STYLES[s]} 没歌词", player = true, style = s))
            add(Case("播放页 经典 逐行歌词", player = true, lyrics = 1)); add(Case("播放页 经典 逐字歌词", player = true, lyrics = 2))
            for (t in AppTheme.NAMES.indices) add(Case("手机布局 ${AppTheme.NAMES[t]} 主页", 412, 892, theme = t))
            add(Case("手机布局 播放页 Spotify", 412, 892, player = true, style = 4))
            add(Case("桌面歌词 没歌词", desk = true)); add(Case("桌面歌词 逐行", desk = true, lyrics = 1)); add(Case("桌面歌词 逐字", desk = true, lyrics = 2))
            add(Case("桌面歌词 逐行 关逐字高亮", desk = true, lyrics = 1, karaoke = false))
        }.filter { Regex(System.getenv("PERF_ONLY") ?: "") in it.name }
        val frames = AtomicInteger()
        var case by mutableStateOf(cases[0])
        var done by mutableStateOf(false)
        val t0 = System.nanoTime()
        thread(isDaemon = true) {
            while (!done) {
                if (Engine.state.value.playing) Engine.position.value = 20_000L + (System.nanoTime() - t0) / 1_000_000 % 150_000
                Thread.sleep(if (Engine.fastPos > 0) 50 else 250)
            }
        }
        val bean = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        thread(isDaemon = true) {
            runCatching {
                out.writeText("场景\tCPU（单核 %）\t帧/秒\n")
                for (k in cases) {
                    val q = (0 until 6).map { Track("bench-${k.lyrics}-${k.cover}-${k.beat}-$it", "雨后的街角 $it", "林间", "雨季", 216_000, if (k.cover) covers[it % 4] else null) }
                    q.forEach { seed(it.id, lyrics(k.lyrics)) }
                    if (k.beat) MixAnalysis.remember(q[0].id, TrackAnalysis(216_000, 120f, 0, -1, 0, 216_000, 50f, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0)))
                    onAirPosition = { Engine.position.value }
                    java.awt.EventQueue.invokeAndWait {
                        AppTheme.set(k.theme); PlayerLayout.setStyle(if (k.player) k.style else AppTheme.playerFor(k.theme))
                        DeskLyric.karaoke = k.karaoke; Perf.overlay.value = k.overlay
                        Store.daily.value = q; Store.recents.value = q
                        Engine.state.value = PlayState(q, 0, playing = k.playing, fm = k.fm)
                        case = k
                    }
                    Thread.sleep(1_000)
                    java.awt.EventQueue.invokeAndWait {
                        if (Onboard.showing) Onboard.finish()
                        if (!k.desk) Keys.nav?.let { nav -> nav.stack.clear(); nav.tab = 0; nav.player = k.player; if (k.fm) nav.push(Page.Fm) }
                    }
                    Thread.sleep(4_000)
                    val c0 = bean.processCpuTime; val n0 = System.nanoTime(); frames.set(0)
                    Thread.sleep(8_000)
                    val s = (System.nanoTime() - n0) / 1e9
                    System.getenv("PERF_SKP")?.let { dir -> dump = File(dir, k.name.replace(' ', '_') + ".skp"); Thread.sleep(1_500) }
                    out.appendText("%s\t%.1f\t%.1f\n".format(k.name, (bean.processCpuTime - c0) / 1e7 / s, frames.get() / s))
                }
            }.onFailure { out.appendText("出错：${it.stackTraceToString()}\n") }
            done = true
        }
        application(exitProcessOnExit = false) {
            LaunchedEffect(done) { if (done) exitApplication() }
            val k = case
            androidx.compose.runtime.key(k.desk, k.w) {
                val st = rememberWindowState(position = WindowPosition(0.dp, 0.dp), size = if (k.desk) DpSize(860.dp, 140.dp) else DpSize(k.w.dp, k.h.dp))
                Window(onCloseRequest = {}, state = st, undecorated = true) {
                    if (!k.desk) remember(window) { DesktopFrames.attach(window).also { check(Perf.fed) { "性能浮窗没接上窗口的绘制回调" } } }
                    LaunchedEffect(Unit) {
                        val layer = layerOf(window) ?: error("找不到 SkiaLayer")
                        val real = layer.renderDelegate ?: error("SkiaLayer 还没有 renderDelegate")
                        layer.renderDelegate = object : SkikoRenderDelegate {
                            override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                                frames.incrementAndGet(); real.onRender(canvas, width, height, nanoTime)
                                val f = dump ?: return
                                dump = null
                                f.writeText(costMap(width, height) { real.onRender(it, width, height, nanoTime) })
                            }
                        }
                    }
                    // 和主窗口一样：没用上显卡就告诉界面
                    CompositionLocalProvider(LocalSoftwareRendering provides (System.getenv("PERF_OLD") == null)) { NekoTheme {
                        if (k.desk) Box(Modifier.fillMaxSize().background(Color(0xFF335577))) { DeskLyricView(hover = false, onClose = {}) } else Root()
                    } }
                }
            }
        }
        println(out.readText())
    }
}
