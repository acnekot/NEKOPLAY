package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Color
import java.awt.Robot
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JPanel
import kotlin.test.Test

/** 临时：真窗口 + 模拟真实滚轮，记下每帧位置；再量带封面长列表的帧耗时 */
class WheelProbe {
    private val out = System.getenv("WHEEL_OUT")
    private val before = System.getenv("WHEEL_MODE") == "before"

    private fun tracks(): List<Track> {
        val dir = File(System.getProperty("user.home"), "covers").apply { mkdirs() }
        return (0 until 400).map { i ->
            val f = File(dir, "$i.png")
            val img = BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB)
            img.createGraphics().apply { color = Color.getHSBColor(i / 40f, .6f, .8f); fillRect(0, 0, 300, 300); color = Color.WHITE; fillOval(i % 200, 60, 90, 90); dispose() }
            ImageIO.write(img, "png", f)
            Track("$i", "测试歌曲 $i", "歌手 $i", "专辑", 200_000, f.toURI().toString())
        }
    }

    @androidx.compose.runtime.Composable private fun Rows(st: LazyListState, list: List<Track>) = CompositionLocalProvider(LocalPal provides Dark) {
        LazyColumn(Modifier.fillMaxSize().background(Dark.page), state = st) { items(list.size) { TrackRow(list[it], false, num = it + 1) { } } }
    }

    private fun LazyListState.px(): Int { val v = layoutInfo.visibleItemsInfo.firstOrNull() ?: return 0; return v.index * v.size - v.offset }

    @Test fun realWindow() {
        if (out == null) return
        TestEnv.init()
        val list = tracks()
        val st = LazyListState()
        val log = java.util.Collections.synchronizedList(ArrayList<String>())
        application(exitProcessOnExit = false) {
            Window(::exitApplication, rememberWindowState(size = DpSize(900.dp, 800.dp), position = WindowPosition(0.dp, 0.dp)), undecorated = true) {
                val m = if (before) Modifier else Modifier.nestedScroll(rememberSmoothWheel(window))
                Box(m) { Rows(st, list) }
                LaunchedEffect(Unit) { while (true) withFrameNanos { log += "${System.nanoTime()},${st.px()}" } }
                LaunchedEffect(Unit) {
                    Thread {
                        val r = Robot()
                        fun roll(n: Int, each: Long, d: Int) = repeat(n) { log += "${System.nanoTime()},R$d"; r.mouseWheel(d); Thread.sleep(each) }
                        r.mouseMove(450, 400); Thread.sleep(1500)
                        roll(1, 900, 1); roll(8, 90, 1); Thread.sleep(900); roll(4, 60, 1); roll(3, 60, -1); Thread.sleep(900)
                        exitApplication()
                    }.start()
                }
            }
        }
        File(out, "window-${if (before) "before" else "after"}-${System.getenv("ROUND")}.csv").writeText(log.joinToString("\n"))
    }

    @Test fun frameCost() {
        if (out == null) return
        TestEnv.init()
        val list = tracks()
        val panel = JPanel()
        val rows = StringBuilder()
        repeat(8) { round ->
            val st = LazyListState()
            var t = 1_000_000_000L
            var wheel: SmoothWheel? = null
            lateinit var scene: ImageComposeScene
            fun send(e: MouseWheelEvent) = scene.sendPointerEvent(PointerEventType.Scroll, Offset(450f, 400f), Offset(0f, e.preciseWheelRotation.toFloat()), timeMillis = t / 1_000_000, nativeEvent = e)
            scene = ImageComposeScene(900, 800, Density(1f)) {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val w = androidx.compose.runtime.remember { SmoothWheel(scope, { 1f }, { t }, ::send) }
                if (!before) wheel = w
                Box(Modifier.nestedScroll(w)) { Rows(st, list) }
            }
            val cost = ArrayList<Double>()
            val curve = ArrayList<Int>()
            fun frame(n: Int) = repeat(n) { t += 16_666_667; val a = System.nanoTime(); scene.render(t).close(); cost += (System.nanoTime() - a) / 1e6; curve += st.px() }
            repeat(60) { frame(1); Thread.sleep(5) }
            cost.clear(); curve.clear()
            fun roll(d: Int) { val e = MouseWheelEvent(panel, MouseEvent.MOUSE_WHEEL, 0, 0, 450, 400, 0, 0, 0, false, 0, 3, d, d.toDouble()); wheel?.mouseWheelMoved(e) ?: send(e) }
            repeat(40) { roll(1); frame(5) }
            repeat(40) { roll(-1); frame(5) }
            frame(30)
            val moved = cost.filterIndexed { i, _ -> i > 0 && curve[i] != curve[i - 1] }
            val s = moved.sorted()
            rows.append("$round 平均=%.2f 中位=%.2f p95=%.2f p99=%.2f 最大=%.2f 超16.7ms=%d/%d 最远=%d\n".format(s.average(), s[s.size / 2], s[s.size * 95 / 100], s[s.size * 99 / 100], s.last(), s.count { it > 16.7 }, s.size, curve.max()))
            scene.close()
        }
        File(out, "cost-${if (before) "before" else "after"}-${System.getenv("ROUND")}.txt").writeText(rows.toString())
    }
}
