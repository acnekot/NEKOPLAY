package cc.catsuki.nekoplay

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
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
    /** 退场时布局往右挪开了多少，见 [playerExitGhost] */
    var aside by mutableIntStateOf(0)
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

/** 退场的播放页挪开的距离，比任何窗口都宽 */
private const val ASIDE = 1 shl 14

/** 播放页的布局眼下往右挪开了多少像素。量播放页里控件的位置时要减掉，才是看到的位置 */
internal val LocalPlayerAside = staticCompositionLocalOf<() -> Float> { { 0f } }

/**
 * 收起后播放页还要淡出、飞封面，这一小会儿只留画面：布局挪到窗口外面，触摸直接落到底下的页面；画的时候再挪回来，看着没动。
 * 不能只关掉上划开评论：整页任何一层还接触摸，用户紧接着划列表的那一下就没反应。
 * 布局下一帧才挪开，这一帧里碰到播放页的手指在最外层吞掉。
 */
internal fun Modifier.playerExitGhost(nav: Nav, motion: PlayerMotion): Modifier = this
    .drawWithContent {
        val x = motion.aside
        if (x == 0) drawContent() else translate(left = -x.toFloat()) { this@drawWithContent.drawContent() }
    }
    .layout { m, cs ->
        val pl = m.measure(cs)
        layout(pl.width, pl.height) {
            val x = if (nav.player) 0 else ASIDE
            motion.aside = x
            pl.place(x, 0)
        }
    }
    .pointerInput(nav) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (!nav.player) ev.changes.forEach { it.consume() }
            }
        }
    }
