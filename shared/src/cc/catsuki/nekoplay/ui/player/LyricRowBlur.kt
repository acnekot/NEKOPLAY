package cc.catsuki.nekoplay

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.first

internal val LocalSoftwareRendering = staticCompositionLocalOf { false }

// 按下时缩放和回弹发生在模糊层内。跟随整行的生命周期，避免切换主题或高亮时漏掉松手。
internal class LyricPress : MutableInteractionSource by MutableInteractionSource() {
    var touched by mutableStateOf(false)
}

@Composable internal fun rememberLyricPress(): LyricPress {
    val taps = remember { LyricPress() }
    if (LocalSoftwareRendering.current && Screen.wide) LaunchedEffect(taps) {
        taps.interactions.first { it is PressInteraction.Press }
        taps.touched = true
    }
    return taps
}

/** 宽屏软件渲染时，文字没变的行复用模糊结果，换句滚动时也一样：高窗口有几十行，每帧重新模糊会掉帧。行位移和亮度仍由外层实时绘制。 */
@Composable internal fun lyricRowBlur(
    radius: Dp, line: LyricLine, showTr: Boolean, centered: Boolean, bar: Boolean, gap: Dp,
    scale: State<Float>, target: Float, taps: LyricPress, restingY: () -> Float?,
): Modifier {
    val blur = Modifier.blur(radius)
    if (!LocalSoftwareRendering.current || !Screen.wide || UiPref.lowMem || line.text.isEmpty()) return blur
    val p = c
    val live = remember(
        line.text, if (showTr) line.tr else null, centered, bar, gap, radius,
        LyricPref.activeScale, LyricPref.size, LyricPref.trSize, Typo.family, p.k, p.s,
    ) { mutableStateOf(true) }
    // 换色或换字后等子图层完成更新再取像素。
    LaunchedEffect(live) { withFrameNanos { live.value = false } }
    // 停稳后保留停靠在半像素等位置时的采样原点，和实时模糊一致；滚动途中固定用整像素原点，不逐帧重做。
    val resting = rememberUpdatedState(restingY)
    val phase = remember { derivedStateOf { resting.value()?.let { it - kotlin.math.floor(it) } ?: 0f } }
    return Modifier.drawWithCache {
        if (taps.touched || live.value || scale.value != target || size.isEmpty()) return@drawWithCache onDrawWithContent { drawContent() }
        val dy = phase.value
        val height = size.height.toInt() + if (dy == 0f) 0 else 1
        var saved: ImageBitmap? = null
        var ink = IntRange.EMPTY
        onDrawWithContent {
            val pixels = saved ?: ImageBitmap(size.width.toInt(), height).also { buffer ->
                draw(this, layoutDirection, Canvas(buffer), size) { translate(0f, dy) { this@onDrawWithContent.drawContent() } }
                saved = buffer
                ink = inkColumns(buffer)
            }
            // 整行宽的图大半是空白，软件渲染逐像素贴很慢，只贴有字的那几列
            if (!ink.isEmpty()) {
                val part = IntSize(ink.last - ink.first + 1, height)
                translate(ink.first.toFloat(), -dy) { drawImage(pixels, IntOffset(ink.first, 0), part, dstSize = part) }
            }
        }
    }.then(blur)
}

/** 有内容的列（左右各留一列给亚像素位移时的插值） */
private fun inkColumns(img: ImageBitmap): IntRange {
    val px = IntArray(img.width * img.height)
    img.readPixels(px)
    val filled = { x: Int -> (x until px.size step img.width).any { px[it] ushr 24 != 0 } }
    val left = (0 until img.width).firstOrNull(filled) ?: return IntRange.EMPTY
    val right = (img.width - 1 downTo left).first(filled)
    return (left - 1).coerceAtLeast(0)..(right + 1).coerceAtMost(img.width - 1)
}

/**
 * 给整行的半透明图层在上面多留 [room] 的空间，这一行在列表里占的高度和位置不变。
 * 半透明图层按自己的大小裁剪：当前句放大时字往上长出行框，亮度还没到 1 的那几帧上沿会被切掉，到 1 时又一下冒出来。
 * 用法：`.lyricHeadroom(room).graphicsLayer { alpha = … }.padding(top = room)`
 */
internal fun Modifier.lyricHeadroom(room: Dp): Modifier = this.layout { m, c ->
    val r = room.roundToPx()
    val pl = m.measure(c)
    layout(pl.width, (pl.height - r).coerceAtLeast(0)) { pl.place(0, -r) }
}
