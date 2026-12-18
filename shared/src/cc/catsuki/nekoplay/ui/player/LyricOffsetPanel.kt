package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

/** 歌词偏移的调节范围（毫秒）：再大多半是歌词本身对错了歌 */
const val LYRIC_OFFSET_MAX = 10_000L
/** 刻度尺上一小格是 0.1 秒 */
private const val TICK_MS = 100L

/** 偏移读数：+0.3 / −1.2 / 0.0（负号用真正的减号，和加号一样宽） */
fun offsetText(ms: Long): String = (if (ms > 0) "+" else if (ms < 0) "−" else "") + "%.1f".format(abs(ms) / 1000f)

/**
 * 歌词偏移面板：大读数 + 当前三句歌词实时预览 + 可拖的刻度尺 + 四个微调键。
 * 刻度尺往左拖 = 歌词提前、往右拖 = 推后（拖的是尺子，中间红针不动）；拖动中尺子跟手画，松手吸到 0.1 秒。
 * 尺子的位置只在绘制阶段读，拖动全程不重组。
 */
@Composable fun LyricOffsetPanel(t: Track) {
    val p = c
    val ms = LyricOffset.song(t.id)
    fun put(v: Long) = LyricOffset.set(t.id, v.coerceIn(-LYRIC_OFFSET_MAX, LYRIC_OFFSET_MAX))
    Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE)) {
        OffsetReadout(ms) { put(0) }
        Spacer(Modifier.height(14.dp))
        OffsetLyricPreview(t, ms)
        Spacer(Modifier.height(16.dp))
        OffsetRuler(ms, ::put)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-500L, -100L, 100L, 500L).forEach { d -> NudgeKey(d, Modifier.weight(1f)) { put(ms + d) } }
        }
        Spacer(Modifier.height(10.dp))
        T(tr("只记这首歌；歌词比歌慢就提前，比歌快就推后"), Fs.META, p.s, lines = 2)
        Spacer(Modifier.height(6.dp))
    }
}

/** 大号读数：数字换值时上下滚一下（变大往上、变小往下），右边一个状态标签和归零 */
@Composable private fun OffsetReadout(ms: Long, onReset: () -> Unit) {
    val p = c
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            NavLabel("LYRIC OFFSET")
            Row(verticalAlignment = Alignment.Bottom) {
                AnimatedContent(ms, transitionSpec = {
                    if (AnimStyle.off) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
                    else {
                        val up = targetState > initialState
                        (slideInVertically(Motion.standard()) { if (up) it / 2 else -it / 2 } + fadeIn(Motion.standard())) togetherWith
                            (slideOutVertically(Motion.quick()) { if (up) -it / 2 else it / 2 } + fadeOut(Motion.quick()))
                    }
                }, label = "offNum") { v ->
                    T(offsetText(v), Fs.DISPLAY, if (v == 0L) p.k else p.p, 800, mono = true, ls = -.02f)
                }
                Spacer(Modifier.width(6.dp))
                T("s", Fs.TITLE, p.s, 700, mono = true, modifier = Modifier.padding(bottom = 9.dp))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            val state = when { ms > 0 -> "歌词提前"; ms < 0 -> "歌词推后"; else -> "未偏移" }
            Box(Modifier.background(if (ms == 0L) p.l1 else p.p).padding(horizontal = 8.dp, vertical = 3.dp)) {
                T(tr(state), Fs.META, if (ms == 0L) p.s else Color.White, 700, ls = .04f)
            }
            Box(Modifier.height(Sz.HIT), contentAlignment = Alignment.BottomEnd) {
                if (ms != 0L) SmallBtn("归零", icon = NIcons.close, hit = false, onClick = onReset)
            }
        }
    }
}

/** 预览：按「现在的进度 + 偏移」取前一句 / 这一句 / 后一句，拖尺子时这一句跟着换 */
@Composable private fun OffsetLyricPreview(t: Track, ms: Long) {
    val p = c
    val lines by rememberLyricLines(t.id)
    val l = lines
    val total = ms + AudioOut.lyricMs
    val cur by remember(l, total) {
        Now.position.let { pos -> kotlinx.coroutines.flow.flow { pos.collect { emit(if (l.isNullOrEmpty()) -1 else Lrc.indexAt(l, it + total)) } }.distinctUntilChanged() }
    }.collectAsState(if (l.isNullOrEmpty()) -1 else Lrc.indexAt(l, Now.position.value + total))
    Column(Modifier.fillMaxWidth().background(p.l1).padding(horizontal = 14.dp, vertical = 12.dp).heightIn(min = 76.dp), verticalArrangement = Arrangement.Center) {
        if (l.isNullOrEmpty()) {
            Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) { T(if (l == null) "LOADING" else "NO LYRICS", 12, p.s, mono = true, ls = .08f) }
            return@Column
        }
        fun at(i: Int) = l.getOrNull(i)?.text?.ifBlank { "♪" }
        T(at(cur - 1) ?: " ", Fs.SUB, p.s.copy(alpha = .7f), lines = 1)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(18.dp).background(p.p))
            Spacer(Modifier.width(8.dp))
            AnimatedContent(cur, transitionSpec = {
                if (AnimStyle.off) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
                else (slideInVertically(Motion.standard()) { it / 3 } + fadeIn(Motion.standard())) togetherWith fadeOut(Motion.quick())
            }, label = "offLine") { i -> T(at(i) ?: "…", Fs.TITLE, p.k, 800, lines = 1) }
        }
        Spacer(Modifier.height(4.dp))
        T(at(cur + 1) ?: " ", Fs.SUB, p.s.copy(alpha = .7f), lines = 1)
    }
}

/**
 * 刻度尺：一小格 0.1 秒、0.5 秒中刻度、整秒长刻度带数字；中间红针是当前值，0 到当前值之间铺一层主色。
 * 左右两头渐隐；点尺子左半边 / 右半边各挪 0.1 秒。
 */
@Composable private fun OffsetRuler(ms: Long, onChange: (Long) -> Unit) {
    val p = c
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val shown = remember { Animatable(ms.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(ms)
    val latestChange by rememberUpdatedState(onChange)
    LaunchedEffect(ms, dragging) {
        if (dragging) return@LaunchedEffect
        if (AnimStyle.off) shown.snapTo(ms.toFloat()) else shown.animateTo(ms.toFloat(), spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow))
    }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = p.s, fontSize = 10.sp, fontFamily = Mono, fontWeight = FontWeight(700))
    val gap = 9.dp
    Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(64.dp).pointerInput(Unit) {
            val step = gap.toPx()
            var raw = 0f
            detectHorizontalDragGestures(
                onDragStart = { raw = latest.toFloat(); dragging = true },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false },
            ) { ch, dx ->
                ch.consume()
                // 拖的是尺子：手指往左，右边更大的刻度移到针下
                raw = (raw - dx / step * TICK_MS).coerceIn(-LYRIC_OFFSET_MAX.toFloat(), LYRIC_OFFSET_MAX.toFloat())
                scope.launch { shown.snapTo(raw) }
                val snapped = (raw / TICK_MS).roundToLong() * TICK_MS
                if (snapped != latest) { latestChange(snapped); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            }
        }.pointerInput(Unit) {
            detectTapGestures { o -> latestChange(latest + if (o.x < size.width / 2f) -TICK_MS else TICK_MS) }
        }) {
            val step = gap.toPx()
            val cx = size.width / 2f
            val v = shown.value
            val base = size.height - 1.dp.toPx()
            // 0 到当前值之间的主色带
            val zeroX = cx - v / TICK_MS * step
            if (abs(v) > 1f) drawRect(p.p.copy(alpha = .16f), Offset(minOf(zeroX, cx), 18.dp.toPx()), Size(abs(cx - zeroX), base - 18.dp.toPx()))
            val half = (cx / step).toInt() + 2
            val first = ((v / TICK_MS).toLong() - half)
            for (k in first..(first + half * 2)) {
                val x = cx + (k * TICK_MS - v) / TICK_MS * step
                if (x < -step || x > size.width + step) continue
                val major = k % 10 == 0L
                val mid = !major && k % 5 == 0L
                val h = when { major -> 22.dp.toPx(); mid -> 14.dp.toPx(); else -> 8.dp.toPx() }
                val col = if (k == 0L) p.k else if (major) p.k.copy(alpha = .7f) else p.s.copy(alpha = .55f)
                drawRect(col, Offset(x - .5.dp.toPx(), base - h), Size(if (major) 1.5.dp.toPx() else 1.dp.toPx(), h))
                if (major) {
                    val s = k / 10
                    val txt = if (s == 0L) "0" else (if (s > 0) "+" else "−") + abs(s)
                    val m = measurer.measure(txt, labelStyle.copy(color = if (k == 0L) p.k else p.s))
                    drawText(m, topLeft = Offset(x - m.size.width / 2f, base - h - 4.dp.toPx() - m.size.height))
                }
            }
            drawRect(p.l1, Offset(0f, base), Size(size.width, 1.dp.toPx()))
            // 两头渐隐
            val fade = 48.dp.toPx()
            drawRect(Brush.horizontalGradient(listOf(p.sheet, p.sheet.copy(alpha = 0f)), 0f, fade), size = Size(fade, size.height))
            drawRect(Brush.horizontalGradient(listOf(p.sheet.copy(alpha = 0f), p.sheet), size.width - fade, size.width), Offset(size.width - fade, 0f), Size(fade, size.height))
            // 中间的针：顶上一个小三角
            drawRect(p.p, Offset(cx - 1.dp.toPx(), 6.dp.toPx()), Size(2.dp.toPx(), base - 6.dp.toPx()))
            val tri = Path().apply {
                moveTo(cx - 6.dp.toPx(), 0f); lineTo(cx + 6.dp.toPx(), 0f); lineTo(cx, 8.dp.toPx()); close()
            }
            drawPath(tri, p.p)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NIcon(NIcons.back, 11.dp, p.s); Spacer(Modifier.width(4.dp)); T(tr("推后"), Fs.META, p.s, 700)
            Spacer(Modifier.weight(1f))
            T(tr("拖动刻度"), Fs.META, p.s.copy(alpha = .7f), mono = false)
            Spacer(Modifier.weight(1f))
            T(tr("提前"), Fs.META, p.s, 700); Spacer(Modifier.width(4.dp)); NIcon(NIcons.chevronRight, 11.dp, p.s)
        }
    }
}

/** 微调键：44 高的线框方块，大号等宽数字，下面一行小字说明方向 */
@Composable private fun NudgeKey(d: Long, modifier: Modifier, onClick: () -> Unit) {
    val p = c
    Column(modifier.press(.96f, haptic = true, onClick = onClick).height(52.dp).nbf(1.dp, p.k),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        T(offsetText(d), Fs.BODY, p.k, 800, mono = true)
        T(tr(if (d > 0) "提前" else "推后"), Fs.TAG, p.s, 700)
    }
}

/**
 * 小号加减器（AirPlay 设备微调用）：[ − ] 读数 [ + ]，一个线框里三段，和歌词偏移面板一个读法。
 * step 是一次挪多少毫秒；正数 = 歌词提前。
 */
@Composable fun OffsetStepper(ms: Long, step: Long, max: Long, zeroLabel: String, onChange: (Long) -> Unit) {
    val p = c
    Row(Modifier.height(36.dp).nbf(1.dp, p.k), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(40.dp).fillMaxHeight().press(.96f, haptic = true) { onChange((ms - step).coerceIn(-max, max)) }, contentAlignment = Alignment.Center) {
            T("−", Fs.TITLE, p.k, 700, mono = true)
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(p.k))
        Box(Modifier.widthIn(min = 96.dp).fillMaxHeight().padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            if (ms == 0L) T(tr(zeroLabel), Fs.META, p.s, 700)
            else T(offsetText(ms) + " s", Fs.SUB, p.p, 800, mono = true)
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(p.k))
        Box(Modifier.width(40.dp).fillMaxHeight().press(.96f, haptic = true) { onChange((ms + step).coerceIn(-max, max)) }, contentAlignment = Alignment.Center) {
            T("+", Fs.TITLE, p.k, 700, mono = true)
        }
    }
}
