package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 宽屏歌词只排版可见行。按实测行高定位，保留换行、译文和四种停靠方式。 */
internal fun desktopLyricY(anchor: Int, viewport: Float, line: Float, scale: Float, density: Float): Float =
    when (anchor) {
        0 -> line * (scale - 1f) / 2f + 4f * density
        2 -> viewport * .28f
        3 -> (viewport - line) * .5f
        else -> 0f
    }

private fun desktopTarget(cur: Int, anchor: Int) = (cur - if (anchor == 1) 1 else 0).coerceAtLeast(0)

private fun LazyListState.row(index: Int): LazyListItemInfo? = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }

@Composable internal fun DesktopLyrics(
    lines: List<LyricLine>, cur: Int, showTr: Boolean, offset: Long, onBlank: (() -> Unit)?, extra: Int,
    state: LazyListState = rememberLazyListState(desktopTarget(cur, LyricPref.anchor)),
) {
    val density = LocalDensity.current
    val gap = LyricPref.gap.dp
    val gapPx = with(density) { gap.toPx() }
    val center = LyricPref.align == 1
    val bar = LyricPref.accentBar && !center
    val scale = LyricPref.activeScale.coerceIn(1f, 1.35f)
    val anchor = LyricPref.anchor
    val target = desktopTarget(cur, anchor).coerceAtMost(lines.lastIndex)
    val copy = rememberCopy()
    var browsing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var last by remember { mutableIntStateOf(-1) }
    val input = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) browsing = true
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(browsing, state.isScrollInProgress) {
        if (browsing && !state.isScrollInProgress) {
            delay(LyricPref.idleBackMs.toLong())
            browsing = false
        }
    }
    val seek = remember(offset) {
        { time: Long -> browsing = false; Ctl.seek((time - offset).coerceAtLeast(0L)) }
    }
    val accent = c.p
    val stagger = LyricPref.staggerMs
    val scrollMs = LyricPref.scrollMs
    // 与普通歌词一致，超过第 12 档的行共享最后一档延时。只分配固定数量的动画。
    val shifts = remember { List(13) { Animatable(0f) } }
    val travel = remember { Animatable(0f) }
    fun shift(i: Int) = travel.value - shifts[(i - cur + 2).coerceIn(0, 12)].value
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = constraints.maxHeight
        val above = extra + with(density) { 8.dp.roundToPx() }
        val viewport = (height - extra).coerceAtLeast(1).toFloat()
        // 留出首行停靠的空间；LazyList 的 item.offset 不包括头部留白。
        val pad = (above + when (anchor) {
            0 -> with(density) { LyricPref.size.dp.toPx() }
            2 -> viewport * .28f
            3 -> viewport * .5f
            else -> 0f
        }).roundToInt().coerceIn(0, height)
        LaunchedEffect(target, cur, browsing, anchor, scale, height, constraints.maxWidth, above, showTr, gapPx, LyricPref.size, LyricPref.style) {
            travel.snapTo(0f)
            shifts.forEach { it.snapTo(0f) }
            if (browsing || height <= 0) return@LaunchedEffect
            snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > 0 }
            val row = state.row(target)
            val jump = !ready || row == null
            // 跳转可能与 LazyColumn 的换句重组重叠。提交定位请求，由正常布局完成，避免强制重测正在复用的行。
            if (jump && (anchor == 1 || anchor == 2)) {
                if (state.firstVisibleItemIndex != target || state.firstVisibleItemScrollOffset != 0) state.requestScrollToItem(target)
                last = cur
                ready = true
                return@LaunchedEffect
            }
            // 顶部与居中需要实际行高。目标尚未入屏时，等列表排好它再微调。
            val item = row ?: run {
                state.requestScrollToItem(target)
                snapshotFlow { state.row(target) }.filterNotNull().first()
            }
            val y = desktopLyricY(anchor, viewport, (item.size - gapPx).coerceAtLeast(0f), scale, density.density)
            val delta = item.offset - state.layoutInfo.viewportStartOffset - above - y
            val wave = cur - last in 1..3 && stagger > 0
            last = cur
            if (jump || AnimStyle.off) {
                if (abs(delta) > .5f) {
                    val offsetPx = (pad - above - y).roundToInt()
                    // 仅初次进入且目标已量好时，在首帧显示前校正一次行高，避免第二帧跳动。
                    if (!ready && row != null) state.scrollToItem(target, offsetPx)
                    else state.requestScrollToItem(target, offsetPx)
                }
                ready = true
            } else if (abs(delta) > .5f) {
                if (!wave) {
                    state.animateScrollBy(delta, tween((scrollMs / Anim.f).toInt().coerceIn(120, 1500)))
                } else {
                    // 列表负责实际滚动，各行只画出暂时落后于列表的位移。
                    val spec = spring<Float>(.86f, Anim.stiff(140f))
                    shifts.forEachIndexed { i, motion ->
                        launch {
                            delay((i * stagger / Anim.f).toLong())
                            motion.animateTo(delta, spec)
                        }
                    }
                    state.scroll {
                        var consumed = 0f
                        travel.animateTo(delta, spec) {
                            consumed += scrollBy(value - consumed)
                        }
                    }
                }
            }
        }
        val padding = with(density) { PaddingValues(top = pad.toDp(), bottom = (height.toDp() - 32.dp).coerceAtLeast(0.dp)) }
        val drawBar = bar && !lines.getOrNull(cur)?.text.isNullOrEmpty()
        LazyColumn(Modifier.fillMaxSize().nestedScroll(input)
            .then(if (onBlank == null) Modifier else Modifier.pointerInput(onBlank) { detectTapGestures { onBlank() } })
            .padding(start = 22.dp, end = LYRIC_END_PAD.dp)
            .drawBehind {
                if (!drawBar || !ready || browsing) return@drawBehind
                val row = state.row(cur) ?: return@drawBehind
                val h = (LyricPref.size * 1.15f).dp.toPx()
                val mid = row.offset - state.layoutInfo.viewportStartOffset + shift(cur) + (row.size - gapPx) / 2
                drawRect(accent, Offset(0f, mid - h / 2), Size(3.dp.toPx(), h))
            }, state = state, contentPadding = padding) {
            items(lines.size) { i ->
                val line = lines[i]
                LyricLineItem(line, lines.getOrNull(i + 1)?.t ?: (line.t + 5000), abs(i - cur).coerceAtMost(LYRIC_FAR_BAND),
                    browsing, center, showTr, offset, scale, gap, { shift(i) }, { ready }, bar, copy, seek)
            }
        }
    }
}
