package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** 正在放的歌的副歌位置（0..1）；开关关着就是空的，一个请求都不发 */
@Composable internal fun rememberChorusMarks(durMs: Long): List<Pair<Float, Float>> {
    if (!Labs.on(Chorus.LAB)) return emptyList()
    val id = remember { Now.state.map { it.current?.id }.distinctUntilChanged() }.collectAsState(Now.state.value.current?.id).value ?: return emptyList()
    var spans by remember(id) { mutableStateOf(Chorus.peek(id)) }
    LaunchedEffect(id) {
        try { spans = Chorus.of(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* 取不到就不画 */ }
    }
    return remember(spans, durMs) { Chorus.marks(spans, durMs) }
}

/** 副歌那一段的底色，画在已播放的线下面 */
internal fun DrawScope.chorusTint(marks: List<Pair<Float, Float>>, color: Color, y: Float, h: Float) = marks.forEach { (a, b) ->
    drawRect(color.copy(alpha = color.alpha * .4f), Offset(size.width * a, y - h / 2f), Size(size.width * (b - a), h))
}

/** 副歌起止各一道竖线，比进度线高一点，播过去之后也看得到 */
internal fun DrawScope.chorusTicks(marks: List<Pair<Float, Float>>, color: Color, y: Float, h: Float) {
    val w = 2.dp.toPx(); val tall = h + 6.dp.toPx()
    marks.forEach { (a, b) ->
        for (f in if (b > a) listOf(a, b) else listOf(a)) drawRect(color, Offset((size.width * f - w / 2f).coerceIn(0f, (size.width - w).coerceAtLeast(0f)), y - tall / 2f), Size(w, tall))
    }
}
