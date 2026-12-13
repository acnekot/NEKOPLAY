package cc.catsuki.nekoplay

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** 逐字柔和扫光 + 轻微上浮：逐字隔离作用域，每帧仅更新正在唱的那 1 个字，整行 0 重复布局 */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AmllWordLine(line: LyricLine, offset: Long, centered: Boolean) {
    val p = c
    val words = line.words ?: return
    val playing by remember { Now.state.map { it.playing }.distinctUntilChanged() }.collectAsState(Now.state.value.playing)
    val active = playing && LocalLyricsActive.current
    val nowState = remember(line.t) { mutableLongStateOf(Now.position.value + offset) }
    LaunchedEffect(line.t, active, offset) {
        nowState.longValue = Now.position.value + offset
        if (active) runLyricClock(nowState, offset, UiPref.lowMem)
    }
    val liftPx = with(LocalDensity.current) { (LyricPref.size * 0.065f).dp.toPx() }
    val dim = remember(p.k) { p.k.copy(alpha = 0.30f) }
    val baseSt = remember(LyricPref.size, Typo.family) {
        TextStyle(fontSize = LyricPref.size.sp, fontWeight = FontWeight(800), fontFamily = Typo.family, lineHeight = (LyricPref.size * 1.32f).sp)
    }
    val dimSt = remember(baseSt, dim) { baseSt.copy(color = dim) }
    val litSt = remember(baseSt, p.k) { baseSt.copy(color = p.k, shadow = Shadow(p.k.copy(alpha = 0.24f), Offset.Zero, 10f)) }
    FlowRow(horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start) {
        words.forEach { w ->
            AmllWordToken(w, nowState, baseSt, dimSt, litSt, p.k, dim, liftPx)
        }
    }
}

@Composable private fun AmllWordToken(
    w: Word,
    nowState: LongState,
    baseSt: TextStyle,
    dimSt: TextStyle,
    litSt: TextStyle,
    litColor: Color,
    dimColor: Color,
    liftPx: Float,
) {
    val dur = w.d.coerceAtLeast(120L)
    val phase by remember(w) {
        derivedStateOf {
            val t = nowState.longValue
            when {
                t <= w.t -> 0
                t >= w.t + dur -> 2
                else -> 1
            }
        }
    }
    when (phase) {
        0 -> BasicText(w.s, style = dimSt, maxLines = 1)
        2 -> Box(Modifier.graphicsLayer { translationY = -liftPx }) { BasicText(w.s, style = litSt, maxLines = 1) }
        else -> {
            val prog = ((nowState.longValue - w.t).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val lift = -liftPx * FastOutSlowInEasing.transform(prog)
            val glow = if (prog > 0.08f) Shadow(litColor.copy(alpha = 0.24f * prog), Offset.Zero, 10f * prog) else null
            val s1 = (prog * 1.35f - 0.35f).coerceIn(0f, 1f)
            val s2 = (prog * 1.35f).coerceIn(s1, 1f)
            val st = baseSt.copy(brush = Brush.horizontalGradient(0f to litColor, s1 to litColor, s2 to dimColor, 1f to dimColor), shadow = glow)
            Box(Modifier.graphicsLayer { translationY = lift }) { BasicText(w.s, style = st, maxLines = 1) }
        }
    }
}

/** 呼吸三点间奏：非激活行不创建无限动画与进度监听，彻底消除离屏空转 */
@Composable internal fun AmllInterludeDots(active: Boolean, start: Long, next: Long, offset: Long) {
    val p = c
    if (!active) {
        Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) { Box(Modifier.size(10.dp).graphicsLayer { scaleX = 0.78f; scaleY = 0.78f; alpha = 0.24f }.background(p.k, CircleShape)) }
        }
        return
    }
    val span = (next - start).coerceAtLeast(300L).toFloat()
    val prog = remember(start, next, offset) { mutableFloatStateOf(((Now.position.value + offset - start).toFloat() / span).coerceIn(0f, 1f)) }
    LaunchedEffect(start, next, offset) {
        Now.position.collect { pos -> prog.floatValue = ((pos + offset - start).toFloat() / span).coerceIn(0f, 1f) }
    }
    val pulse = rememberInfiniteTransition(label = "amllDot").animateFloat(
        initialValue = 0.88f, targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p",
    )
    Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) { k ->
            Box(Modifier.size(10.dp).graphicsLayer {
                val seg = ((prog.floatValue * 3f) - k).coerceIn(0f, 1f)
                val s = (0.82f + 0.28f * seg) * (if (seg in 0.01f..0.99f) pulse.value else 1f)
                scaleX = s; scaleY = s; alpha = 0.28f + 0.72f * seg
            }.background(p.k, CircleShape))
        }
    }
}

/** 顶部停靠时当前句要落在顶部渐隐（高度的 9%）之下，再留一点给缩放和浮光，不然看着像被切掉 */
internal fun amllTopRoom(vh: Float, extraPx: Int, density: Float): Float =
    (vh * .09f + 8f * density - extraPx - 16f * density).coerceAtLeast(0f)
