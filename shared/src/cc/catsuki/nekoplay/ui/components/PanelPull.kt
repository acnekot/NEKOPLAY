package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs

// ======================= 底部面板：往下拉收起 =======================
// 菜单、播放队列、评论、播放设备……从底部弹出来的都用这一套：按住标题往下拉，或者列表停在最上面时接着往下拉，
// 整块跟着手指走，松手按播放页同一套门槛收起或弹回。
// 和列表滚动抢手势的办法：按下时列表不在最上面，这次按下就只滚列表；滚到顶也不带走面板，松开再拉一次才算。

/** 鼠标只能抓面板顶上这一截：鼠标在列表里拖动本来就不滚动，不该把面板带走 */
private val MOUSE_GRAB = 72.dp

/** 往上拖过这么多就展开 */
private val EXPAND_UP = 24.dp

/** 记一次按下里面板该走多少。[pulled] 是已经拉下来的距离（px） */
internal abstract class PullTrack : NestedScrollConnection {
    abstract val pulled: Float
    abstract fun move(dy: Float)
    /** 松手；[vy] 往下为正，[up] 是没有可退的余地后还往上拖的距离 */
    abstract fun release(vy: Float, up: Float, expandPx: Float)
    /** 往上拖标题有没有用（能展开的面板） */
    open val takesUp: Boolean get() = false
    /** 这次按下要不要管 */
    open fun begin(): Boolean = true

    private var held = false
    private var listMoved = 0f
    private var listSlack = 0f
    private var letGo = false

    internal fun press(slack: Float): Boolean {
        letGo = false; listMoved = 0f; listSlack = slack
        held = begin()
        return held
    }

    internal fun lift(vy: Float, up: Float, expandPx: Float) {
        held = false; letGo = pulled > 0f
        release(vy, up, expandPx)
    }

    // 滚轮也报 UserInput，但没有按着；松手后列表自己滑到顶也不算
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!held || source != NestedScrollSource.UserInput || available.y >= 0f || pulled <= 0f) return Offset.Zero
        val use = available.y.coerceAtLeast(-pulled)
        move(use)
        return Offset(0f, use)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!held || source != NestedScrollSource.UserInput) return Offset.Zero
        if (pulled <= 0f) listMoved += abs(consumed.y)
        if (available.y <= 0f || (listMoved > listSlack && pulled <= 0f)) return Offset.Zero
        move(available.y)
        return Offset(0f, available.y)
    }

    // 面板拉开了一截时，松手的速度归面板，列表不再跟着滑
    override suspend fun onPreFling(available: Velocity): Velocity = if (letGo || (held && pulled > 0f)) available else Velocity.Zero
}

/**
 * 从底部弹出的面板。[expandable] 的往上拖标题能展开到更高（[expanded]），往下拖先收回原来的高度，再拖才关掉。
 * [startExpanded] 的一打开就是展开的高度。
 * 关掉后停在松手的位置，由外面的退场动画接着滑下去。
 */
@Stable internal class PanelPull(scope: CoroutineScope, private val expandable: Boolean, private val startExpanded: Boolean, private val close: () -> Unit) : PullTrack() {
    private val motion = PlayerMotion(scope, open = true, push = true)
    private var closing = false
    var expanded by mutableStateOf(startExpanded)

    override val pulled: Float get() = motion.dragPx
    override val takesUp: Boolean get() = expandable && !expanded
    override fun begin(): Boolean = !closing
    override fun move(dy: Float) = motion.moveBy(dy)

    override fun release(vy: Float, up: Float, expandPx: Float) {
        val px = motion.dragPx
        when {
            px <= 0f -> if (takesUp && (up > expandPx || (up > 0f && vy < -PlayerSheet.FLING))) expanded = true
            vy < -PlayerSheet.FLING || !PlayerSheet.shouldClose(px, motion.height, vy) -> motion.rebound()
            expanded && px < motion.height * EXPANDED_CLOSE -> { expanded = false; motion.rebound() }
            else -> { closing = true; close() }
        }
    }

    /** 退场走到一半又被打开：回到原位接着用 */
    fun reopen() {
        if (!closing) return
        closing = false; expanded = startExpanded
        motion.rebound()
    }

    fun resize(h: Int) { motion.height = h.toFloat().coerceAtLeast(1f) }
    fun topPx(h: Float): Float = motion.topPx(h)

    private companion object {
        /** 展开着的面板往下拖过这么多才直接关掉，不到就只收回原来的高度 */
        const val EXPANDED_CLOSE = .45f
    }
}

/** [key] 换了（同一块面板里换成另一份内容）就从头来；[open] 是外面让不让它开着 */
@Composable internal fun rememberPanelPull(key: Any?, open: Boolean, expandable: Boolean = false, startExpanded: Boolean = false, close: () -> Unit): PanelPull {
    val scope = rememberCoroutineScope()
    val act by rememberUpdatedState(close)
    val pull = remember(key, expandable, startExpanded) { PanelPull(scope, expandable, startExpanded) { act() } }
    LaunchedEffect(pull, open) { if (open) pull.reopen() }
    return pull
}

/** 挂在面板最外面（底色、圆角之前）：手势在不动的外层认，里面整块平移 */
internal fun Modifier.panelPull(pull: PanelPull): Modifier = this
    .onSizeChanged { pull.resize(it.height) }
    .pullTrack(pull)
    .graphicsLayer { translationY = pull.topPx(size.height) }

/** 子控件（列表、滑块、拖动手柄、横滑）自己接走的手势不管，剩下的竖直拖动归 [track]；列表到顶以后的部分走嵌套滚动 */
internal fun Modifier.pullTrack(track: PullTrack): Modifier = this.nestedScroll(track).pointerInput(track) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val slop = viewConfiguration.touchSlop
        if (!track.press(slop / 2)) return@awaitEachGesture
        val canDown = down.type != PointerType.Mouse || down.position.y <= MOUSE_GRAB.toPx()
        // 手指位置自己从每次的增量累加：YT Music 的队列挂在会跟着挪的容器里，直接读坐标会把挪掉的那截抵回去
        val vt = VelocityTracker(); var at = down.position; vt.addPosition(down.uptimeMillis, at)
        var mine = false; var theirs = false; var up = 0f
        fun drag(dy: Float) { if (dy < 0f && track.pulled <= 0f) up -= dy else { track.move(dy); up = 0f } }
        while (true) {
            // 接管前在最后一轮看，子控件先挑；接管后抢在最前面，子控件不会再当成点按
            val ch = awaitPointerEvent(if (mine) PointerEventPass.Initial else PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
            val step = ch.positionChangeIgnoreConsumed()
            at += step; vt.addPosition(ch.uptimeMillis, at)
            if (mine) {
                val dy = if (ch.isConsumed) 0f else step.y
                ch.consume()
                if (!ch.pressed) break
                drag(dy)
                continue
            }
            if (!ch.pressed) break
            val d = at - down.position
            if (theirs || d.getDistance() <= slop) continue
            when {
                ch.isConsumed || abs(d.y) <= abs(d.x) * 1.5f || !canDown -> theirs = true
                abs(d.y) <= slop -> {} // 再走一点，列表要接的话这时还没接
                d.y < 0f && !track.takesUp -> theirs = true
                else -> { mine = true; ch.consume(); drag(d.y) }
            }
        }
        track.lift(runCatching { vt.calculateVelocity().y }.getOrDefault(0f), up, EXPAND_UP.toPx())
    }
}

/** 面板顶上的短横条：看见它就知道能往下拉 */
@Composable internal fun PanelGrip(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).background(c.l3)) }
