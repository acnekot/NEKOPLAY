package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

// 播放进度线怎么往前走。电脑和 iOS 上界面里有一处在动，整个窗口就要重画一遍；
// 进度线一秒只走几个像素，每帧都补间等于白画，播放时能占满一个核。所以走满一个像素才动一下。

/** 一段位移里两步隔得比这还近，就交给补间一帧一帧走 */
private const val MIN_STEP_MS = 32

/** 进度线画在 [at]、播放到 [target]（都是 0..1）时该画到哪：没走满一个像素就原地不动，动就停在整像素上。[px] 是线长，还没排版时是 0 */
internal fun nextLine(at: Float, target: Float, px: Int): Float = when {
    px <= 0 || target <= 0f || target >= 1f -> target
    // 退回一个像素以内也不动：投放设备报的进度会前后抖
    (target - at) * px in -1f..<1f -> at
    else -> floor(target * px) / px
}

/** 在 [ms] 毫秒里把线走到 [to]：像素少就一格一格走，每格重画一次；一次走得多（短歌、宽屏、小幅跳转）才逐帧补间。[stop] 为真时停手 */
internal suspend fun Animatable<Float, AnimationVector1D>.walkLine(to: Float, px: Int, ms: Int, stop: () -> Boolean) {
    val from = value
    val steps = (abs(to - from) * px).roundToInt()
    if (steps > ms / MIN_STEP_MS) { animateTo(to, tween(ms, easing = LinearEasing)); return }
    for (k in 1..steps) {
        if (k > 1) delay((ms / steps).toLong())
        if (stop()) return
        snapTo(if (k == steps) to else from + (to - from) * k / steps)
    }
    if (steps == 0) snapTo(to)
}

/** 迷你条上的细进度线、圆环：只在绘制时用 [at] 读，走满一个像素才重画 */
internal class PlayLine(private val dur: Long) {
    private var px = 0
    private val frac = mutableFloatStateOf(of(Now.position.value))
    private fun of(ms: Long) = (ms.toFloat() / dur).coerceIn(0f, 1f)
    fun move(ms: Long) { frac.floatValue = nextLine(frac.floatValue, of(ms), px) }

    /** [px]：这条线有多长 */
    fun at(px: Float): Float { this.px = px.toInt(); return frac.floatValue }
}

@Composable internal fun rememberPlayLine(durMs: Long): PlayLine {
    val line = remember(durMs) { PlayLine(durMs.coerceAtLeast(1L)) }
    LaunchedEffect(line) { Now.position.collect { line.move(it) } }
    return line
}
