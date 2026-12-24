package cc.catsuki.nekoplay

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.JPanel
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 平滑滚动接到真的 Compose 列表上：和窗口里一样，滚轮事件经 SmoothWheel 拆开再送进场景 */
class SmoothWheelTest {
    private var animStyle = 0

    @BeforeTest fun setUp() { TestEnv.init(); animStyle = AnimStyle.style; AnimStyle.style = 0; Anim.level = 1 }

    @AfterTest fun tearDown() { AnimStyle.style = animStyle }

    private class Rig(private val hz: Int = 60, content: @Composable () -> Unit) {
        var t = 1_000_000_000L
        val sent = ArrayList<Double>()
        lateinit var wheel: SmoothWheel
        val scene: ImageComposeScene = ImageComposeScene(400, 400, Density(1f)) {
            val scope = rememberCoroutineScope()
            wheel = androidx.compose.runtime.remember { SmoothWheel(scope, { 1f }, { t }, ::send) }
            Box(Modifier.fillMaxSize().nestedScroll(wheel)) { content() }
        }

        init { frames(3); scene.sendPointerEvent(PointerEventType.Move, Offset(200f, 100f)); frames(1) }

        private fun send(e: MouseWheelEvent) {
            sent += e.preciseWheelRotation
            val d = e.preciseWheelRotation.toFloat()
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(e.x.toFloat(), e.y.toFloat()), if (e.isShiftDown) Offset(d, 0f) else Offset(0f, d),
                timeMillis = t / 1_000_000, nativeEvent = e)
        }

        /** 滚一下；系统默认一格三行 */
        fun roll(d: Double, shift: Boolean = false, y: Int = 100) = wheel.mouseWheelMoved(MouseWheelEvent(PANEL, MouseEvent.MOUSE_WHEEL, t / 1_000_000,
            if (shift) InputEvent.SHIFT_DOWN_MASK else 0, 200, y, 0, 0, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, d.toInt(), d))

        fun frames(n: Int, each: () -> Unit = {}) = repeat(n) { t += 1_000_000_000L / hz; scene.render(t); each() }

        /** 滑完，并等 Compose 收掉这次滚动。它按真实时间等 50 ms，所以这里的帧也按真实时间走 */
        fun settle() = repeat(50) { Thread.sleep(1000L / hz); frames(1) }
    }

    @Composable private fun Tall(st: ScrollState, rows: Int = 100) = Column(Modifier.fillMaxSize().verticalScroll(st)) { repeat(rows) { Box(Modifier.fillMaxWidth().height(60.dp)) } }

    private fun rig(hz: Int = 60, content: @Composable () -> Unit, body: Rig.() -> Unit) = Rig(hz, content).run { try { body() } finally { scene.close() } }

    /** 直接滚一格应该走多少像素（各系统的公式不同） */
    private val notchPx: Int by lazy {
        val st = ScrollState(0)
        AnimStyle.style = 3
        rig(content = { Tall(st) }) { roll(1.0); frames(3) }
        AnimStyle.style = 0
        st.value
    }

    @Test fun oneNotchGlidesTheSameDistance() {
        val st = ScrollState(0)
        rig(content = { Tall(st) }) {
            val at = ArrayList<Int>()
            roll(1.0)
            assertTrue(st.value > 0, "滚下去的当场就动了")
            frames(30) { at += st.value }
            assertTrue(at[1] in 1 until notchPx / 2, "不是一下跳到位：$at")
            assertTrue(at.zipWithNext().all { (a, b) -> b >= a }, "一路往前：$at")
            assertTrue(at[11] > notchPx * .85, "0.2 秒走完大半：$at")
            assertTrue(abs(at.last() - notchPx) <= 2, "总距离和原来一样：$at，一格 $notchPx")
            assertTrue(!wheel.moving, "半秒内停稳")
        }
    }

    @Test fun spinningKeepsMovingEveryFrame() {
        for (hz in listOf(60, 144)) {
            val st = ScrollState(0)
            rig(hz, content = { Tall(st) }) {
                val v = ArrayList<Int>()
                var last = 0
                repeat(8) { roll(1.0); frames(hz / 10) { v += st.value - last; last = st.value } }
                assertTrue(v.drop(hz / 5).min() > 0, "$hz Hz 连续滚中间没有停顿的帧：$v")
                frames(hz)
                assertTrue(abs(st.value - 8 * notchPx) <= 6, "$hz Hz 八格的总距离：${st.value}，应为 ${8 * notchPx}")
            }
        }
    }

    @Test fun reverseTurnsAroundAtOnce() {
        val st = ScrollState(3000)
        rig(content = { Tall(st) }) {
            repeat(4) { roll(1.0); frames(3) }
            val top = st.value
            roll(-1.0)
            frames(1)
            assertTrue(st.value < top, "反向一滚就往回走：$top → ${st.value}")
        }
    }

    @Test fun stopsDeadAtTheEnd() {
        val st = ScrollState(0)
        rig(content = { Tall(st, 8) }) {
            roll(6.0); frames(8)
            assertEquals(st.maxValue, st.value)
            assertTrue(!wheel.moving, "到底就停，不再空滚")
            repeat(3) { roll(1.0); frames(2) }
            assertEquals(st.maxValue, st.value)
            Thread.sleep(80); frames(2)
            roll(-1.0); frames(1)
            assertTrue(st.value < st.maxValue, "往回滚立刻动")
        }
    }

    @Test fun touchpadPassesStraightThrough() {
        val st = ScrollState(0)
        rig(content = { Tall(st) }) {
            val deltas = listOf(.1, .35, .8, 1.0, 1.4, 1.0, .6, .2)
            deltas.forEach { roll(it); frames(1) }
            assertEquals(deltas, sent, "触控板的增量原样送进去，中间凑巧是整数的也一样")
            assertTrue(!wheel.moving)
            val end = st.value
            frames(20)
            assertEquals(end, st.value, "手停就停，不叠惯性")
        }
    }

    @Test fun rowInsidePageOnlyTakesHorizontal() {
        val page = ScrollState(0)
        val row = ScrollState(0)
        rig(content = {
            Column(Modifier.fillMaxSize().verticalScroll(page)) {
                Row(Modifier.fillMaxWidth().height(200.dp).horizontalScroll(row)) { repeat(40) { Box(Modifier.size(100.dp)) } }
                repeat(50) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }) {
            roll(1.0); settle()
            assertTrue(page.value > 0 && row.value == 0, "竖着滚归页面：${page.value} / ${row.value}")
            page.dispatchRawDelta(-page.value.toFloat()); frames(1)
            roll(1.0, shift = true); settle()
            assertTrue(row.value > 0 && page.value == 0, "按住 Shift 归横向列表：${page.value} / ${row.value}")
        }
    }

    @Test fun innerListKeepsTheGlideThenHandsOver() {
        val page = ScrollState(0)
        val inner = ScrollState(0)
        rig(content = {
            Column(Modifier.fillMaxSize().verticalScroll(page)) {
                Column(Modifier.fillMaxWidth().height(200.dp).verticalScroll(inner)) { repeat(4) { Box(Modifier.fillMaxWidth().height(60.dp)) } }
                repeat(50) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }) {
            roll(1.0); frames(4)
            assertTrue(inner.value > 0 && page.value == 0, "里面的列表先滚：${inner.value} / ${page.value}")
            repeat(3) { roll(1.0); frames(4) }
            assertEquals(inner.maxValue, inner.value)
            settle()
            val before = page.value
            roll(1.0); settle()
            assertTrue(page.value > before, "里面到底以后再滚，外层接着滚")
        }
    }

    @Test fun snapRowMovesOnInsteadOfBouncingBack() {
        lateinit var st: LazyListState
        rig(content = {
            st = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyRow(Modifier.fillMaxSize(), state = st, flingBehavior = rememberSnapFlingBehavior(st, SnapPosition.Start)) { items(20) { Box(Modifier.width(300.dp).height(300.dp)) } }
        }) {
            roll(1.0, shift = true); settle(); settle()
            assertEquals(1, st.firstVisibleItemIndex, "滚一格翻到下一项")
            assertEquals(0, st.firstVisibleItemScrollOffset, "并且对齐")
        }
    }

    @Test fun steppedControlsGetWholeNotches() {
        val got = ArrayList<Float>()
        rig(content = {
            Box(Modifier.fillMaxSize().wheelSteps().pointerInput(Unit) {
                awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Scroll) got += e.changes[0].scrollDelta.y } }
            })
        }) {
            roll(1.0); roll(-1.0); frames(5)
            assertEquals(listOf(1f, -1f), got)
        }
        assertTrue(!WheelSteps.on, "页面关掉后标记跟着撤")
    }

    /** 歌词页自己听滚轮（AmllLyrics / PlayerLyrics），没改它们的代码：收到的就是拆好的小段，一段接一段加起来正好一格 */
    @Test fun pagesReadingTheWheelThemselvesGetSmallSteps() {
        val got = ArrayList<Float>()
        rig(content = {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Scroll) got += e.changes[0].scrollDelta.y } }
            })
        }) {
            roll(1.0); frames(30)
            assertTrue(got.size >= 10 && got.max() < .3f, "拆成了小段：$got")
            assertEquals(1f, got.sum(), 1e-3f)
        }
    }

    @Test fun clickStopsAndMotionOffJumps() {
        val st = ScrollState(0)
        rig(content = { Tall(st) }) {
            roll(3.0); frames(2); wheel.stop()
            val held = st.value
            frames(20)
            assertEquals(held, st.value, "按下鼠标就停在原地")
            AnimStyle.style = 3
            Thread.sleep(80); frames(2)
            roll(1.0); frames(1)
            assertEquals(held + notchPx, st.value, "关掉动效时直接滚到位")
        }
    }

    private companion object { val PANEL = JPanel() }
}
