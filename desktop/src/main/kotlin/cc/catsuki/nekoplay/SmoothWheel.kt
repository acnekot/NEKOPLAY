package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Container
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.event.MouseWheelListener
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sign

/** 事件当场先走这么久的路程，不等下一帧才动 */
private const val LEAD_NS = 8_000_000L
/** 触控板事件停了这么久以后，整格事件才重新当滚轮 */
private const val FINE_HOLD_NS = 250_000_000L
/** 滑行中鼠标移开这么远就停，剩下的距离不能滚到别的列表上 */
private const val LEAVE_DP = 120.0

/**
 * 电脑版滚轮的平滑滚动。一处装好，窗口里所有列表、面板和歌词页都生效：
 * 在滚轮事件进 Compose 之前接住，把一格拆成每帧一小段再照原路送进去。
 * 送到哪个列表、滚到头给不给外层，仍由 Compose 按原来的规则决定。
 *
 * Compose 1.12 自带的滚轮动画是固定的（匀速 1 dp/ms，最长 100 ms 后急停），没有调曲线的入口，
 * 只能用官方开关 compose.scrolling.smooth.enabled 整个关掉，由这里接管。
 *
 * 带小数的滚动量来自触控板或高精度滚轮，本来就连续（macOS 还自带惯性），原样送进去，不再叠动画。
 */
internal class SmoothWheel(
    private val scope: CoroutineScope,
    private val density: () -> Float,
    private val now: () -> Long = System::nanoTime,
    private val deliver: (MouseWheelEvent) -> Unit,
) : MouseWheelListener, NestedScrollConnection {
    private val glide = WheelGlide()
    private var src: MouseWheelEvent? = null
    private var start = Point()
    private var at = Point()
    private var clock = 0L
    private var loop: Job? = null
    /** 走了但还不到 1 像素、没送出去的部分 */
    private var carry = 0f
    private var fineAt: Long? = null

    // 列表实际收到了多少像素，由 onPreScroll 记下来：换算「一格是几像素」，并知道有没有滚到头
    private var sentNotches = 0f
    private var sentPx = 0f
    private var seen = false
    private var silent = 0
    private var lastPx = Offset.Zero
    private var lastAt: Long? = null

    val moving get() = glide.moving

    override fun mouseWheelMoved(e: MouseWheelEvent) {
        val rot = e.preciseWheelRotation.toFloat()
        val t = now()
        val fine = abs(rot - round(rot)) > .001f
        if (fine) fineAt = t
        val touchpad = fineAt?.let { t - it < FINE_HOLD_NS } == true
        if (rot == 0f || touchpad || AnimStyle.off || WheelSteps.on) { stop(); deliver(e); return }
        // 按住 / 松开 Shift 会换滚动方向，旧方向剩下的不带过去
        if (src?.isShiftDown != e.isShiftDown) stop()
        val fresh = !glide.moving
        src = e
        start = e.point; at = e.point
        if (fresh) { clock = t; carry = 0f; sentNotches = 0f; sentPx = 0f; seen = false; silent = 0 }
        glide.push(rot, Anim.f)
        if (fresh) tick(t)
        if (loop?.isActive != true) loop = scope.launch { while (glide.moving) withFrameNanos { tick(now()) } }
    }

    /** 点鼠标、按翻页键时停下，把滚动让给它们 */
    fun stop() { glide.stop(); carry = 0f }

    fun pointerMoved(p: Point) {
        at = p
        if (p.distance(start) > LEAVE_DP) stop()
    }

    /** [time] 用系统时钟：窗口给的帧时间从窗口打开时算起，和事件到达的时间对不上 */
    private fun tick(time: Long) {
        if (!glide.moving) return
        val target = time + LEAD_NS
        val dt = (target - clock) / 1e9f
        if (dt <= 0f) return
        clock = target
        // 窗口最小化或卡住很久才来的下一帧：不接着滑
        if (dt > .3f) { stop(); return }
        carry += glide.step(dt.coerceAtMost(.05f), Anim.f)
        // 自己处理滚轮的歌词页不报像素，按它们的一格 48 dp 算
        val px = if (sentPx > 0f) sentPx / sentNotches else 48f * density()
        if (abs(glide.left) * px < 1f) carry += glide.finish()
        // Compose 会丢掉不到半像素的滚动，攒够 1 像素再送，慢慢停下来那段才不会少走
        if (glide.moving && abs(carry) * px < 1f) return
        send(carry.also { carry = 0f })
    }

    private fun send(notches: Float) {
        val e = src ?: return
        silent++
        sentNotches += abs(notches)
        lastAt = now()
        deliver(MouseWheelEvent(e.component, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), e.modifiersEx, at.x, at.y, 0, 0, 0, false,
            e.scrollType, e.scrollAmount, 0, notches.toDouble()))
        // 刚才还在滚的列表不动了：滚到头了，干脆停住
        if (seen && silent >= 3) stop()
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && silent > 0) {
            sentPx += abs(available.x + available.y)
            lastPx = available
            seen = true; silent = 0
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && glide.moving && abs(available.x + available.y) > .5f) stop()
        return Offset.Zero
    }

    /**
     * 横向翻页和日期滚轮停下时会对齐到最近一项，往哪边对齐看松手速度。
     * 滑行收尾时速度已经接近零，滚一格会被拉回原位，所以按滚的方向补一个速度，和原来一格翻一页一样。
     */
    override suspend fun onPreFling(available: Velocity): Velocity {
        val t = lastAt ?: return Velocity.Zero
        if (glide.moving || now() - t > 200_000_000L) return Velocity.Zero
        lastAt = null
        val v = 1000f * density()
        return available - Velocity(sign(lastPx.x) * v, sign(lastPx.y) * v)
    }
}

/** 给窗口装上滚轮平滑滚动；返回的连接要挂在窗口内容最外层的 nestedScroll 上 */
@Composable internal fun rememberSmoothWheel(window: ComposeWindow): NestedScrollConnection {
    val scope = rememberCoroutineScope()
    val density by rememberUpdatedState(LocalDensity.current.density)
    val link = remember(window) { SmoothWheelLink(window, scope) { density } }
    DisposableEffect(link) { onDispose { link.close() } }
    return link.wheel
}

private class SmoothWheelLink(private val window: ComposeWindow, scope: CoroutineScope, density: () -> Float) {
    // Compose 在窗口的内容面板上收滚轮：换成我们的，拆好后再交给它原来的监听
    private val panel: Container? = wheelPanel(window.rootPane)
    private val inner: Array<MouseWheelListener> = panel?.mouseWheelListeners ?: emptyArray()
    val wheel = SmoothWheel(scope, density) { e -> inner.forEach { it.mouseWheelMoved(e) } }

    private val watch = AWTEventListener { ev ->
        if (!wheel.moving || ev !is java.awt.event.InputEvent) return@AWTEventListener
        val from = ev.component ?: return@AWTEventListener
        if (from !== window && SwingUtilities.getWindowAncestor(from) !== window) return@AWTEventListener
        when (ev.id) {
            MouseEvent.MOUSE_PRESSED -> wheel.stop()
            MouseEvent.MOUSE_MOVED -> wheel.pointerMoved(SwingUtilities.convertPoint(from, (ev as MouseEvent).point, panel))
            KeyEvent.KEY_PRESSED -> if ((ev as KeyEvent).keyCode in SCROLL_KEYS) wheel.stop()
        }
    }

    init {
        // 没找到 Compose 的监听（以后升级改了结构）就什么都不动，留着自带的滚动
        if (panel != null) {
            System.setProperty("compose.scrolling.smooth.enabled", "false")
            inner.forEach(panel::removeMouseWheelListener)
            panel.addMouseWheelListener(wheel)
            Toolkit.getDefaultToolkit().addAWTEventListener(watch, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.KEY_EVENT_MASK)
        }
    }

    fun close() {
        if (panel == null) return
        wheel.stop()
        Toolkit.getDefaultToolkit().removeAWTEventListener(watch)
        panel.removeMouseWheelListener(wheel)
        inner.forEach(panel::addMouseWheelListener)
    }

    private fun wheelPanel(c: Component): Container? {
        if (c !is Container) return null
        if (c.mouseWheelListeners.any { it.javaClass.name.startsWith("androidx.compose.ui.") }) return c
        return c.components.firstNotNullOfOrNull(::wheelPanel)
    }
}

private val SCROLL_KEYS = setOf(KeyEvent.VK_PAGE_UP, KeyEvent.VK_PAGE_DOWN, KeyEvent.VK_HOME, KeyEvent.VK_END,
    KeyEvent.VK_UP, KeyEvent.VK_DOWN, KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_SPACE)
