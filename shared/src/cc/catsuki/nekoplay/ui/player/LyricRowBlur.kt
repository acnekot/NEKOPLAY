package cc.catsuki.nekoplay

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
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

/** 宽屏上，只有静止的歌词文字可以复用模糊结果。行位移和亮度仍由外层实时绘制。 */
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
    return Modifier.drawWithCache {
        if (taps.touched || live.value || scale.value != target || size.isEmpty()) return@drawWithCache onDrawWithContent { drawContent() }
        val y = restingY() ?: return@drawWithCache onDrawWithContent { drawContent() }
        // 保留停靠在半像素等位置时的采样原点，和实时模糊一致。
        val phase = y - kotlin.math.floor(y)
        val height = size.height.toInt() + if (phase == 0f) 0 else 1
        var saved: ImageBitmap? = null
        onDrawWithContent {
            val pixels = saved ?: ImageBitmap(size.width.toInt(), height).also { buffer ->
                draw(this, layoutDirection, Canvas(buffer), size) { translate(0f, phase) { this@onDrawWithContent.drawContent() } }
                saved = buffer
            }
            drawImage(pixels, Offset(0f, -phase))
        }
    }.then(blur)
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
