package cc.catsuki.nekoplay

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 位移只在绘制时读取。手指直接更新位置，只有松手或切页才启动动画。 */
@Stable
internal class PlayerMotion(private val scope: CoroutineScope, open: Boolean, val push: Boolean) {
    private var offset by mutableFloatStateOf(if (push && !open) 1f else 0f)
    private var settling: Job? = null
    private var interactive = open
    var height by mutableFloatStateOf(1f)
    val dragPx get() = offset * height
    val closed get() = offset >= 1f
    val atTop get() = offset == 0f

    fun moveBy(dy: Float) {
        if (!interactive) return
        settling?.cancel()
        settling = null
        offset = (offset + dy / height).coerceIn(0f, 1f)
    }

    fun show(open: Boolean) {
        interactive = open
        if (push) settle(if (open) 0f else 1f, if (open) Motion.page() else Motion.standard())
        else if (open) {
            settling?.cancel()
            offset = 0f
        }
    }

    fun rebound() {
        if (interactive) settle(0f, Motion.hero())
    }

    private fun settle(target: Float, spec: FiniteAnimationSpec<Float>) {
        settling?.cancel()
        if (offset == target) return
        val h = height
        settling = scope.launch {
            animate(offset * h, target * h, animationSpec = spec) { value, _ ->
                offset = (value / h).coerceIn(0f, 1f)
            }
            offset = target
        }
    }

    // 两页共享同一条像素边界。窗口尺寸变化时保留已展开的比例。
    fun topPx(h: Float): Float = if (push) (offset * h).roundToInt().toFloat() else offset * h
}

@Composable internal fun rememberPlayerMotion(nav: Nav): PlayerMotion {
    val push = MotionEffects.effectiveCoverTransition == CoverTransition.PUSH
    val scope = rememberCoroutineScope()
    return remember(nav, push) { PlayerMotion(scope, nav.player, push) }
}

internal fun Modifier.pushBehind(motion: PlayerMotion, active: Boolean): Modifier =
    if (!motion.push || !active) this else graphicsLayer {
        translationY = motion.topPx(size.height) - size.height
    }
