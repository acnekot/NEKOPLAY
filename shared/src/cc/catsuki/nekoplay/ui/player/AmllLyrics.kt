package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 景深逐字歌词渲染器：
 * - 阶梯交错弹簧滚动（逐行级联弹簧，离屏行直接对齐不派生多余协程）
 * - 渐进景深模糊（按与当前句距离阶梯模糊，手动浏览时全清）
 * - 上下边缘柔和渐变羽化遮罩（BlendMode.DstIn）
 * - 逐字柔和渐变扫光 + 微微上浮动画（单字隔离作用域，每帧仅更新当前正在唱的那 1 个字）
 * - 呼吸感三点间奏动画（非激活行 0 后台动画）
 */
@Composable internal fun AmllLyricsFlow(l: List<LyricLine>, cur: Int, showTr: Boolean, offset: Long, onBlank: (() -> Unit)? = null, extraPx: Int = 0) {
    val copy = rememberCopy()
    val tops = remember(l) { FloatArray(l.size) { -1f } }
    var measuredCount by remember(l) { mutableIntStateOf(0) }
    var readyMeasured by remember(l) { mutableStateOf(false) }
    var layoutRev by remember(l) { mutableIntStateOf(0) }
    val offs = remember(l) { List(l.size) { Animatable(0f) } }
    var settled by remember(l) { mutableStateOf(false) }
    var lastCur by remember(l) { mutableIntStateOf(-1) }
    val readyState = remember(l) { mutableStateOf(false) }
    val gapDp = LyricPref.gap.dp
    val gap = with(LocalDensity.current) { gapDp.toPx() }
    var fullHeight by remember { mutableIntStateOf(0) }
    val vh = (fullHeight - extraPx).toFloat()
    val density = LocalDensity.current.density
    val centered = LyricPref.align == 1
    val scope = rememberCoroutineScope()
    val manual = remember(l) { Animatable(0f) }
    var browsing by remember(l) { mutableStateOf(false) }
    var backJob by remember { mutableStateOf<Job?>(null) }
    // 当前句指示条（设置 → 歌词 → 当前句指示条）：和其它样式一样整页共用一根，换句时从上一句滑到新一句
    val barOn = LyricPref.accentBar && !centered
    val accent = c.p
    val rowH = remember(l) { FloatArray(l.size) }
    val barIdx = remember(l) { Animatable(cur.toFloat()) }
    LaunchedEffect(l, cur) {
        if (cur < 0) return@LaunchedEffect
        if (kotlin.math.abs(cur - barIdx.value) > 3f || !readyState.value) barIdx.snapTo(cur.toFloat())
        else barIdx.animateTo(cur.toFloat(), tween((340 / Anim.f).toInt().coerceIn(120, 800), easing = AmllBarEase))
    }
    val barA = animateFloatAsState(if (!browsing && readyState.value && l.getOrNull(cur)?.text?.isNotEmpty() == true) 1f else 0f, tween(220), label = "amllBar")

    LaunchedEffect(cur, readyMeasured, layoutRev, vh, LyricPref.anchor, LyricPref.align, LyricPref.staggerMs, LyricPref.gap, LyricPref.size, showTr) {
        if (!readyMeasured || vh <= 0f) return@LaunchedEffect
        val top = tops.getOrElse(cur) { 0f }
        val lineH = (tops.getOrNull(cur + 1)?.let { it - top - gap } ?: (LyricPref.size * 1.6f * density)).coerceAtLeast(10f)
        val target = when (LyricPref.anchor) {
            0 -> amllTopRoom(vh, extraPx, density) - top
            2 -> vh * .30f - top
            3 -> vh * .5f - lineH / 2 - top
            else -> -(if (cur > 0) tops[cur - 1] else 0f)
        }
        val prevCur = lastCur
        val isFirst = !settled
        settled = true; lastCur = cur
        if (isFirst) { l.indices.forEach { offs[it].snapTo(target) }; readyState.value = true; return@LaunchedEffect }
        val delta = cur - prevCur
        val useWave = delta in 1..3
        val first = (cur - 2).coerceAtLeast(0)
        val stag = LyricPref.staggerMs.coerceAtLeast(10).toLong()
        val mNow = manual.value
        val pad = vh * 0.5f
        val spec = spring<Float>(if (useWave) 0.82f else 0.88f, Anim.stiff(if (useWave) 125f else 150f))
        for (i in l.indices) {
            val y = tops[i]
            val curScreenY = y + offs[i].value + mNow
            val dstScreenY = y + target
            val visible = (curScreenY in -pad..(vh + pad)) || (dstScreenY in -pad..(vh + pad)) || (i in first..(cur + 10))
            if (!visible) { if (offs[i].value != target) offs[i].snapTo(target) }
            else launch {
                if (useWave) {
                    val idx = (i - first).coerceIn(0, 12)
                    if (idx > 0) delay((idx * stag / Anim.f).toLong())
                }
                offs[i].animateTo(target, spec)
            }
        }
    }

    fun bounds() {
        val s0 = offs.getOrNull(cur)?.targetValue ?: 0f
        val maxTop = tops.maxOrNull() ?: 0f
        manual.updateBounds(-maxTop - s0, -s0)
    }
    fun scheduleBack() {
        backJob?.cancel()
        backJob = scope.launch {
            delay(LyricPref.idleBackMs.toLong())
            browsing = false
            manual.animateTo(0f, spring(0.88f, Anim.stiff(Spring.StiffnessLow)))
        }
    }
    val drag = rememberDraggableState { dy -> scope.launch { manual.snapTo(manual.value + dy) } }
    val fadeMask = remember(fullHeight, extraPx) {
        val base = (fullHeight - extraPx).coerceAtLeast(0).toFloat() / fullHeight.coerceAtLeast(1)
        val top = if (fullHeight > 0) .09f * base else .09f
        val bottom = if (fullHeight > 0) 1f - .18f * base else .82f
        Brush.verticalGradient(0f to Color.Transparent, top to Color.Black, bottom to Color.Black, 1f to Color.Transparent)
    }
    val onSeekLine = remember(l, offset) {
        { tMs: Long ->
            backJob?.cancel(); browsing = false
            scope.launch {
                // 把手动拖动的偏移并进各行，再从当前位置平滑滚到新句
                val m = manual.value
                if (m != 0f) { l.indices.forEach { offs[it].snapTo(offs[it].value + m) }; manual.snapTo(0f); layoutRev++ }
                Ctl.seek((tMs - offset).coerceAtLeast(0))
            }
            Unit
        }
    }

    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { fullHeight = it.height }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(brush = fadeMask, blendMode = BlendMode.DstIn)
        }
        .then(if (onBlank == null) Modifier else Modifier.pointerInput(onBlank) { detectTapGestures { onBlank() } })
        .pointerInput(l, cur) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type == PointerEventType.Scroll) {
                        val dy = ev.changes.fold(0f) { acc, ch -> acc + ch.scrollDelta.y }
                        if (dy != 0f) {
                            ev.changes.forEach { it.consume() }
                            backJob?.cancel(); browsing = true; bounds()
                            scope.launch { manual.snapTo(manual.value - dy * 48f * density) }
                            scheduleBack()
                        }
                    }
                }
            }
        }
        .draggable(drag, Orientation.Vertical,
            onDragStarted = { backJob?.cancel(); browsing = true; bounds(); manual.stop() },
            onDragStopped = { v -> scope.launch { manual.animateDecay(v, exponentialDecay(.6f)) }; scheduleBack() })) {
        key(l) {
        Column(Modifier.fillMaxWidth().offset { androidx.compose.ui.unit.IntOffset(0, extraPx) }
            .wrapContentHeight(Alignment.Top, unbounded = true).padding(start = 24.dp, end = LYRIC_END_PAD.dp, top = 16.dp)
            .then(if (barOn) Modifier.drawBehind {
                val a = barA.value; if (a <= .01f || l.isEmpty()) return@drawBehind
                // 某一句（可以是两句之间）当前在屏幕上的中线：跟着每行自己的弹簧滚动和手动拖动
                fun mid(i: Int) = tops[i] + offs[i].value + manual.value + rowH[i] / 2f
                val f = barIdx.value.coerceIn(0f, l.lastIndex.toFloat()); val i0 = f.toInt(); val i1 = (i0 + 1).coerceAtMost(l.lastIndex)
                val y = mid(i0) + (mid(i1) - mid(i0)) * (f - i0); val h = (LyricPref.size * 1.15f).dp.toPx()
                drawRect(accent.copy(alpha = a), Offset(0f, y - h / 2f), Size(3.dp.toPx(), h))
            } else Modifier)) {
            l.forEachIndexed { i, line ->
                val distBand = kotlin.math.abs(i - cur).coerceAtMost(5)
                AmllLineItem(
                    line = line,
                    nextTime = l.getOrNull(i + 1)?.t ?: (line.t + 5000),
                    distBand = distBand,
                    browsing = browsing,
                    centered = centered,
                    showTr = showTr,
                    offset = offset,
                    gapDp = gapDp,
                    off = offs[i],
                    manual = manual,
                    readyState = readyState,
                    barOn = barOn,
                    onRowH = { rowH[i] = it },
                    onPlacedY = { y ->
                        val prev = tops[i]
                        tops[i] = y
                        if (prev < 0f) {
                            measuredCount++
                            if (measuredCount >= l.size) readyMeasured = true
                        } else if (readyMeasured && kotlin.math.abs(prev - y) > 0.5f && i in (cur - 1)..(cur + 1)) {
                            layoutRev++
                        }
                    },
                    onCopy = copy,
                    onSeek = onSeekLine,
                )
            }
            Spacer(Modifier.height(420.dp))
        }
        }
    }
}

/** 独立可跳过行作用域：按距离分桶跳过远端行重组，透明度和缩放仅在 graphicsLayer 绘制阶段读取 */
@Composable private fun AmllLineItem(
    line: LyricLine,
    nextTime: Long,
    distBand: Int,
    browsing: Boolean,
    centered: Boolean,
    showTr: Boolean,
    offset: Long,
    gapDp: Dp,
    off: Animatable<Float, AnimationVector1D>,
    manual: Animatable<Float, AnimationVector1D>,
    readyState: State<Boolean>,
    barOn: Boolean,
    onRowH: (Float) -> Unit,
    onPlacedY: (Float) -> Unit,
    onCopy: (String, String) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val p = c
    val active = distBand == 0 && !browsing
    val targetAlpha = when {
        browsing -> if (distBand == 0) 1f else .76f
        distBand == 0 -> 1f
        distBand == 1 -> .56f
        distBand == 2 -> .36f
        distBand == 3 -> .24f
        else -> .16f
    }
    val targetScale = when {
        browsing -> 1f
        distBand == 0 -> LyricPref.activeScale.coerceIn(1f, 1.12f)
        distBand == 1 -> .96f
        distBand == 2 -> .93f
        else -> .91f
    }
    val blurDp = when {
        !UiPref.lyricBlur || !Plat.impl.liveBlur || browsing || distBand == 0 || distBand > 4 -> 0.dp
        distBand == 1 -> 0.9.dp
        distBand == 2 -> 1.8.dp
        distBand == 3 -> 2.6.dp
        else -> 3.4.dp
    }
    val alphaAnim = animateFloatAsState(targetAlpha, spring(1f, Anim.stiff(Spring.StiffnessLow)), label = "aa")
    val scaleAnim = animateFloatAsState(targetScale, spring(0.84f, Anim.stiff(Spring.StiffnessLow)), label = "as")

    Box(Modifier.fillMaxWidth()
        .onPlaced { onPlacedY(it.positionInParent().y) }
        .graphicsLayer {
            translationY = off.value + manual.value
            alpha = if (readyState.value) alphaAnim.value else 0f
        }
        .then(if (blurDp > 0.1.dp) Modifier.blur(blurDp) else Modifier)
        .padding(bottom = gapDp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
        // 按当前句放大后的宽度换行，放大时右边不会被切
        val sMax = LyricPref.activeScale.coerceIn(1f, 1.12f)
        Row(Modifier.onSizeChanged { onRowH(it.height.toFloat()) }, verticalAlignment = Alignment.CenterVertically) {
        // 指示条由整页共用的那根画（见 AmllLyricsFlow 的 drawBehind），这里只留出位置
        if (barOn) Spacer(Modifier.width(13.dp).height((LyricPref.size * 1.15f).dp))
        Box(Modifier
            .layout { m, cs -> val pl = m.measure(cs.copy(minWidth = 0, maxWidth = (cs.maxWidth / sMax).toInt().coerceAtLeast(1))); layout(pl.width, pl.height) { pl.place(0, 0) } }
            .graphicsLayer {
                val sc = scaleAnim.value
                scaleX = sc; scaleY = sc
                transformOrigin = TransformOrigin(if (centered) .5f else 0f, .5f)
            }
            .press(onLong = { if (line.text.isNotEmpty()) onCopy(if (showTr && line.tr != null) line.text + "\n" + line.tr else line.text, "歌词") }) { onSeek(line.t) }) {
            if (line.text.isEmpty()) {
                AmllInterludeDots(active, line.t, nextTime, offset)
            } else Column(horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
                if (UiPref.karaoke && active && line.words != null) {
                    AmllWordLine(line, offset, centered)
                } else {
                    val st = remember(LyricPref.size, Typo.family, p.k, active) {
                        TextStyle(
                            fontSize = LyricPref.size.sp,
                            fontWeight = FontWeight(800),
                            fontFamily = Typo.family,
                            lineHeight = (LyricPref.size * 1.32f).sp,
                            color = p.k,
                            shadow = if (active) Shadow(p.k.copy(alpha = .28f), Offset.Zero, 14f) else null,
                        )
                    }
                    BasicText(line.text, style = st, maxLines = 6)
                }
                if (showTr && line.tr != null) {
                    T(line.tr, LyricPref.trSp((LyricPref.size * .56f).coerceIn(12f, 18f)), p.s, 600, lines = 4, lh = 1.45f, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        }
    }
}

private val AmllBarEase = CubicBezierEasing(0.4f, 0f, 0.12f, 1f)
