package cc.catsuki.nekoplay

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 位移只在绘制时读取。手指直接更新位置，只有松手或切页才启动动画。 */
@Stable
internal class PlayerMotion(private val scope: CoroutineScope, open: Boolean, val push: Boolean) {
    private var offset by mutableFloatStateOf(if (push && !open) 1f else 0f)
    private var settling: Job? = null
    private var interactive = open
    var height by mutableFloatStateOf(1f)
    var opaque by mutableStateOf(false)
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

    /** 滑到底边外面，走完或被叫停才返回；之后不再跟手，直到 [reset] */
    suspend fun slideOut() {
        interactive = false
        settle(1f, Motion.standard())
        settling?.join()
    }

    /** 立刻回到原位 */
    fun reset() {
        settling?.cancel()
        settling = null
        offset = 0f
        interactive = true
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

/** 保留底页的布局和封面位置，只跳过被不透明播放页盖住的绘制。 */
internal fun Modifier.playerBackground(motion: PlayerMotion, active: Boolean): Modifier = when {
    !active -> this
    motion.push -> graphicsLayer {
        translationY = motion.topPx(size.height) - size.height
    }
    else -> drawWithContent {
        when {
            !motion.opaque -> drawContent()
            motion.atTop -> Unit
            // 微缩时两侧也会露出底页。
            !PlayerSheet.on && MotionEffects.pageScale -> drawContent()
            else -> clipRect(bottom = ceil(motion.topPx(size.height))) { this@drawWithContent.drawContent() }
        }
    }
}
