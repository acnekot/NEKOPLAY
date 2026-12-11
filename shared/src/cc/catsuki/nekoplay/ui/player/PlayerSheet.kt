package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * 手机上播放页的开合：点播放条淡入打开；按住顶栏往下拖、或长按页面任意处再往下拖，整页跟着手指走，
 * 不压暗、不缩放，后面的页面原样露出来。松手时拖过一段或甩得快就接着滑走，否则弹回。
 * 页面主体要先长按才能拖，免得点按钮、拖进度条时误收起；没长按就往下划会提示一行小字。
 */
object PlayerSheet {
    const val ENTER_MS = 200
    const val EXIT_MS = 260
    /** 收起的门槛：拖过页面高度的这么多，或向下甩的速度超过 [FLING]（px/s） */
    const val CLOSE_RATIO = .18f
    const val FLING = 950f

    /** 跟手下拉在关掉动效时也能用，只是开合不再有过渡 */
    val on: Boolean get() = MotionEffects.playerSlide && !Screen.wide
    val enter: EnterTransition get() = if (AnimStyle.off) EnterTransition.None else fadeIn(tween(ENTER_MS))
    /** 从当前拖到的位置接着往下滑出屏幕 */
    val exit: ExitTransition get() = if (AnimStyle.off) ExitTransition.None else slideOutVertically(tween(EXIT_MS, easing = FastOutLinearInEasing)) { it }

    fun shouldClose(dragPx: Float, heightPx: Float, vy: Float) = dragPx > heightPx * CLOSE_RATIO || vy > FLING

    /** 页面上方的小字提示：长按后显示「往下拖可以收起」；没长按就往下划时提示要先长按 */
    var hint by mutableStateOf<String?>(null); internal set
    internal var hintSeq by mutableIntStateOf(0)
    internal fun showHint(text: String?) { hint = text; hintSeq++ }

    const val HINT_ARMED = "往下拖可以收起"
    const val HINT_HOLD = "长按后往下拖，可以收起播放页"
}

/**
 * 长按后才接管的下拉：长按前手指先动了就放手（留给按钮、进度条、歌词），往下划时只提示一行小字；
 * 长按到了以后这次触摸的移动和抬起都归它，子控件不会再当成点击。
 */
internal fun Modifier.holdToDrag(
    enabled: Boolean,
    onArm: () -> Unit,
    onDrag: (Float) -> Unit,
    onEnd: (Float) -> Unit,
): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val slop = viewConfiguration.touchSlop
        // 先在 Final 阶段看：子控件（顶栏、进度条、歌词）自己接走的移动不算
        val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val ch = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull 0
                if (!ch.pressed) return@withTimeoutOrNull 0
                val d = ch.position - down.position
                // 没动时子控件也会吃掉事件（按下态之类），只在真的动了以后才看是不是子控件接走的
                if (d.getDistance() > slop) return@withTimeoutOrNull if (!ch.isConsumed && d.y > abs(d.x) * 1.5f) 1 else 0
            }
            @Suppress("UNREACHABLE_CODE") 0
        }
        if (early != null) { if (early == 1) PlayerSheet.showHint(PlayerSheet.HINT_HOLD); return@awaitEachGesture }
        onArm(); PlayerSheet.showHint(PlayerSheet.HINT_ARMED)
        val vt = VelocityTracker(); vt.addPosition(down.uptimeMillis, down.position)
        var last = down.position.y
        while (true) {
            val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            ch.consume()
            if (!ch.pressed) break
            vt.addPosition(ch.uptimeMillis, ch.position)
            onDrag(ch.position.y - last); last = ch.position.y
        }
        PlayerSheet.showHint(null)
        onEnd(runCatching { vt.calculateVelocity().y }.getOrDefault(0f))
    }
}

/** 页面上方的提示小字，过一会儿自己淡出 */
@Composable internal fun PlayerSheetHint(modifier: Modifier) {
    val text = PlayerSheet.hint
    LaunchedEffect(PlayerSheet.hintSeq) { if (PlayerSheet.hint == PlayerSheet.HINT_HOLD) { delay(2200); PlayerSheet.hint = null } }
    var shown by remember { mutableStateOf(text) }
    if (text != null && text != shown) shown = text
    AnimatedVisibility(text != null, modifier, enter = fadeIn(tween(140)), exit = fadeOut(tween(220))) {
        Box(Modifier.background(Color.Black.copy(alpha = .45f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp)) {
            T(shown ?: "", 11, Color.White.copy(alpha = .85f))
        }
    }
}
