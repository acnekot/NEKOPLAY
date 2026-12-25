package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** 更新页状态卡的底色浓度 */
internal const val PRINT_CARD = .06f
private const val REVEAL_MS = 1500
private const val REVEAL_STEPS = 45

/** 更新页状态卡的实际底色（不透明），头图的边缘消失进它 */
@Composable internal fun printCard(): Color = c.k.copy(alpha = PRINT_CARD).compositeOver(c.page)

/** 一个版本的格子颜色；认不出提交号时是一块灰格子，不编一张假的 */
@Composable private fun printCells(commit: String?, paper: Color): Pair<IntArray, Boolean> {
    val ink = c.k
    return remember(commit, ink, paper) {
        VersionPrint.cells(commit)?.let { it to true }
            ?: (IntArray(VersionPrint.SIZE * VersionPrint.SIZE) { i ->
                val th = PixelFade.threshold(i % VersionPrint.SIZE, i / VersionPrint.SIZE)
                ink.copy(alpha = .05f + .12f * (th % .4f) / .4f).compositeOver(paper).toArgb()
            } to false)
    }
}

/**
 * 一个版本的指纹热力图（见 [VersionPrint]）：先是黑白抖动点，再逐阶变细、上色，只放一次。
 * 颜色固定，不跟着主题变，这样在哪都认得出是同一版；黑白阶段用主题的墨色和卡片底色。
 */
@Composable fun VersionPrintView(commit: String?, size: Dp, modifier: Modifier = Modifier) {
    val pal = c
    val what = tr("版本指纹")
    val paper = printCard()
    val (cells, known) = printCells(commit, paper)
    val t = remember(cells) { Animatable(if (known && !AnimStyle.off) 0f else 1f) }
    LaunchedEffect(t) { if (t.value < 1f) t.animateTo(1f, tween((REVEAL_MS / Anim.f).toInt(), easing = LinearEasing)) }
    val ink = pal.k.compositeOver(pal.page)
    val done = remember(cells) { Plat.impl.fromPixels(cells, VersionPrint.SIZE, VersionPrint.SIZE) }
    val reel = remember(cells, ink, paper) { PrintReel(cells, VersionPrint.tones(cells), ink.toArgb(), paper.toArgb()) }
    Box(modifier.size(size).semantics { contentDescription = what }.drawBehind { squares(if (t.value >= 1f) done else reel.at(t.value), this.size.height) })
}

/** 放大当头图的热力图：宽度铺满，高度不够时下面的行裁掉；[edges] 那几条边用像素点消失进 [paper] */
@Composable internal fun VersionPrintArt(commit: String?, edges: PixelFade.Edges, paper: Color, modifier: Modifier) {
    val what = tr("版本指纹")
    val (cells, _) = printCells(commit, paper)
    val img = remember(cells) { Plat.impl.fromPixels(cells, VersionPrint.SIZE, VersionPrint.SIZE) }
    val n = VersionPrint.SIZE
    Box(modifier.semantics { contentDescription = what }.drawBehind {
        drawContext.canvas.save(); drawContext.canvas.clipRect(0f, 0f, size.width, size.height)
        squares(img, size.width)
        drawContext.canvas.restore()
    }.pixelPlate(edges, paper, cells) { u, v, w, h, _ -> cells[(v * h / w * n).toInt().coerceIn(0, n - 1) * n + (u * n).toInt().coerceIn(0, n - 1)] })
}

/** 显现过程的画面：按档生成，同一档重画时不再算 */
private class PrintReel(private val cells: IntArray, private val tones: FloatArray, private val ink: Int, private val paper: Int) {
    private var step = -1
    private var img: ImageBitmap? = null
    fun at(t: Float): ImageBitmap {
        val s = (t * REVEAL_STEPS).toInt()
        img?.let { if (s == step) return it }
        step = s
        return Plat.impl.fromPixels(VersionPrint.frame(cells, tones, ink, paper, s / REVEAL_STEPS.toFloat()), VersionPrint.DOTS, VersionPrint.DOTS).also { img = it }
    }
}

private fun DrawScope.squares(img: ImageBitmap, h: Float) =
    drawImage(img, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.None)
