package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 像素块过渡：新页面按 4×4 有序抖动的次序一块一块换掉旧页面，从上往下扫，正在换的那几块亮一下主题色。
 * 新旧两层用同一张方块遮罩（一层留、一层挖），每一块在任一时刻只属于其中一层，底色透明的页面也不会叠字。
 */
object PixelFx {
    /** 比切页时长稍长一点：前三分之一扫完页面上半截，内容出现得并不晚 */
    val ms: Int get() = (Motion.pageMs * 1.15f).roundToInt()
    fun spec(): FiniteAnimationSpec<Float> = tween(ms, easing = LinearEasing)
    /** 旧的一层原样留到换完再撤 */
    fun <T> hold(): FiniteAnimationSpec<T> = snap(ms)
}

/** 要不要用像素块过渡。软件渲染的窗口多一层整页合成会掉帧，系统开了减少动态效果、装了动效插件时也都退回原来的过渡 */
@Composable internal fun pixelFxOn(): Boolean = MotionEffects.pixelOn && !LocalSoftwareRendering.current

/** 4×4 Bayer 矩阵：相邻的块隔得最开，看着是均匀地冒出来 */
private val BAYER4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
private const val STEPS = 24
/** 换块次序里「从上往下扫」占多少，剩下的是抖动 */
private const val SWEEP = .6f
/** 亮着主题色的那一段有多宽 */
private const val FRONT = .06f

/** 每一块什么时候换（0..1），行优先 */
internal fun pixelOrder(cols: Int, rows: Int): FloatArray = FloatArray(cols * rows) { i ->
    val x = i % cols; val y = i / cols
    SWEEP * y / rows + (1f - SWEEP) * (BAYER4[(y % 4) * 4 + x % 4] + .5f) / 16f
}

/** 进度 → 次序在这之前的块都换好了；开头快、收尾慢 */
internal fun pixelEdge(p: Float): Float = (1f - (1f - p.coerceIn(0f, 1f)).pow(1.5f)) * (1f + FRONT)

/** 一层遮罩：尺寸不变时每一档只生成一次小图（一块一个像素），画的时候再放大，全程不重组也不重新测量 */
internal class PixelPlate(private val maxBlock: Dp = 22.dp) {
    private var cols = 0; private var rows = 0
    private var order = FloatArray(0)
    private var step = -1
    private var mask: ImageBitmap? = null
    private var front: ImageBitmap? = null

    private fun prepare(c: Int, r: Int, s: Int) {
        if (c != cols || r != rows) { cols = c; rows = r; order = pixelOrder(c, r); step = -1 }
        if (s == step) return
        step = s
        val e = pixelEdge(s / STEPS.toFloat())
        mask = Plat.impl.fromPixels(IntArray(c * r) { if (order[it] < e) -1 else 0 }, c, r)
        front = Plat.impl.fromPixels(IntArray(c * r) { if (order[it] < e && order[it] >= e - FRONT) -1 else 0 }, c, r)
    }

    fun draw(scope: ContentDrawScope, p: Float, entering: Boolean, accent: Color) = with(scope) {
        if (p >= 1f) { if (entering) drawContent(); return@with }
        if (size.width < 1f || size.height < 1f) return@with
        drawContent()
        val block = blockPx(size, density, maxBlock)
        val c = ceil(size.width / block).toInt(); val r = ceil(size.height / block).toInt()
        prepare(c, r, (p * STEPS).toInt())
        val dst = IntSize(c * block, r * block)
        drawImage(mask!!, dstOffset = IntOffset.Zero, dstSize = dst, blendMode = if (entering) BlendMode.DstIn else BlendMode.DstOut, filterQuality = FilterQuality.None)
        if (entering && accent.alpha > 0f) {
            drawImage(front!!, dstOffset = IntOffset.Zero, dstSize = dst, colorFilter = ColorFilter.tint(accent), filterQuality = FilterQuality.None)
        }
    }
}

/** 一块多大：短边切成 34 份左右（参考效果里是 28 份），再夹在 10dp 和 [max] 之间，取整像素免得边缘发虚 */
internal fun blockPx(size: Size, density: Float, max: Dp): Int =
    (min(size.width, size.height) / 34f).coerceIn(10f * density, max.value * density).roundToInt().coerceAtLeast(1)

/**
 * 按 [progress] 显出（[entering]）或挖掉这一层。进度到 1 就不再开离屏图层，平时没有额外开销。
 * 两个参数都只在绘制时读。
 */
@Composable internal fun Modifier.pixelMask(progress: () -> Float, entering: () -> Boolean = { true }, maxBlock: Dp = 22.dp): Modifier {
    val plate = remember(maxBlock) { PixelPlate(maxBlock) }
    val accent = c.p
    return graphicsLayer { compositingStrategy = if (progress() < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithContent { plate.draw(this, progress(), entering(), accent) }
}

/** 一次切页。每次换目标都是新的一个，从 0 开始；没启用时直接是 1 */
@Stable internal class PixelTurn(on: Boolean) {
    val p = Animatable(if (on) 0f else 1f)
    /** 这一次用不用像素块（切完了也不变） */
    val used = on
    val running: Boolean get() = p.value < 1f
}

/** 目标 [key] 一变就开始一次新的切页；[plain] 返回 true 的那次不用像素块 */
@Composable internal fun rememberPixelTurn(key: Any?, plain: (Any?, Any?) -> Boolean = { _, _ -> false }): PixelTurn {
    val on = pixelFxOn()
    val seen = remember { arrayOf<Any?>(null, false) }
    val turn = remember(key) {
        val t = PixelTurn(on && seen[1] == true && !plain(seen[0], key))
        seen[0] = key; seen[1] = true
        t
    }
    LaunchedEffect(turn) { if (turn.running) turn.p.animateTo(1f, PixelFx.spec()) }
    return turn
}

/** 参加切页的一层：[entering] 为 true 时逐块显出，否则逐块让出来，切完也不再画（外面晚一帧撤掉时不会闪回来） */
@Composable internal fun Modifier.pixelLayer(turn: PixelTurn, entering: () -> Boolean): Modifier =
    if (!turn.used) this else pixelMask({ turn.p.value }, entering)

/** 换了 [key] 就重新逐块显出一次（更新页状态卡、弹窗这类小块内容）；[first] 为 false 时头一次直接显示 */
@Composable internal fun Modifier.pixelIn(key: Any?, first: Boolean = true): Modifier {
    val on = pixelFxOn()
    val seen = remember { booleanArrayOf(first) }
    val p = remember(key) { Animatable(if (on && seen[0]) 0f else 1f).also { seen[0] = true } }
    LaunchedEffect(p) { if (p.value < 1f) p.animateTo(1f, PixelFx.spec()) }
    return if (on) pixelMask({ p.value }, maxBlock = 10.dp) else this
}
