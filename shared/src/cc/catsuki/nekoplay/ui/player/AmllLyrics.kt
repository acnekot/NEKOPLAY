package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.layout.onSizeChanged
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
    val rows = rememberLyricRows(l)
    val tops = rows.tops
    var readyMeasured by remember(l) { mutableStateOf(false) }
    var layoutRev by remember(l) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val scroll = remember(l) { LyricScroll(l.size, scope) }
    var settled by remember(l) { mutableStateOf(false) }
    var lastCur by remember(l) { mutableIntStateOf(-1) }
    val readyState = remember(l) { mutableStateOf(false) }
    val gapDp = LyricPref.gap.dp
    val gap = with(LocalDensity.current) { gapDp.roundToPx().toFloat() }
    var fullHeight by remember { mutableIntStateOf(0) }
    val vh = (fullHeight - extraPx).toFloat()
    val density = LocalDensity.current.density
    val centered = LyricPref.align == 1
    val manual = remember(l) { Animatable(0f) }
    var browsing by remember(l) { mutableStateOf(false) }
    var backJob by remember { mutableStateOf<Job?>(null) }
    // 当前句指示条（设置 → 歌词 → 当前句指示条）：和其它样式一样整页共用一根，换句时从上一句滑到新一句
    val barOn = LyricPref.accentBar && !centered
    val accent = c.p
    val barIdx = remember(l) { Animatable(cur.toFloat()) }
    LaunchedEffect(l, cur) {
        if (cur < 0) return@LaunchedEffect
        if (kotlin.math.abs(cur - barIdx.value) > 3f || !readyState.value || lyricInstant()) barIdx.snapTo(cur.toFloat())
        else barIdx.animateTo(cur.toFloat(), amllWave().spec())
    }
    val barA = animateFloatAsState(if (!browsing && readyState.value && l.getOrNull(cur)?.text?.isNotEmpty() == true) 1f else 0f, Motion.standard(), label = "amllBar")

    LaunchedEffect(cur, readyMeasured, layoutRev, vh, LyricPref.anchor, LyricPref.align, LyricPref.staggerMs, LyricPref.gap, LyricPref.size, showTr) {
        if (!readyMeasured || vh <= 0f) return@LaunchedEffect
        val top = tops.getOrElse(cur) { tops.first() }
        val lineH = rows.lineHeight(cur.coerceAtLeast(0), gap).coerceAtLeast(10f)
        val target = when (LyricPref.anchor) {
            0 -> amllTopRoom(vh, extraPx, density) - top
            2 -> vh * .30f - top
            3 -> vh * .5f - lineH / 2 - top
            else -> -tops[(cur - 1).coerceAtLeast(0)]
        }
        val prevCur = lastCur
        val isFirst = !settled
        settled = true; lastCur = cur
        if (isFirst || lyricInstant()) { l.indices.forEach { scroll.snap(it, target) }; readyState.value = true; return@LaunchedEffect }
        val delta = cur - prevCur
        if (delta != 0 && cur in l.indices) scroll.prepareSeek(cur, target, vh, tops[cur] + manual.value, far = kotlin.math.abs(delta) > 3)
        val useWave = delta in 1..3
        val first = (cur - 2).coerceAtLeast(0)
        val stag = LyricPref.staggerMs.coerceAtLeast(10)
        val mNow = manual.value
        val pad = vh * 0.5f
        val spec = if (useWave) amllWave() else LyricSpring(0.88f, Anim.stiff(150f))
        for (i in l.indices) {
            val y = tops[i]
            val curScreenY = y + scroll[i] + mNow
            val dstScreenY = y + target
            val visible = (curScreenY in -pad..(vh + pad)) || (dstScreenY in -pad..(vh + pad)) || (i in first..(cur + 10))
            // 错开从当前句往下数：当前句和上面的行一换句就动，下面的行一拍一拍跟上；在动的行接着当前速度转向
            if (!visible) scroll.snap(i, target)
            else scroll.go(i, target, spec, if (useWave) ((i - cur).coerceIn(0, 10) * stag / Anim.f).toLong() else 0L)
        }
    }

    fun bounds() {
        val s0 = scroll.target(cur.coerceIn(l.indices))
        manual.updateBounds((-tops.last() - s0).coerceAtMost(0f), (-tops.first() - s0).coerceAtLeast(0f))
    }
    fun scheduleBack() {
        backJob?.cancel()
        backJob = scope.launch {
            delay(LyricPref.idleBackMs.toLong())
            browsing = false
            // 拖动时新量到的行高可能改变当前句的位置，回弹前重新计算停靠点。
            layoutRev++
            manual.animateTo(0f, lyricSpec(spring<Float>(0.88f, Anim.stiff(Spring.StiffnessLow))))
        }
    }
    val drag = rememberDraggableState { dy -> scope.launch { manual.snapTo(manual.value + dy) } }
    val fadeMask = remember(fullHeight, extraPx) {
        val base = (fullHeight - extraPx).coerceAtLeast(0).toFloat() / fullHeight.coerceAtLeast(1)
        val top = if (fullHeight > 0) .09f * base else .09f
        val bottom = if (fullHeight > 0) 1f - .18f * base else .82f
        Brush.verticalGradient(0f to Color.Transparent, top to Color.Black, bottom to Color.Black, 1f to Color.Transparent)
    }
    val inBlur = rememberLyricBlurRows(rows, cur, scroll, manual.asState(), vh, extraPx) { layoutRev }
    val onSeekLine = remember(l, offset) {
        { tMs: Long ->
            backJob?.cancel(); browsing = false
            scope.launch {
                // 把手动拖动的偏移并进各行，再从当前位置平滑滚到新句
                val m = manual.value
                if (m != 0f) { l.indices.forEach { scroll.snap(it, scroll[it] + m) }; manual.snapTo(0f); layoutRev++ }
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
        LyricViewport(rows, cur, scroll, manual.asState(), readyState, vh,
            Modifier.fillMaxSize().offset { androidx.compose.ui.unit.IntOffset(0, extraPx) }
                .padding(start = 24.dp, end = LYRIC_END_PAD.dp, top = 16.dp)
                .then(if (barOn) Modifier.drawBehind {
                    drawLyricBar(rows, scroll, manual.value, gap, barIdx.value, barA.value, accent)
                } else Modifier),
            onMeasured = { changed ->
                if (!readyMeasured) readyMeasured = true
                else if (changed) {
                    if (browsing) bounds() else layoutRev++
                }
            },
        ) { i ->
            val line = l[i]
            val distBand = kotlin.math.abs(i - cur).coerceAtMost(AMLL_FAR_BAND)
            AmllLineItem(
                line = line,
                nextTime = l.getOrNull(i + 1)?.t ?: (line.t + 5000),
                distBand = distBand,
                browsing = browsing,
                centered = centered,
                showTr = showTr,
                offset = offset,
                gapDp = gapDp,
                off = { scroll[i] },
                restingOff = { scroll.target(i) },
                manual = manual,
                readyState = readyState,
                barOn = barOn,
                onCopy = copy,
                onSeek = onSeekLine,
                near = i in inBlur.value,
            )
        }
    }
}

/** 离当前句 [band] 行的歌词有多亮、多大（逐字浮光） */
internal fun amllAlpha(band: Int): Float = when (band) { 0 -> 1f; 1 -> .56f; 2 -> .36f; 3 -> .24f; else -> .16f }
internal fun amllScale(band: Int, active: Float): Float = when (band) { 0 -> active.coerceIn(1f, 1.12f); 1 -> .96f; 2 -> .93f; else -> .91f }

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
    off: () -> Float,
    restingOff: () -> Float,
    manual: Animatable<Float, AnimationVector1D>,
    readyState: State<Boolean>,
    barOn: Boolean,
    onCopy: (String, String) -> Unit,
    onSeek: (Long) -> Unit,
    near: Boolean,
) {
    val p = c
    val active = distBand == 0 && !browsing
    val targetAlpha = if (browsing) (if (distBand == 0) 1f else .76f) else amllAlpha(distBand)
    val targetScale = if (browsing) 1f else amllScale(distBand, LyricPref.activeScale)
    // 越远越模糊，第 4 行起保持最大强度直到视口边上；离视口远的行不建模糊图层
    val blurDp = when {
        !UiPref.lyricBlur || !Plat.impl.liveBlur || browsing || distBand == 0 || !near -> 0.dp
        distBand == 1 -> 0.9.dp
        distBand == 2 -> 1.8.dp
        distBand == 3 -> 2.6.dp
        else -> 3.4.dp
    }
    // 放大缩小和这一行的滚动用同一个弹簧，一起起步、一起停稳
    val alphaAnim = animateFloatAsState(targetAlpha, lyricSpec(spring<Float>(1f, Anim.stiff(Spring.StiffnessLow))), label = "aa")
    val scaleAnim = animateFloatAsState(targetScale, amllWave().spec(), label = "as")
    // 模糊图层按行框裁剪：上一句还比原大小大的时候先不模糊，免得放大出行框的部分被切掉
    val overSize by remember { derivedStateOf { scaleAnim.value > 1.002f } }
    val taps = rememberLyricPress()

    val room = LyricPref.size.dp
    Box(Modifier.fillMaxWidth()
        .lyricHeadroom(room)
        .graphicsLayer {
            translationY = off() + manual.value
            alpha = if (readyState.value) alphaAnim.value else 0f
        }
        .then(if (blurDp > 0.1.dp && !overSize) lyricRowBlur(blurDp, line, showTr, centered, barOn, gapDp, scaleAnim, targetScale, taps) {
            off().takeIf { it == restingOff() && manual.value == 0f }
        } else Modifier)
        .padding(top = room, bottom = gapDp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
        // 按当前句放大后的宽度换行，放大时右边不会被切
        val sMax = LyricPref.activeScale.coerceIn(1f, 1.12f)
        Row(verticalAlignment = Alignment.CenterVertically) {
        // 指示条由整页共用的那根画（见 AmllLyricsFlow 的 drawBehind），这里只留出位置
        if (barOn) Spacer(Modifier.width(13.dp).height((LyricPref.size * 1.15f).dp))
        Box(Modifier
            .layout { m, cs -> val pl = m.measure(cs.copy(minWidth = 0, maxWidth = (cs.maxWidth / sMax).toInt().coerceAtLeast(1))); layout(pl.width, pl.height) { pl.place(0, 0) } }
            .graphicsLayer {
                val sc = scaleAnim.value
                scaleX = sc; scaleY = sc
                transformOrigin = TransformOrigin(if (centered) .5f else 0f, .5f)
            }
            .press(
                interactionSource = taps, modulateAlpha = true,
                onLong = { if (line.text.isNotEmpty()) onCopy(if (showTr && line.tr != null) line.text + "\n" + line.tr else line.text, "歌词") }) { onSeek(line.t) }) {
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

/** 从第几行起亮度、大小和模糊都不再变：更远的行归成一档，换句时跳过重组 */
private const val AMLL_FAR_BAND = 4

/** 逐字浮光换句的弹簧（行滚动、当前句放大、指示条共用） */
private fun amllWave() = LyricSpring(0.82f, Anim.stiff(125f))
