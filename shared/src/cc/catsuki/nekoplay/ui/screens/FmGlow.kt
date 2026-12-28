package cc.catsuki.nekoplay

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import kotlin.math.ceil

// 私人 FM 页的背景光晕

internal const val FM_GLOW_IN = .16f
private const val FM_GLOW_END = .8f

/**
 * 光晕的纵向渐变：最顶上（紧贴返回栏）完全透明，往下 [FM_GLOW_IN] 内慢慢浓起来，不在返回栏下沿切出一条硬边；
 * 过了峰值再一路淡到 [FM_GLOW_END]。两段都用 smoothstep 曲线、多取几个点，免得线性渐变的拐点看得出色带。
 */
internal fun fmGlowStops(peak: Float, n: Int = 14): Array<Pair<Float, Float>> {
    fun smooth(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    val out = ArrayList<Pair<Float, Float>>()
    for (k in 0..4) { val y = FM_GLOW_IN * k / 4; out += y to peak * smooth(y / FM_GLOW_IN) }
    for (k in 1..n) {
        val y = FM_GLOW_IN + (FM_GLOW_END - FM_GLOW_IN) * k / n
        out += y to peak * (1f - smooth((y - FM_GLOW_IN) / (FM_GLOW_END - FM_GLOW_IN)))
    }
    return out.toTypedArray()
}

/**
 * 画光晕。电脑上红点每闪一下整个窗口都要重画，而铺满一屏的多段渐变没有显卡帮忙时一次要几十毫秒；
 * 渐变每一行颜色都一样，所以先算出一像素宽的一条（[strip]），重画时横着铺开，画出来和直接画渐变一样。颜色或窗口大小变了才重算
 */
internal fun Modifier.fmGlowBack(color: Color, peak: Float, strip: Boolean = Plat.isDesktop): Modifier = drawWithCache {
    val grad = Brush.verticalGradient(*fmGlowStops(peak).map { (y, a) -> y to color.copy(alpha = a) }.toTypedArray(), endY = size.height)
    // 再往下全透明，不用画
    val h = ceil(size.height * FM_GLOW_END)
    if (!strip || h < 1f) return@drawWithCache onDrawBehind { drawRect(grad) }
    val img = ImageBitmap(1, h.toInt())
    Canvas(img).drawRect(Rect(0f, 0f, 1f, h), Paint().also { grad.applyTo(size, it, 1f) })
    val tiled = ShaderBrush(ImageShader(img, TileMode.Repeated, TileMode.Clamp))
    onDrawBehind { drawRect(tiled, size = Size(size.width, h)) }
}
