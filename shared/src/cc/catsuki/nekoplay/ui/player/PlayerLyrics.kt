package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 取歌词并跟着后台插件处理（如翻译）的结果自动换新：先出原文，译文好了再刷上 */
@Composable fun rememberLyricLines(id: String?): State<List<LyricLine>?> {
    if (LocalStill.current != null) return remember { mutableStateOf(STILL_LYRIC) }
    LocalPlayerLyrics.current?.let { if (it.id == id) return it.lines }
    val st = remember(id) { mutableStateOf(id?.let { LyricCache.peek(it) }) }
    LaunchedEffect(id) {
        if (id == null) return@LaunchedEffect
        if (st.value == null) st.value = runCatching { LyricCache.get(id) }.getOrDefault(emptyList())
        LyricCache.rev.collect {
            val hit = LyricCache.peek(id)
            if (hit != null) { if (hit !== st.value) st.value = hit; return@collect }
            // 换了歌词来源：先显示加载中，再按新来源重新取
            if (LyricCache.isDropped(id)) { st.value = null; st.value = runCatching { LyricCache.get(id) }.getOrDefault(emptyList()) }
        }
    }
    return st
}

/** 淡出时保留最后一帧的歌词，但停止逐字计时。 */
val LocalLyricsActive = compositionLocalOf { true }

@Composable fun Lyrics(t: Track, showTr: Boolean, active: Boolean = true, extraAbove: androidx.compose.ui.unit.Dp = 0.dp, onBlank: (() -> Unit)? = null) {
    // 打开封面只预取数据。切到歌词立即排版，返回时保留到动画结束，避免渐隐中途消失。
    if (!active && LocalPlayerLyrics.current?.showing?.value != true) return
    if (LocalStill.current != null) {
        LyricStill(LyricPref.style, LyricPref.size, LyricPref.align, LyricPref.gap, LyricPref.activeScale, Modifier.padding(top = extraAbove))
        return
    }
    CompositionLocalProvider(LocalLyricsActive provides active) { LyricsBody(t, showTr, active, extraAbove, onBlank) }
}

@Composable private fun LyricsBody(t: Track, showTr: Boolean, active: Boolean, extraAbove: androidx.compose.ui.unit.Dp, onBlank: (() -> Unit)?) {
    // 按歌重建状态：缓存里有就直接显示，没有才去拉
    val lines by rememberLyricLines(t.id)
    // 看得见时进度刷新加快（逐字高亮更顺），藏在封面后面时不加快
    DisposableEffect(active) { if (active) Engine.fastPos++; onDispose { if (active) Engine.fastPos-- } }
    val l = lines
    val p = c
    if (l == null || l.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(top = extraAbove).then(if (onBlank == null) Modifier else Modifier.pointerInput(onBlank) { detectTapGestures {
            onBlank() } }), contentAlignment = Alignment.Center) { T(if (l == null) "LOADING" else "NO LYRICS", 12, p.s, mono = true, ls = .08f) }
        return
    }
    val offset = LyricOffset.of(t.id)
    // 只在当前句索引变化时才重组整份歌词列表，避免每 50ms 重组上百行
    // 投放设备报不出可靠进度时不高亮任何一句（#143）
    val cur by rememberLyricIndex(l, offset)
    val extraPx = with(LocalDensity.current) { extraAbove.roundToPx() }
    if (LyricPref.style == 3) AmllLyricsFlow(l, cur, showTr, offset, onBlank, extraPx)
    else LyricsFlow(l, cur, showTr, offset, onBlank, extraPx)
}

/**
 * 歌词滚动渲染器：支持多种滚动物理与排版样式（可在 设置 → 歌词 切换或 JSON 导入导出）：
 * - 大字流动：从当前句往下逐行错开的弹簧波浪滚动
 * - 平滑跟进（参考 Hydrogen-Music）：整体不回弹地跟进（时长按设置的滚动时长）+ 1s 松手回弹 + 左侧高亮指示条
 * - 居中经典：居中排版 + 柔和跟进
 * 换句的滚动逻辑见 LyricScroll。
 */
@Composable internal fun LyricsFlow(l: List<LyricLine>, cur: Int, showTr: Boolean, offset: Long, onBlank: (() -> Unit)?, extraPx: Int) {
    if (Plat.isDesktop && Screen.wide && l.isNotEmpty()) {
        key(l) { DesktopLyrics(l, cur, showTr, offset, onBlank, extraPx) }
        return
    }
    val copy = rememberCopy()
    val rows = rememberLyricRows(l)
    val tops = rows.tops
    var readyMeasured by remember(l) { mutableStateOf(false) }
    var layoutRev by remember(l) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val scroll = remember(l) { LyricScroll(l.size, scope) }
    var settled by remember(l) { mutableStateOf(false) }
    var lastCur by remember(l) { mutableIntStateOf(-1) }
    val readyState = remember(l) { mutableStateOf(false) } // 第一次排好位置之前先不显示，避免从顶部闪一下
    // 当前句指示条：整页共用一根，位置按「第几句」做动画，换句时从上一句滑到新一句；跳得远就直接过去
    val barIdx = remember(l) { Animatable(cur.toFloat()) }
    LaunchedEffect(l, cur) {
        if (cur < 0) return@LaunchedEffect
        if (kotlin.math.abs(cur - barIdx.value) > 3f || !readyState.value || lyricInstant()) barIdx.snapTo(cur.toFloat())
        else barIdx.animateTo(cur.toFloat(), lyricLineSpring(LyricPref.staggerMs, LyricPref.scrollMs).spec())
    }
    val gapDp = LyricPref.gap.dp
    val gap = with(LocalDensity.current) { gapDp.roundToPx().toFloat() }
    var fullHeight by remember { mutableIntStateOf(0) }
    val vh = (fullHeight - extraPx).toFloat()
    val density = LocalDensity.current.density
    val centered = LyricPref.align == 1
    val barOn = LyricPref.accentBar && !centered
    val accent = c.p
    // 手动拖动浏览：拖动时暂停自动滚动、所有行变清晰；松手带惯性，停 idleBackMs 后回到当前句
    val manual = remember(l) { Animatable(0f) }
    var browsing by remember(l) { mutableStateOf(false) }
    var backJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val barA = animateFloatAsState(if (!browsing && readyState.value && l.getOrNull(cur)?.text?.isNotEmpty() == true) 1f else 0f, Motion.standard(), label = "bar")
    // 当前句的停靠位置按设置来：顶部 / 第二行（保留上一句）/ 偏上 / 居中
    LaunchedEffect(cur, readyMeasured, layoutRev, vh, LyricPref.anchor, LyricPref.align, LyricPref.style, LyricPref.scrollMs, LyricPref.staggerMs, LyricPref.gap, LyricPref.size, showTr) {
        if (!readyMeasured || vh <= 0f) return@LaunchedEffect
        val top = tops.getOrElse(cur) { tops.first() }
        val lineH = rows.lineHeight(cur.coerceAtLeast(0), gap).coerceAtLeast(10f)
        val target = when (LyricPref.anchor) {
            0 -> lineH * (LyricPref.activeScale.coerceIn(1f, 1.35f) - 1f) / 2f + 4f * density - top
            2 -> vh * .28f - top
            3 -> vh * .5f - lineH / 2 - top
            else -> -tops[(cur - 1).coerceAtLeast(0)]
        }
        val prevCur = lastCur
        val isFirst = !settled
        settled = true; lastCur = cur
        // 刚打开歌词页直接到位，不抽动；之后切换停靠位置 / 跳转均平滑过渡；关了动效就一直直接到位
        if (isFirst || lyricInstant()) { l.indices.forEach { scroll.snap(it, target) }; readyState.value = true; return@LaunchedEffect }
        val stag = LyricPref.staggerMs
        val first = (cur - 2).coerceAtLeast(0)
        val delta = cur - prevCur
        if (delta != 0 && cur in l.indices) scroll.prepareSeek(cur, target, vh, tops[cur] + manual.value, far = kotlin.math.abs(delta) > 3)
        val useWave = stag > 0 && delta in 1..3
        val spec = if (stag <= 0) lyricGlide(LyricPref.scrollMs) else lyricWave(useWave)
        val mNow = manual.value
        val pad = vh * 0.5f
        for (i in l.indices) {
            val y = tops[i]
            val curScreenY = y + scroll[i] + mNow
            val dstScreenY = y + target
            val visible = (curScreenY in -pad..(vh + pad)) || (dstScreenY in -pad..(vh + pad)) ||
                (i in first..(cur + 12))
            // 错开从当前句往下数：当前句和上面的行一换句就动，下面的行一拍一拍跟上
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
            kotlinx.coroutines.delay(LyricPref.idleBackMs.toLong())
            browsing = false
            // 拖动时新量到的行高可能改变当前句的位置，回弹前重新计算停靠点。
            layoutRev++
            manual.animateTo(0f, if (LyricPref.staggerMs <= 0) lyricGlide(LyricPref.scrollMs).spec() else lyricSpec(spring<Float>(.9f, Anim.stiff(Spring.StiffnessLow))))
        }
    }
    val drag = androidx.compose.foundation.gestures.rememberDraggableState { dy -> scope.launch { manual.snapTo(manual.value + dy) } }
    val onSeekLine = remember(l, offset) {
        { tMs: Long ->
            backJob?.cancel(); browsing = false
            scope.launch {
                val m = manual.value
                if (m != 0f) {
                    l.indices.forEach { scroll.snap(it, scroll[it] + m) }
                    manual.snapTo(0f)
                    layoutRev++
                }
                Ctl.seek((tMs - offset).coerceAtLeast(0))
            }
            Unit
        }
    }
    val inBlur = rememberLyricBlurRows(rows, cur, scroll, manual.asState(), vh, extraPx) { layoutRev }
    // 顶部一窄条渐隐：换句时滚出去的上一句（顶部停靠时就是刚唱完的那句）从这里淡出，不在边上被一刀切成半截。
    // 渐隐带只盖住歌词列上方的留白，停稳的当前句 / 上一句碰不到它。
    val fadePx = with(LocalDensity.current) { LYRIC_TOP_FADE.dp.toPx() }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { fullHeight = it.height }
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = fadePx),
                size = androidx.compose.ui.geometry.Size(size.width, fadePx),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        }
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
        LyricViewport(rows, cur, scroll, manual.asState(), readyState, vh,
            Modifier.fillMaxSize().offset { androidx.compose.ui.unit.IntOffset(0, extraPx) }
                .padding(start = 22.dp, end = LYRIC_END_PAD.dp, top = 8.dp)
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
            val distBand = kotlin.math.abs(i - cur).coerceAtMost(LYRIC_FAR_BAND)
            LyricLineItem(
                line = line,
                nextTime = l.getOrNull(i + 1)?.t ?: (line.t + 5000),
                distBand = distBand,
                browsing = browsing,
                centered = centered,
                showTr = showTr,
                offset = offset,
                sMax = LyricPref.activeScale.coerceIn(1f, 1.35f),
                gapDp = gapDp,
                shift = { scroll[i] + manual.value },
                visible = { readyState.value },
                barOn = barOn,
                onCopy = copy,
                onSeek = onSeekLine,
                near = i in inBlur.value,
            )
        }
    }
}

/** 离当前句 [band] 行的歌词有多亮（逐字浮光另有一套，见 AmllLyrics.kt） */
internal fun lyricAlpha(style: Int, band: Int): Float =
    if (style == 1) when (band) { 0 -> 1f; 1 -> .42f; 2 -> .28f; else -> .18f } else when (band) { 0 -> 1f; 1 -> .5f; 2 -> .36f; else -> .26f }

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
    onCopy: (String, String) -> Unit,
    onSeek: (Long) -> Unit,
    near: Boolean = true,
) {
    val p = c
    val isCur = distBand == 0
    val targetAlpha = if (browsing) (if (isCur) 1f else .7f) else lyricAlpha(LyricPref.style, distBand)
    // 亮度和放大跟着这一行的滚动一起起步、一起停稳，不会字先亮、过一会儿才开始挪
    val a = animateFloatAsState(targetAlpha, lyricSpec(spring<Float>(1f, Anim.stiff(260f))), label = "la")
    val big = animateFloatAsState(if (isCur && !browsing) sMax else 1f, lyricLineSpring(LyricPref.staggerMs, LyricPref.scrollMs).spec(), label = "lz")
    val taps = rememberLyricPress()
    // 模糊图层按行框裁剪：点别的句跳过去时上一句一下子落到模糊的距离，可它还没缩回去，
    // 放大出行框的右边和上下会被切掉一截。等这一行缩回原大小再模糊
    val shrunk by remember { derivedStateOf { big.value <= 1.002f } }
    // 第 2 行起一路模糊到视口边上，不按行数封顶（高窗口能看见十几行）；离视口远的行不建模糊图层
    val blur = UiPref.lyricBlur && !browsing && distBand >= 2 && Plat.impl.liveBlur && shrunk && near
    val room = LyricPref.size.dp
    Box(Modifier.fillMaxWidth()
        .lyricHeadroom(room)
        .graphicsLayer {
            translationY = shift()
            alpha = if (visible()) a.value else 0f
        }
        .padding(top = room, bottom = gapDp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
        val blurMod = if (blur) lyricRowBlur(1.2.dp, line, showTr, centered, barOn, gapDp, big, 1f, taps) {
            if (shift() == 0f) 0f else null
        } else Modifier
        Row(blurMod, verticalAlignment = Alignment.CenterVertically) {
            // 指示条由整页共用的那根画（见上面的 drawBehind），这里只留出位置
            if (barOn) Spacer(Modifier.width(13.dp).height((LyricPref.size * 1.15f).dp))
            Box(Modifier.layout { m, cs -> val pl = m.measure(cs.copy(minWidth = 0, maxWidth = (cs.maxWidth / sMax).toInt().coerceAtLeast(1))); layout(pl.width, pl.height) { pl.place(0, 0) } }
                .graphicsLayer { scaleX = big.value; scaleY = big.value; transformOrigin = TransformOrigin(if (centered) .5f else 0f, .5f) }
                .press(
                    interactionSource = taps, modulateAlpha = true,
                    onLong = { if (line.text.isNotEmpty()) onCopy(if (showTr && line.tr != null) line.text + "\n" + line.tr else line.text, "歌词") }) { onSeek(line.t) }) {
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
        androidx.compose.ui.text.TextStyle(fontSize = LyricPref.size.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(800), fontFamily = Typo.family,
            lineHeight = (LyricPref.size * 1.25f).sp, color = p.k)
    }
    // 刚成为当前句时还没唱的字从整句的亮度慢慢暗到 32%，和放大同一个弹簧；以前一换句就整句先暗一下再亮起来，看着像闪了一下
    val dim = remember(line.t) { Animatable(if (AnimStyle.off) KARAOKE_DIM else 1f) }
    LaunchedEffect(line.t) { dim.animateTo(KARAOKE_DIM, lyricLineSpring(LyricPref.staggerMs, LyricPref.scrollMs).spec()) }
    val litSt = remember(LyricPref.size, Typo.family, p.k) {
        androidx.compose.ui.text.TextStyle(fontSize = LyricPref.size.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(800), fontFamily = Typo.family,
            lineHeight = (LyricPref.size * 1.25f).sp, color = p.k)
    }
    Box {
        androidx.compose.foundation.text.BasicText(line.text, style = dimSt, maxLines = 6, onTextLayout = { lay = it }, modifier = Modifier.graphicsLayer { alpha = dim.value })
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

/** 从第几行起亮度和模糊都不再变：更远的行归成一档，换句时跳过重组 */
internal const val LYRIC_FAR_BAND = 3

/** 歌词列右边留白：放大的当前句已经按放大后的宽度换行，这里只留一点边 */
internal const val LYRIC_END_PAD = 16

/** 歌词列顶部渐隐带的高度（dp）：歌词列上边留白 8dp，渐隐到 10dp 为止，停稳的行不受影响 */
internal const val LYRIC_TOP_FADE = 10

/** 逐字高亮里还没唱到的字的亮度 */
private const val KARAOKE_DIM = .32f
