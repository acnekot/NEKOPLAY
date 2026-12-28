package cc.catsuki.nekoplay

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.ceil

/** 最多存这么多像素（16 MB 一张），再大的窗口照旧直接画 */
private const val MAX_PX = 4_194_304L

/**
 * 垫在内容下面的大块底色。电脑版没用上显卡时（[soft]，见 [LocalSoftwareRendering]），界面里动一个小点也要整窗重画，
 * 而铺满一屏的渐变一次要算十几到几十毫秒；所以先画成一张图，重画时直接贴，大小或颜色变了才重画这张图。有显卡时照旧直接画
 */
internal fun Modifier.paintOnce(soft: Boolean, build: CacheDrawScope.() -> DrawScope.() -> Unit): Modifier = drawWithCache {
    val paint = build()
    val w = ceil(size.width).toInt(); val h = ceil(size.height).toInt()
    if (!soft || w < 1 || h < 1 || w.toLong() * h > MAX_PX) return@drawWithCache onDrawBehind(paint)
    val img = ImageBitmap(w, h)
    CanvasDrawScope().draw(this, layoutDirection, Canvas(img), size, paint)
    onDrawBehind { drawImage(img, filterQuality = FilterQuality.None) }
}
