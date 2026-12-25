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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import kotlinx.coroutines.delay

/** 版本热力图底下的卡片底色，和更新页状态卡一致 */
internal const val PRINT_CARD = .06f
private const val REVEAL_MS = 1500
private const val REVEAL_STEPS = 45

/**
 * 一个版本的指纹热力图（见 [VersionPrint]）：先是黑白抖动点，再逐阶变细、上色，只放一次。
 * 颜色固定，不跟着主题变，这样在哪都认得出是同一版；黑白阶段用主题的墨色和卡片底色。
 * 认不出提交号时画一块同样大小的灰格子占位，不编一张假的。
 */
@Composable fun VersionPrintView(commit: String?, size: Dp, modifier: Modifier = Modifier) {
    val pal = c
    val what = tr("版本指纹")
    val key = VersionPrint.key(commit)
    val box = modifier.size(size).semantics { contentDescription = what }
    if (key == null) { Box(box.drawBehind { blankPrint(pal.k) }); return }
    val cells = remember(key) { VersionPrint.cells(key)!! }
    val tones = remember(key) { VersionPrint.tones(cells) }
    val live = MotionEffects.pixelPage && !AnimStyle.off && !Plat.impl.reduceMotion
    val t = remember(key) { Animatable(if (live) 0f else 1f) }
    LaunchedEffect(t) {
        if (t.value >= 1f) return@LaunchedEffect
        // 等整页的方块扫过来再开始
        delay(PixelFx.ms / 3L)
        t.animateTo(1f, tween((REVEAL_MS / Anim.f).toInt(), easing = LinearEasing))
    }
    val ink = pal.k.compositeOver(pal.page)
    val paper = pal.k.copy(alpha = PRINT_CARD).compositeOver(pal.page)
    val done = remember(key) { Plat.impl.fromPixels(cells, VersionPrint.SIZE, VersionPrint.SIZE) }
    val reel = remember(key, ink, paper) { PrintReel(cells, tones, ink.toArgb(), paper.toArgb()) }
    Box(box.drawBehind { squares(if (t.value >= 1f) done else reel.at(t.value)) })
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

private fun DrawScope.squares(img: ImageBitmap) =
    drawImage(img, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)

private fun DrawScope.blankPrint(ink: Color) {
    val n = VersionPrint.SIZE
    val s = size.width / n
    val order = pixelOrder(4, 4)
    for (y in 0 until n) for (x in 0 until n) {
        drawRect(ink, Offset(x * s, y * s), Size(s, s), alpha = .05f + .12f * (order[(y % 4) * 4 + x % 4] % .4f) / .4f)
    }
}
