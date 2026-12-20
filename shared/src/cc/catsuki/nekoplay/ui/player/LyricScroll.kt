package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/**
 * 歌词换行滚动（手机歌词页的几种样式共用）：每句一个位置动画，换句时
 * - 正在滚的行接着当前速度转向新位置，不会先停下再从零起步（快歌连着换句、行高变化时以前会顿一下）
 * - 波浪错开从当前句开始往下算，当前句和上面的行立刻动，下面的行依次跟上（以前当前句要等两拍才起步）
 * - 动画放在长寿命的协程作用域里，换句重算目标时不会把还在等错开的行冻住
 */
internal class LyricScroll(n: Int, private val scope: CoroutineScope) {
    val offs: List<Animatable<Float, AnimationVector1D>> = List(n) { Animatable(0f) }
    private val jobs = arrayOfNulls<Job>(n)

    /** 直接到位（刚打开、离屏、关了动效） */
    suspend fun snap(i: Int, target: Float) {
        jobs[i]?.cancel(); jobs[i] = null
        val a = offs[i]
        if (a.isRunning || a.value != target) a.snapTo(target)
    }

    /** 滚到 [target]：在动的行带着现在的速度转向，静止的行先等 [waitMs] 再起步 */
    fun go(i: Int, target: Float, spec: AnimationSpec<Float>, waitMs: Long) {
        val a = offs[i]
        val pending = jobs[i]?.isActive == true
        if (a.targetValue == target && (pending || a.value == target)) return
        val moving = a.isRunning
        val v = if (moving) a.velocity else 0f
        jobs[i]?.cancel()
        jobs[i] = scope.launch {
            // 还在等错开时又换了句：不再重新排队，直接起步，免得下面的行被一再推后
            if (!moving && !pending && waitMs > 0) frameWait(waitMs)
            a.animateTo(target, spec, initialVelocity = v)
        }
    }
}

/** 按帧等（和动画用同一个时钟，错开的节奏不会因为主线程忙而跟动画对不上） */
private suspend fun frameWait(ms: Long) {
    val start = withFrameNanos { it }
    while (true) if (withFrameNanos { it } - start >= ms * 1_000_000L) return
}

/** 现在要不要直接到位：设置里关了动效，或者系统把动画时长调成 0 */
internal suspend fun lyricInstant(): Boolean =
    AnimStyle.off || (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) == 0f

/** 关了动效时直接到位，否则用给的弹簧 */
internal fun <T> lyricSpec(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (AnimStyle.off) snap() else spec

/**
 * 平滑跟进 / 居中经典（不错开的样式）的滚动：用不回弹的弹簧代替原来的慢起步曲线。
 * 原来的 cubic-bezier(0.4, 0, 0.12, 1) 前 100ms 只走了一成，换句时当前句先亮起来、文字却停着不动，看着发钝；
 * 弹簧一换句就起步，大约在设置的滚动时长六成时走完九成五，再慢慢停稳；中途换目标也接着当前速度走。
 */
internal fun lyricGlide(scrollMs: Int): FiniteAnimationSpec<Float> {
    val sec = (scrollMs / Anim.f).coerceIn(120f, 1500f) * .62f / 1000f
    val w = 4.74f / sec
    return lyricSpec(spring<Float>(1f, w * w))
}

/** 当前句放大、指示条挪动用的节奏：和这一行的滚动同一个弹簧 */
internal fun lyricLineSpec(staggerMs: Int, scrollMs: Int): FiniteAnimationSpec<Float> =
    if (staggerMs <= 0) lyricGlide(scrollMs) else lyricSpec(spring<Float>(.86f, Anim.stiff(140f)))
