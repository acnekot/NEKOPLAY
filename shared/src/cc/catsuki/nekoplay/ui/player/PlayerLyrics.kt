package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// ======================= 迷你播放条 =======================
/** 取歌词并跟着后台插件处理（如翻译）的结果自动换新：先出原文，译文好了再刷上 */
@Composable fun rememberLyricLines(id: String?): State<List<LyricLine>?> {
    val st = remember(id) { mutableStateOf(id?.let { LyricCache.peek(it) }) }
    LaunchedEffect(id) {
        if (id == null) return@LaunchedEffect
        if (st.value == null) st.value = runCatching { LyricCache.get(id) }.getOrDefault(emptyList())
        LyricCache.rev.collect { LyricCache.peek(id)?.let { if (it !== st.value) st.value = it } }
    }
    return st
}

/** 歌词是否看得见（封面页时歌词透明挂在后面） */
val LocalLyricsActive = compositionLocalOf { true }

@Composable fun Lyrics(t: Track, showTr: Boolean, active: Boolean = true, extraAbove: androidx.compose.ui.unit.Dp = 0.dp, onBlank: (() -> Unit)? = null) =
    CompositionLocalProvider(LocalLyricsActive provides active) { LyricsBody(t, showTr, active, extraAbove, onBlank) }

@Composable private fun LyricsBody(t: Track, showTr: Boolean, active: Boolean, extraAbove: androidx.compose.ui.unit.Dp, onBlank: (() -> Unit)?) {
    // 按歌重建状态：缓存里有就直接显示，没有才去拉
    val lines by rememberLyricLines(t.id)
    // 看得见时进度刷新加快（逐字高亮更顺），藏在封面后面时不加快
    DisposableEffect(active) { if (active) Engine.fastPos++; onDispose { if (active) Engine.fastPos-- } }
    val l = lines
    val p = c
    if (l == null || l.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(top = extraAbove).then(if (onBlank == null) Modifier else Modifier.pointerInput(onBlank) { detectTapGestures { onBlank() } }), contentAlignment = Alignment.Center) { T(if (l == null) "LOADING" else "NO LYRICS", 12, p.s, mono = true, ls = .08f) }
        return
    }
    val offset = LyricOffset.of(t.id)
    // 只在当前句索引变化时才重组整份歌词列表，避免每 50ms 重组上百行
    // 投放设备报不出可靠进度时不高亮任何一句（#143）
    val cur by remember(l, offset) {
        kotlinx.coroutines.flow.combine(Now.position, Now.posKnown) { pos, known -> if (known) Lrc.indexAt(l, pos + offset) else -1 }.distinctUntilChanged()
    }.collectAsState(if (Now.posKnown.value) Lrc.indexAt(l, Now.position.value + offset) else -1)
    val extraPx = with(LocalDensity.current) { extraAbove.roundToPx() }
    if (LyricPref.style == 3) AmllLyricsFlow(l, cur, showTr, offset, onBlank, extraPx)
    else LyricsFlow(l, cur, showTr, offset, onBlank, extraPx)
}

/**
 * 歌词滚动渲染器：支持多种滚动物理与排版样式（可在 设置 → 歌词 切换或 JSON 导入导出）：
 * - 大字流动：逐行错开弹簧波浪滚动
 * - Hydrogen 顺滑（参考 Hydrogen-Music）：580ms cubic-bezier(0.4, 0, 0.12, 1) 整体平滑跟进 + 1s 松手回弹 + 左侧高亮指示条
 * - 居中经典：居中排版 + 柔和缓动滚动
 */
private val HydrogenEase = androidx.compose.animation.core.CubicBezierEasing(0.4f, 0f, 0.12f, 1f)

@Composable internal fun LyricsFlow(l: List<LyricLine>, cur: Int, showTr: Boolean, offset: Long, onBlank: (() -> Unit)?, extraPx: Int) {
    if (Plat.isDesktop && Screen.wide && l.isNotEmpty()) {
        key(l) { DesktopLyrics(l, cur, showTr, offset, onBlank, extraPx) }
        return
    }
    val copy = rememberCopy()
    val tops = remember(l) { FloatArray(l.size) { -1f } }
    var measuredCount by remember(l) { mutableIntStateOf(0) }
    var readyMeasured by remember(l) { mutableStateOf(false) }
    var layoutRev by remember(l) { mutableIntStateOf(0) }
    val offs = remember(l) { List(l.size) { Animatable(0f) } }
    var settled by remember(l) { mutableStateOf(false) }
    var lastCur by remember(l) { mutableIntStateOf(-1) }
    val readyState = remember(l) { mutableStateOf(false) } // 第一次排好位置之前先不显示，避免从顶部闪一下
    // 当前句指示条：整页共用一根，位置按「第几句」做动画，换句时从上一句滑到新一句；跳得远就直接过去
    val rowH = remember(l) { FloatArray(l.size) }
    val barIdx = remember(l) { Animatable(cur.toFloat()) }
    LaunchedEffect(l, cur) {
        if (cur < 0) return@LaunchedEffect
        if (kotlin.math.abs(cur - barIdx.value) > 3f || !readyState.value) barIdx.snapTo(cur.toFloat())
        else barIdx.animateTo(cur.toFloat(), tween((340 / Anim.f).toInt().coerceIn(120, 800), easing = HydrogenEase))
    }
    val gapDp = LyricPref.gap.dp
    val gap = with(LocalDensity.current) { gapDp.toPx() }
    var fullHeight by remember { mutableIntStateOf(0) }
    val vh = (fullHeight - extraPx).toFloat()
    val density = LocalDensity.current.density
    val centered = LyricPref.align == 1
    val barOn = LyricPref.accentBar && !centered
    val accent = c.p
    // 手动拖动浏览：拖动时暂停自动滚动、所有行变清晰；松手带惯性，停 idleBackMs 后回到当前句
    val scope = rememberCoroutineScope()
    val manual = remember(l) { Animatable(0f) }
    var browsing by remember(l) { mutableStateOf(false) }
    var backJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val barA = animateFloatAsState(if (!browsing && readyState.value && l.getOrNull(cur)?.text?.isNotEmpty() == true) 1f else 0f, tween(220), label = "bar")
    // 当前句的停靠位置按设置来：顶部 / 第二行（保留上一句）/ 偏上 / 居中
    LaunchedEffect(cur, readyMeasured, layoutRev, vh, LyricPref.anchor, LyricPref.align, LyricPref.style, LyricPref.scrollMs, LyricPref.staggerMs, LyricPref.gap, LyricPref.size, showTr) {
        if (!readyMeasured || vh <= 0f) return@LaunchedEffect
        val top = tops.getOrElse(cur) { 0f }
        val lineH = (tops.getOrNull(cur + 1)?.let { it - top - gap } ?: (LyricPref.size * 1.6f * density)).coerceAtLeast(10f)
        val target = when (LyricPref.anchor) {
            0 -> lineH * (LyricPref.activeScale.coerceIn(1f, 1.35f) - 1f) / 2f + 4f * density - top
            2 -> vh * .28f - top
            3 -> vh * .5f - lineH / 2 - top
            else -> -(if (cur > 0) tops[cur - 1] else 0f)
        }
        val prevCur = lastCur
        val isFirst = !settled
        settled = true; lastCur = cur
        // 刚打开歌词页直接到位，不抽动；之后切换停靠位置 / 跳转均平滑过渡
        if (isFirst) { l.indices.forEach { offs[it].snapTo(target) }; readyState.value = true; return@LaunchedEffect }
        val stag = LyricPref.staggerMs
        val dur = (LyricPref.scrollMs / Anim.f).toInt().coerceIn(120, 1500)
        val first = (cur - 2).coerceAtLeast(0)
        val delta = cur - prevCur
        val useWave = stag > 0 && delta in 1..3
        val mNow = manual.value
        val pad = vh * 0.5f
        for (i in l.indices) {
            val y = tops[i]
            val curScreenY = y + offs[i].value + mNow
            val dstScreenY = y + target
            val visible = (curScreenY in -pad..(vh + pad)) || (dstScreenY in -pad..(vh + pad)) ||
                (i in first..(cur + 12))
            if (!visible) {
                if (offs[i].value != target) offs[i].snapTo(target)
            } else if (stag <= 0) {
                launch { offs[i].animateTo(target, tween(dur, easing = HydrogenEase)) }
            } else {
                launch {
                    if (useWave) {
                        val idx = (i - first).coerceIn(0, 12)
                        if (idx > 0) kotlinx.coroutines.delay((idx * stag.toLong() / Anim.f).toLong())
                    }
                    offs[i].animateTo(target, spring(if (useWave) .86f else .9f, Anim.stiff(if (useWave) 140f else 160f)))
                }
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
            kotlinx.coroutines.delay(LyricPref.idleBackMs.toLong())
            browsing = false
            manual.animateTo(0f, if (LyricPref.staggerMs <= 0) tween((LyricPref.scrollMs / Anim.f).toInt().coerceIn(160, 1000), easing = HydrogenEase) else spring(.9f, Anim.stiff(Spring.StiffnessLow)))
        }
    }
    val drag = androidx.compose.foundation.gestures.rememberDraggableState { dy -> scope.launch { manual.snapTo(manual.value + dy) } }
    val onSeekLine = remember(l, offset) {
        { tMs: Long ->
            backJob?.cancel(); browsing = false
            scope.launch {
                val m = manual.value
                if (m != 0f) {
                    l.indices.forEach { offs[it].snapTo(offs[it].value + m) }
                    manual.snapTo(0f)
                    layoutRev++
                }
                Ctl.seek((tMs - offset).coerceAtLeast(0))
            }
            Unit
        }
    }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { fullHeight = it.height }
        .then(if (onBlank == null) Modifier else Modifier.pointerInput(onBlank) { detectTapGestures { onBlank() } })
        .pointerInput(l, cur) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll) {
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
        .draggable(drag, androidx.compose.foundation.gestures.Orientation.Vertical,
            onDragStarted = { backJob?.cancel(); browsing = true; bounds(); manual.stop() },
            onDragStopped = { v -> scope.launch { manual.animateDecay(v, androidx.compose.animation.core.exponentialDecay(.6f)) }; scheduleBack() })) {
        key(l) {
        Column(Modifier.fillMaxWidth().offset { androidx.compose.ui.unit.IntOffset(0, extraPx) }
            .wrapContentHeight(Alignment.Top, unbounded = true).padding(start = 22.dp, end = LYRIC_END_PAD.dp, top = 8.dp)
            .then(if (barOn) Modifier.drawBehind {
                val a = barA.value; if (a <= .01f || l.isEmpty()) return@drawBehind
                // 某一句（可以是两句之间）当前在屏幕上的中线：跟着每行自己的滚动和手动拖动
                fun mid(i: Int) = tops[i] + offs[i].value + manual.value + rowH[i] / 2f
                val f = barIdx.value.coerceIn(0f, l.lastIndex.toFloat()); val i0 = f.toInt(); val i1 = (i0 + 1).coerceAtMost(l.lastIndex)
                val y = mid(i0) + (mid(i1) - mid(i0)) * (f - i0); val h = (LyricPref.size * 1.15f).dp.toPx()
                drawRect(accent.copy(alpha = a), Offset(0f, y - h / 2f), Size(3.dp.toPx(), h))
            } else Modifier)) {
            val sMax = LyricPref.activeScale.coerceIn(1f, 1.35f)
            l.forEachIndexed { i, line ->
                val distBand = kotlin.math.abs(i - cur).coerceAtMost(6)
                LyricLineItem(
                    line = line,
                    nextTime = l.getOrNull(i + 1)?.t ?: (line.t + 5000),
                    distBand = distBand,
                    browsing = browsing,
                    centered = centered,
                    showTr = showTr,
                    offset = offset,
                    sMax = sMax,
                    gapDp = gapDp,
                    shift = { offs[i].value + manual.value },
                    visible = { readyState.value },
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
            Spacer(Modifier.height(400.dp))
        }
        }
    }
}

/** 独立可跳过行作用域：按 distBand 分桶，换句时远端行完全跳过重组，动画值仅在 graphicsLayer 读取 */
@Composable internal fun LyricLineItem(
    line: LyricLine,
    nextTime: Long,
    distBand: Int,
    browsing: Boolean,
    centered: Boolean,
    showTr: Boolean,
    offset: Long,
    sMax: Float,
    gapDp: androidx.compose.ui.unit.Dp,
    shift: () -> Float,
    visible: () -> Boolean,
    barOn: Boolean,
    onRowH: (Float) -> Unit,
    onPlacedY: (Float) -> Unit,
    onCopy: (String, String) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val p = c
    val isCur = distBand == 0
    val targetAlpha = if (browsing) (if (isCur) 1f else .7f) else if (LyricPref.style == 1) when (distBand) { 0 -> 1f; 1 -> .42f; 2 -> .28f; else -> .18f } else when (distBand) { 0 -> 1f; 1 -> .5f; 2 -> .36f; else -> .26f }
    val a = animateFloatAsState(targetAlpha, tween(260, easing = HydrogenEase), label = "la")
    val big = animateFloatAsState(if (isCur && !browsing) sMax else 1f, if (LyricPref.staggerMs <= 0) tween(340, easing = HydrogenEase) else spring(.8f, Anim.stiff(Spring.StiffnessLow)), label = "lz")
    val blur = UiPref.lyricBlur && !browsing && distBand in 2..5 && Plat.impl.liveBlur
    Box(Modifier.fillMaxWidth()
        .onPlaced { onPlacedY(it.positionInParent().y) }
        .graphicsLayer {
            translationY = shift()
            alpha = if (visible()) a.value else 0f
        }
        .padding(bottom = gapDp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
        Row(Modifier.onSizeChanged { onRowH(it.height.toFloat()) }
            .then(if (blur) Modifier.blur(1.2.dp) else Modifier), verticalAlignment = Alignment.CenterVertically) {
            // 指示条由整页共用的那根画（见上面的 drawBehind），这里只留出位置
            if (barOn) Spacer(Modifier.width(13.dp).height((LyricPref.size * 1.15f).dp))
            Box(Modifier.layout { m, cs -> val pl = m.measure(cs.copy(minWidth = 0, maxWidth = (cs.maxWidth / sMax).toInt().coerceAtLeast(1))); layout(pl.width, pl.height) { pl.place(0, 0) } }
                .graphicsLayer { scaleX = big.value; scaleY = big.value; transformOrigin = TransformOrigin(if (centered) .5f else 0f, .5f) }
                .press(onLong = { if (line.text.isNotEmpty()) onCopy(if (showTr && line.tr != null) line.text + "\n" + line.tr else line.text, "歌词") }) { onSeek(line.t) }) {
                if (line.text.isEmpty()) {
                    InterludeDots(isCur, line.t, nextTime, offset)
                } else Column(horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
                    if (UiPref.karaoke && isCur && line.words != null && !browsing) KaraokeLine(line, offset) else T(line.text, LyricPref.size.toFloat(), p.k, 800, lines = 6, lh = 1.25f)
                    if (showTr && line.tr != null) T(line.tr, LyricPref.trSp(Fs.SUB.toFloat()), p.s, lines = 4, lh = 1.45f, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

// ======================= 播放队列 =======================

@Composable private fun InterludeDots(active: Boolean, start: Long, next: Long, offset: Long) {
    val p = c
    val lit = if (active) {
        val span = (next - start).coerceAtLeast(300L)
        remember(start, span, offset) {
            Now.position.map { pos ->
                val prog = ((pos + offset - start).toFloat() / span).coerceIn(0f, 1f)
                when { prog > 2f / 3f -> 3; prog > 1f / 3f -> 2; prog > 0f -> 1; else -> 0 }
            }.distinctUntilChanged()
        }.collectAsState(0).value
    } else 0
    Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) { k -> Box(Modifier.size(8.dp).background(if (active && k < lit) p.k else p.k.copy(alpha = .3f), androidx.compose.foundation.shape.CircleShape)) }
    }
}

/** 逐字高亮：底下一层半透明文字，上面一层实色文字按字的进度裁出来；纯绘制层帧时钟驱动，扫光期间 0 重组 */
@Composable private fun KaraokeLine(line: LyricLine, offset: Long) {
    val p = c
    val words = line.words ?: return
    val playing by remember { Now.state.map { it.playing }.distinctUntilChanged() }.collectAsState(Now.state.value.playing)
    val active = playing && LocalLyricsActive.current
    val now = remember(line.t) { mutableLongStateOf(Now.position.value + offset) }
    LaunchedEffect(line.t, active, offset) {
        now.longValue = Now.position.value + offset
        if (active) runLyricClock(now, offset, UiPref.lowMem)
    }
    var lay by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    // 复用 Path，避免 120Hz 下每秒分配 120 个 Native Skia Path 对象
    val path = remember { androidx.compose.ui.graphics.Path() }
    val dimSt = remember(LyricPref.size, Typo.family, p.k) {
        androidx.compose.ui.text.TextStyle(fontSize = LyricPref.size.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(800), fontFamily = Typo.family, lineHeight = (LyricPref.size * 1.25f).sp, color = p.k.copy(alpha = .32f))
    }
    val litSt = remember(LyricPref.size, Typo.family, p.k) {
        androidx.compose.ui.text.TextStyle(fontSize = LyricPref.size.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(800), fontFamily = Typo.family, lineHeight = (LyricPref.size * 1.25f).sp, color = p.k)
    }
    Box {
        androidx.compose.foundation.text.BasicText(line.text, style = dimSt, maxLines = 6, onTextLayout = { lay = it })
        androidx.compose.foundation.text.BasicText(line.text, style = litSt, maxLines = 6, modifier = Modifier.drawWithContent {
            val l = lay ?: return@drawWithContent
            val t = now.longValue
            val n = l.layoutInput.text.length
            path.reset()
            var ci = 0
            for (w in words) {
                val len = w.s.length
                val f = ((t - w.t).toFloat() / w.d.coerceAtLeast(1)).coerceIn(0f, 1f)
                if (f > 0f) for (k in 0 until len) {
                    val idx = ci + k; if (idx >= n) break
                    val cf = (f * len - k).coerceIn(0f, 1f); if (cf <= 0f) break
                    val b = l.getBoundingBox(idx); val ln = l.getLineForOffset(idx)
                    path.addRect(androidx.compose.ui.geometry.Rect(b.left, l.getLineTop(ln), b.left + b.width * cf, l.getLineBottom(ln)))
                }
                ci += len
            }
            clipPath(path) { this@drawWithContent.drawContent() }
        })
    }
}

// ======================= 评论 =======================
/** 评论列表保持原样；写评论 / 回复用底部的聊天式输入栏（跟着键盘上移，点评论内容就是回复那条） */

/** 歌词列右边留白：放大的当前句已经按放大后的宽度换行，这里只留一点边 */
internal const val LYRIC_END_PAD = 16
