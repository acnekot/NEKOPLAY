package cc.catsuki.nekoplay

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** 一个弹簧：阻尼比（1 = 不回弹）和刚度 */
internal class LyricSpring(val damping: Float, val stiffness: Float) {
    /** 同一个弹簧给亮度、放大、指示条用；关了动效时直接到位 */
    fun spec(): FiniteAnimationSpec<Float> = lyricSpec(spring(damping, stiffness))
}

/**
 * 歌词换行滚动（手机歌词页的几种样式共用）：每句一个弹簧，整页一个帧循环推着走。
 * - 换句时只换目标，正在滚的行带着当前速度直接转向；以前是把动画掐掉重开，
 *   新动画第一帧原地不动、速度归零，快歌连着换句或行高变化时会顿一下
 * - 波浪错开从当前句往下数：当前句和上面的行一换句就动，下面的行一拍一拍跟上
 * - 错开的等待按帧计时，和滚动同一个时钟
 */
internal class LyricScroll(private val n: Int, private val scope: CoroutineScope) {
    private val pos = FloatArray(n)
    private val vel = FloatArray(n)
    private val dst = FloatArray(n)
    private val wait = FloatArray(n)
    private val zeta = FloatArray(n) { 1f }
    private val omega = FloatArray(n) { 12f }
    private val live = BooleanArray(n)
    private val shown = List(n) { mutableFloatStateOf(0f) }
    private var loop: Job? = null

    /** 第 [i] 句现在的偏移（在 graphicsLayer / 绘制里读，只触发重绘） */
    operator fun get(i: Int): Float = shown[i].floatValue

    /** 第 [i] 句要去的偏移 */
    fun target(i: Int): Float = dst[i]

    /** 直接到位（刚打开、离屏、关了动效、手动拖动并进来） */
    fun snap(i: Int, v: Float) {
        pos[i] = v; dst[i] = v; vel[i] = 0f; wait[i] = 0f; live[i] = false
        shown[i].floatValue = v
    }

    /**
     * 换句前调整起点。[top] 是当前句在歌词列里的位置（不含滚动），[far] 是一下跳过了好几句。
     * - 往回跳、当前句此刻还在歌词列上沿外面：照常从上面滑下来时，它的上半截一路都在边外，看着就是被切掉一截。
     *   改成整页从落点下面一小段滑上来
     * - 跨屏跳转只在落点附近滑入，避免弹簧跨过一长段未排版的歌词时画面空白
     */
    fun prepareSeek(current: Int, target: Float, viewport: Float, top: Float, far: Boolean) {
        val c = current.coerceIn(pos.indices)
        val delta = pos[c] - target
        if (delta < -.5f && top + pos[c] < 0f) {
            val start = target + minOf(-delta, viewport * .12f)
            for (i in pos.indices) snap(i, start)
            return
        }
        if (!far || abs(delta) <= viewport * .7f) return
        val start = target + delta.coerceIn(-viewport * .2f, viewport * .2f)
        for (i in pos.indices) snap(i, start)
    }

    /** 滚到 [target]：在动的行带着现在的速度转向，静止的行先等 [waitMs] 再起步 */
    fun go(i: Int, target: Float, s: LyricSpring, waitMs: Long) {
        if (dst[i] == target && (live[i] || pos[i] == target)) return
        val waiting = live[i] && wait[i] > 0f
        val moving = live[i] && !waiting
        dst[i] = target
        zeta[i] = s.damping.coerceIn(.05f, 1f); omega[i] = sqrt(s.stiffness.coerceAtLeast(1f))
        // 还在等错开时又换了句：不再重新排队，直接起步，免得下面的行被一再推后
        wait[i] = if (moving || waiting) 0f else waitMs / 1000f
        if (!moving) vel[i] = 0f
        live[i] = true
        if (loop?.isActive != true) loop = scope.launch { run() }
    }

    private suspend fun run() {
        var last = -1L
        while (true) {
            val now = withFrameNanos { it }
            val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
            // 刚起步的第一帧按 1/60 秒算，换句后的下一帧就开始动
            var dt = if (last < 0) 1f / 60f else ((now - last) / 1e9f).coerceIn(0f, .05f)
            last = now
            if (scale > 0f) dt /= scale
            var busy = false
            for (i in 0 until n) {
                if (!live[i]) continue
                if (scale <= 0f) { snap(i, dst[i]); continue }
                var step = dt
                if (wait[i] > 0f) {
                    wait[i] -= dt
                    if (wait[i] > 0f) { busy = true; continue }
                    step = -wait[i]; wait[i] = 0f
                }
                advance(i, step)
                if (live[i]) busy = true
            }
            if (!busy) return
        }
    }

    /** 阻尼弹簧的解析解走 [t] 秒：帧间隔不均匀也稳定 */
    private fun advance(i: Int, t: Float) {
        val x0 = pos[i] - dst[i]; val v0 = vel[i]
        val z = zeta[i]; val w = omega[i]
        val x: Float; val v: Float
        if (z >= .999f) {
            val e = exp(-w * t); val b = v0 + w * x0
            x = e * (x0 + b * t); v = e * (v0 - w * b * t)
        } else {
            val wd = w * sqrt(1f - z * z); val e = exp(-z * w * t)
            val b = (v0 + z * w * x0) / wd; val c = cos(wd * t); val s = sin(wd * t)
            x = e * (x0 * c + b * s); v = e * ((b * wd - z * w * x0) * c - (z * w * b + x0 * wd) * s)
        }
        if (abs(x) < .4f && abs(v) < 6f) { snap(i, dst[i]); return }
        pos[i] = dst[i] + x; vel[i] = v
        shown[i].floatValue = pos[i]
    }
}

/** 现在要不要直接到位：设置里关了动效，或者系统把动画时长调成 0 */
internal suspend fun lyricInstant(): Boolean =
    AnimStyle.off || (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) == 0f

/** 关了动效时直接到位，否则用给的动画 */
internal fun <T> lyricSpec(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (AnimStyle.off) snap() else spec

/**
 * 平滑跟进 / 居中经典（不错开的样式）的滚动：用不回弹的弹簧代替原来的慢起步曲线。
 * 原来的 cubic-bezier(0.4, 0, 0.12, 1) 前 100ms 只走了一成，换句时当前句先亮起来、文字却停着不动，看着发钝；
 * 弹簧一换句就起步，大约在设置的滚动时长六成时走完九成五，再慢慢停稳；中途换目标也接着当前速度走。
 */
internal fun lyricGlide(scrollMs: Int): LyricSpring {
    val sec = (scrollMs / Anim.f).coerceIn(120f, 1500f) * .62f / 1000f
    val w = 4.74f / sec
    return LyricSpring(1f, w * w)
}

/** 大字流动换句的弹簧（错开波浪时软一点，跳句时紧一点） */
internal fun lyricWave(wave: Boolean = true) = if (wave) LyricSpring(.86f, Anim.stiff(140f)) else LyricSpring(.9f, Anim.stiff(160f))

/** 当前句放大、指示条挪动用的节奏：和这一行的滚动同一个弹簧 */
internal fun lyricLineSpring(staggerMs: Int, scrollMs: Int): LyricSpring =
    if (staggerMs <= 0) lyricGlide(scrollMs) else lyricWave()
