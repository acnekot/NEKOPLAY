package cc.catsuki.nekoplay

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import kotlin.math.abs

/**
 * 手机上播放页的开合：点播放条整页从底部平移上来（和往下拖收起是同一个方向的抽屉）；在页面上直接往下拖，整页跟着手指走，
 * 不压暗、不缩放，后面的页面原样露出来。松手时拖过一段或甩得快就接着滑走，否则弹回。
 */
object PlayerSheet {
    const val ENTER_MS = 320
    const val EXIT_MS = 260
    /** 收起的门槛：拖过页面高度的这么多，或向下甩的速度超过 [FLING]（px/s） */
    const val CLOSE_RATIO = .18f
    const val FLING = 950f

    /** 跟手下拉在关掉动效时也能用，只是开合不再有过渡 */
    val on: Boolean get() = MotionEffects.playerSlide && !Screen.wide
    /** 从屏幕底下整页滑上来，先快后慢落到位 */
    val enter: EnterTransition get() = if (AnimStyle.off) EnterTransition.None else slideInVertically(tween(ENTER_MS, easing = LinearOutSlowInEasing)) { it }
    /** 从当前拖到的位置接着往下滑出屏幕 */
    val exit: ExitTransition get() = if (AnimStyle.off) ExitTransition.None else slideOutVertically(tween(EXIT_MS, easing = FastOutLinearInEasing)) { it }

    fun shouldClose(dragPx: Float, heightPx: Float, vy: Float) = dragPx > heightPx * CLOSE_RATIO || vy > FLING
}

/**
 * 往下拖收起：手指动过一小段、方向明显朝下、又没被子控件（进度条、歌词、横滑封面）接走时就接管，
 * 之后这次触摸的移动和抬起都归它；横着划、往上划、点按钮都原样交给子控件。
 * 要挂在跟着拖动平移的那层 graphicsLayer 外面：挂在里面时手指的页面内坐标随页面一起挪，
 * 页面每挪一下增量就被抵掉一截，拖动时在两个位置间来回跳。
 */
internal fun Modifier.pullToClose(
    enabled: Boolean,
    onDrag: (Float) -> Unit,
    onEnd: (Float) -> Unit,
): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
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
 * 换算和事件分发用的是同一时刻的平移量（拖动的 snapTo 要等下一帧才生效），所以前后一致。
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
