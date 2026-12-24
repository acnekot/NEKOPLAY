package cc.catsuki.nekoplay

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Bitmap
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 私人 FM：按住顶部返回栏往下拉退出。手机和宽窗口都把整个界面跑起来，真的按、拖、松手（设了 SHOT_DIR 时存图） */
class FmPullTest {
    private val keep = Engine.state.value
    private val keepLook = Look.style

    @BeforeTest fun setUp() {
        TestEnv.init(); Screen.wide = false; Look.style = 1
        // 别的测试留下的崩溃记录会在第一次开界面时弹一次「上次意外退出了」，盖在页面上先吃掉一次返回
        CrashLog.markSeen(); PlayerBus.openSeq.value = 0
        Engine.state.value = PlayState(queue = (1..4).map { Track("pull$it", "夜航船 $it", "白鹭", "专辑", 186_000, null) }, index = 1, playing = true, fm = true)
    }

    @AfterTest fun tearDown() { Screen.wide = false; Look.style = keepLook; Engine.state.value = keep }

    /** 和真窗口一样，界面协程都回到画面这条线程上跑 */
    private class UiThread : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private class Ui(val scene: ImageComposeScene, val nav: Nav, val thread: UiThread, val mouse: Boolean) {
        var now = 0L
        /** 往后走 [ms] 毫秒画面时间，两帧并一帧画 */
        fun run(ms: Long) { val end = now + ms; while (now < end) { thread.drain(); scene.render(now * 1_000_000); now += 32 } }
        fun send(type: PointerEventType, at: Offset) {
            if (mouse) scene.sendPointerEvent(type, at, timeMillis = now, type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release), button = if (type == PointerEventType.Move) null else PointerButton.Primary)
            else scene.sendPointerEvent(type, at, timeMillis = now, type = PointerType.Touch)
            run(32)
        }
        /** 按下、分几步拖到 [to]，停一下（松手按距离算，不算甩）；不松手 */
        fun drag(from: Offset, to: Offset, steps: Int = 12) {
            send(PointerEventType.Press, from)
            for (i in 1..steps) send(PointerEventType.Move, from + (to - from) * (i / steps.toFloat()))
            run(160)
        }
        fun drop(at: Offset) { send(PointerEventType.Release, at); run(600) }
        fun row(y: Int): List<Int> = scene.render(now * 1_000_000).use { img -> Bitmap.makeFromImage(img).use { b -> (0 until b.width).map { b.getColor(it, y) } } }
        fun shot(name: String) { System.getenv("SHOT_DIR")?.let { d -> File(d).mkdirs(); File(d, "fm-pull-$name.png").writeBytes(scene.render(now * 1_000_000).encodeToData()!!.bytes) } }
    }

    private fun app(w: Int, h: Int, mouse: Boolean, body: Ui.() -> Unit) {
        val lang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        val thread = UiThread()
        val scene = ImageComposeScene(w, h, Density(1f), thread) { NekoTheme { Root() } }
        try {
            thread.drain(); scene.render(0); thread.drain()
            if (Onboard.showing) Onboard.finish()
            val nav = assertNotNull(Keys.nav)
            nav.stack.clear(); nav.tab = 0
            Ui(scene, nav, thread, mouse).apply { now = 16; run(600); body() }
        } finally { scene.close(); I18n.set(lang) }
    }

    /** [bar] 按在返回栏上的点，[below] 按在返回栏下面、大标题旁边空白处的点，[line] 主页上用来核对位置的一行 */
    private fun Ui.pullsOut(tag: String, bar: Offset, below: Offset, line: Int) {
        val home = row(line)
        nav.push(Page.Fm); run(600); shot("$tag-0")
        val fm = row(line)
        assertTrue(home != fm)

        drag(bar, bar + Offset(4f, 90f)); shot("$tag-1-short")
        assertTrue(row(line) != fm, "页面跟着手指走")
        drop(bar + Offset(4f, 90f))
        assertEquals(listOf<Page>(Page.Fm), nav.stack.toList(), "拉得不够，弹回原位"); assertEquals(fm, row(line))

        drag(below, below + Offset(0f, 420f)); drop(below + Offset(0f, 420f))
        assertEquals(1, nav.stack.size, "按在返回栏下面往下拉不退出"); assertEquals(fm, row(line))

        drag(bar, bar + Offset(260f, 60f)); drop(bar + Offset(260f, 60f))
        assertEquals(1, nav.stack.size, "横着划不算"); assertEquals(fm, row(line))

        drag(bar, bar + Offset(0f, 420f)); shot("$tag-2-far")
        assertEquals(1, nav.stack.size, "还没松手，页面留着")
        drop(bar + Offset(0f, 420f)); shot("$tag-3-home")
        assertTrue(nav.stack.isEmpty(), "拉过门槛松手退出"); assertEquals(home, row(line), "主页在原位")

        // 再进来一次：不带着上次拉下去的位置，点一下返回栏照样返回
        nav.push(Page.Fm); run(600); assertEquals(fm, row(line))
        send(PointerEventType.Press, bar); run(48); drop(bar)
        assertTrue(nav.stack.isEmpty(), "点返回栏还是返回"); assertEquals(home, row(line))

        // 快速往下甩，拉得不远也退出
        nav.push(Page.Fm); run(600)
        send(PointerEventType.Press, bar)
        for (i in 1..3) send(PointerEventType.Move, bar + Offset(0f, 40f * i))
        drop(bar + Offset(0f, 120f))
        assertTrue(nav.stack.isEmpty(), "往下甩退出")
    }

    @Test fun phone() = app(412, 892, false) { pullsOut("phone", Offset(200f, 80f), Offset(330f, 125f), 865) }

    @Test fun wide() = app(1280, 800, true) { pullsOut("wide", Offset(700f, 24f), Offset(500f, 60f), 120) }

    /** 半路按返回：立刻回到普通的返回，不会再多退一页 */
    @Test fun backWhilePulling() = app(412, 892, false) {
        val bar = Offset(200f, 80f)
        nav.push(Page.Settings); nav.push(Page.Fm); run(600)
        drag(bar, bar + Offset(0f, 300f))
        assertNull(nav.sheet, "上面盖着别的面板：${nav.sheet?.title}")
        nav.back(); run(300); drop(bar + Offset(0f, 300f))
        assertEquals(listOf<Page>(Page.Settings), nav.stack.toList())
    }
}
