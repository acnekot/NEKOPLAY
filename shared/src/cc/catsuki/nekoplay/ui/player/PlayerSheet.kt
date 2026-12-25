package cc.catsuki.nekoplay

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import kotlin.math.abs

/**
 * 播放页开合。跟手下拉只决定是否收起，松手后按用户选择切换。
 * 共享封面独立缩放时播放页原地淡入淡出。没有可用封面时沿用抽屉或插件过渡。
 */
object PlayerSheet {
    /** 收起的门槛：拖过页面高度的这么多，或向下甩的速度超过 [FLING]（px/s） */
    const val CLOSE_RATIO = .18f
    const val FLING = 950f

    /** 跟手下拉在关掉动效时也能用，只是开合不再有过渡 */
    val on: Boolean get() = MotionEffects.playerSlide && !Screen.wide

    internal fun enter(mode: CoverTransition, hero: Boolean, custom: Boolean): EnterTransition = when {
        mode == CoverTransition.CUT || mode == CoverTransition.PUSH || custom -> EnterTransition.None
        mode == CoverTransition.FADE || hero -> fadeIn(Motion.page())
        on -> slideInVertically(Motion.page()) { it }
        MotionEffects.pageScale -> slideInVertically(Motion.page()) { it / 4 } + fadeIn(Motion.page()) + scaleIn(Motion.page(), initialScale = .96f)
        else -> slideInVertically(sp) { it }
    }

    internal fun exit(mode: CoverTransition, hero: Boolean, custom: Boolean): ExitTransition = when {
        mode == CoverTransition.CUT || mode == CoverTransition.PUSH || custom -> ExitTransition.None
        mode == CoverTransition.FADE || hero -> fadeOut(Motion.standard())
        on -> slideOutVertically(Motion.standard()) { it }
        MotionEffects.pageScale -> slideOutVertically(Motion.standard()) { it / 4 } + fadeOut(Motion.quick()) + scaleOut(Motion.standard(), targetScale = .97f)
        else -> slideOutVertically(sp) { it }
    }

    fun shouldClose(dragPx: Float, heightPx: Float, vy: Float) = dragPx > heightPx * CLOSE_RATIO || vy > FLING

    /** 上滑打开评论区的门槛：往上划过这么多 dp，或向上甩的速度超过 [FLING]（px/s） */
    const val OPEN_DP = 80f
    /** [upPx] 是从按下到松手往上走的距离（往上为正），[vy] 是松手时的竖直速度（往上为负） */
    fun shouldOpenComments(upPx: Float, openPx: Float, vy: Float) = upPx > 0f && (upPx > openPx || vy < -FLING)
}

/**
 * 封面页往上划打开评论区（设置 → 播放页 → 上滑打开评论区）。手指动过一小段、方向明显朝上才接管，
 * 之后这次触摸的移动都归它，松手时划得够远或甩得够快就调 [onOpen]；横着划、往下划、点按钮都原样交给子控件。
 *
 * 两种挂法：
 * - 挂在播放页最外层（和 [pullToClose] 一样在 Final 阶段看）：子控件自己接走的移动不算，进度条、按钮、横滑仪表带照常用。
 * - [catchAll] 为 true：挂在封面页时透明的那层歌词上。这层本来就要在 Initial 阶段吞掉所有触摸，不让看不见的歌词被滚动、被点，
 *   外层在 Final 阶段看到的都是已消费的事件，所以由它自己顺带认上划；[enabled] 为 false 时只吞事件。
 * 只认第一根手指；歌词页不挂（歌词要上下滚动）。手势挂在整块区域上，不挂在跑马灯之类会插 graphicsLayer 的控件里。
 */
internal fun Modifier.swipeUpOpen(enabled: Boolean, catchAll: Boolean = false, onOpen: () -> Unit): Modifier =
    if (!enabled && !catchAll) this else pointerInput(enabled, catchAll) {
        val pass = if (catchAll) PointerEventPass.Initial else PointerEventPass.Final
        val openPx = PlayerSheet.OPEN_DP * density
        awaitPointerEventScope {
            var id: PointerId? = null
            var start = Offset.Zero
            var taken = false; var dead = false
            val vt = VelocityTracker()
            while (true) {
                val ev = awaitPointerEvent(pass)
                if (enabled) {
                    if (id == null) ev.changes.firstOrNull { it.pressed && !it.previousPressed }?.let {
                        id = it.id; start = it.position; taken = false; dead = false
                        vt.resetTracking(); vt.addPosition(it.uptimeMillis, it.position)
                    }
                    val ch = ev.changes.firstOrNull { it.id == id }
                    if (ch == null) id = null else {
                        if (!taken && !dead) {
                            val d = ch.position - start
                            if (d.getDistance() > viewConfiguration.touchSlop) {
                                // 子控件接走了，或者不是明显朝上：这次触摸不管了
                                if ((!catchAll && ch.isConsumed) || -d.y <= abs(d.x) * 1.5f) dead = true else taken = true
                            }
                        }
                        if (taken) { vt.addPosition(ch.uptimeMillis, ch.position); ch.consume() }
                        if (!ch.pressed) {
                            val vy = runCatching { vt.calculateVelocity().y }.getOrDefault(0f)
                            if (taken && PlayerSheet.shouldOpenComments(start.y - ch.position.y, openPx, vy)) onOpen()
                            id = null
                        }
                    }
                }
                if (catchAll) ev.changes.forEach { it.consume() }
            }
        }
    }

/**
 * 往下拖收起：手指动过一小段、方向明显朝下、又没被子控件（进度条、歌词、横滑封面）接走时就接管，
 * 之后这次触摸的移动和抬起都归它；横着划、往上划、点按钮都原样交给子控件。
 * 要挂在跟着拖动平移的那层 graphicsLayer 外面：挂在里面时手指的页面内坐标随页面一起挪，
 * 页面每挪一下增量就被抵掉一截，拖动时在两个位置间来回跳。
 * [within] 是从顶上算起认手指的高度：私人 FM 只认按在返回栏里的，下面的封面卡和拨轮有自己的上下手势。
 */
internal fun Modifier.pullToClose(
    enabled: Boolean,
    onDrag: (Float) -> Unit,
    onEnd: (Float) -> Unit,
    within: Dp = Dp.Infinity,
): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.y > within.toPx()) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        val vt = VelocityTracker(); vt.addPosition(down.uptimeMillis, down.position)
        // 先在 Final 阶段看：子控件自己接走的移动不算；接管前页面还没动，页面内坐标就是手指位移
        var moved: Offset
        while (true) {
            val ch = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (!ch.pressed) return@awaitEachGesture
            val d = ch.position - down.position
            // 没动时子控件也会吃掉事件（按下态之类），只在真的动了以后才看是不是子控件接走的
            if (d.getDistance() > slop) {
                if (ch.isConsumed || d.y <= abs(d.x) * 1.5f) return@awaitEachGesture
                moved = d
                vt.addPosition(ch.uptimeMillis, down.position + moved)
                ch.consume(); onDrag(d.y)
                break
            }
        }
        while (true) {
            val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            val step = ch.positionChange()
            ch.consume()
            if (!ch.pressed) break
            moved += step
            vt.addPosition(ch.uptimeMillis, down.position + moved)
            if (step.y != 0f) onDrag(step.y)
        }
        onEnd(runCatching { vt.calculateVelocity().y }.getOrDefault(0f))
    }
}

/**
 * 在跟着页面平移的控件里量手指位移：页面内坐标换成根坐标再相减，页面自己挪的那一截不算进增量。
 * 事件分发与坐标换算都使用该帧的页面位置。
 */
internal class RootDrag {
    private var coords: LayoutCoordinates? = null
    private var last = Float.NaN
    val modifier: Modifier = Modifier.onPlaced { coords = it }
    fun reset() { last = Float.NaN }
    fun rootY(local: Offset): Float = coords?.takeIf { it.isAttached }?.localToRoot(local)?.y ?: local.y
    /** 这次相对上次的根坐标位移；第一次用检测器给的增量 */
    fun delta(local: Offset, fallback: Float): Float {
        val y = rootY(local); val d = if (last.isNaN()) fallback else y - last; last = y; return d
    }
}
