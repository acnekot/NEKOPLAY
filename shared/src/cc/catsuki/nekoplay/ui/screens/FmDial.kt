package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// 私人 FM 电台模式拨轮：平时标题旁只有一个小把手写着当前模式；
// 按住把手不松手，拨轮在把手位置展开，手指上下滑逐档切换（每过一档轻震一下、松手吸到最近一档并换模式），然后自动收起。
// 轻点把手也能展开，点一档换过去；一会儿不动自动收起，点拨轮外面也收起。电脑上在把手或拨轮上滚滚轮一格换一档。

/** 一档的高度 */
internal val FM_DIAL_ITEM = 40.dp
/** 拨轮一次露出几档（单数，当前档在正中间） */
internal const val FM_DIAL_ROWS = 5

/** 拨轮的状态：FmPage 里 remember 一个，把手和浮在页面上的拨轮共用 */
@Stable internal class FmDialState(private val scope: CoroutineScope) {
    var open by mutableStateOf(false); private set
    /** 按住拖动中（这时拨轮跟手、不自动收起） */
    var grabbed by mutableStateOf(false); private set
    /** 把手和页面最外层在窗口里的位置，拨轮按两者的差摆在把手上 */
    var anchor by mutableStateOf(Rect.Zero)
    var root by mutableStateOf(Offset.Zero)
    /** 转到第几档，拖动中是小数 */
    val pos = Animatable(0f)
    var count = 0
    /** 选定一档以后做什么（换模式） */
    var commit: (Int) -> Unit = {}
    private var hideJob: Job? = null
    private var commitJob: Job? = null

    /** 立刻挪到 [v]（不等下一帧，紧接着的拖动读到的就是新位置） */
    private fun snap(v: Float) { scope.launch(start = CoroutineStart.UNDISPATCHED) { pos.snapTo(v) } }

    /** 当前停在（或拖动中最靠近）的那一档 */
    val index get() = pos.value.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

    fun show(at: Int) {
        hideJob?.cancel()
        if (!open) snap(at.toFloat())
        open = true
    }

    fun close() { hideJob?.cancel(); grabbed = false; open = false }

    /** 过 [ms] 毫秒没动静就收起 */
    fun autoHide(ms: Long = 2600) { hideJob?.cancel(); hideJob = scope.launch { delay(ms); if (!grabbed) open = false } }

    /** 按住把手：拨轮展开、开始跟手 */
    fun grab(at: Int, h: HapticFeedback) {
        commitJob?.cancel()
        show(at); grabbed = true
        h.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    /** 手指上下挪了 [dy] 像素：往上推档位往后走、往下拉往前走（和滚轮一样），两头有点阻尼；越过一档轻震 */
    fun dragBy(dy: Float, itemPx: Float, h: HapticFeedback) {
        val before = index
        val raw = pos.value - dy / itemPx
        val max = (count - 1).toFloat()
        val v = when {
            raw < 0f -> raw * .35f
            raw > max -> max + (raw - max) * .35f
            else -> raw
        }.coerceIn(-.6f, max + .6f)
        snap(v)
        if (fmDialIndex(v, count) != before) h.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    /** 松手：换成最近那一档，拨轮吸过去，停一下再收起 */
    fun release() {
        grabbed = false
        val i = index
        commit(i)
        scope.launch {
            pos.animateTo(i.toFloat(), spring(.75f, 500f))
            delay(380); if (!grabbed) open = false
        }
    }

    /** 点拨轮里的一档 */
    fun pick(i: Int) {
        hideJob?.cancel()
        commit(i)
        scope.launch { pos.animateTo(i.toFloat(), spring(.8f, 420f)); delay(320); if (!grabbed) open = false }
    }

    /** 滚轮一格：挪一档，停下来 0.7 秒再换模式（连滚几格只换一次） */
    fun wheel(step: Int, h: HapticFeedback) {
        if (step == 0 || count == 0) return
        if (!open) show(index)
        val to = (fmDialIndex(pos.targetValue, count) + step).coerceIn(0, count - 1)
        if (to == fmDialIndex(pos.targetValue, count)) return
        h.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch { pos.animateTo(to.toFloat(), spring(.8f, 520f)) }
        commitJob?.cancel()
        commitJob = scope.launch { delay(700); commit(to); delay(500); if (!grabbed) open = false }
        hideJob?.cancel()
    }
}

/** 拨轮位置对应哪一档 */
internal fun fmDialIndex(pos: Float, count: Int) = pos.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

/** 测试取用：最近一个 FM 页的拨轮 */
internal var fmDialLast: FmDialState? = null

@Composable internal fun rememberFmDial(modes: List<FmMode>): FmDialState {
    val scope = rememberCoroutineScope()
    val dial = remember { FmDialState(scope) }
    dial.count = modes.size
    dial.commit = { i -> modes.getOrNull(i)?.let { FmModes.choose(it.id) } }
    fmDialLast = dial
    return dial
}

/** 拨轮把手：标题旁的小块，写着当前模式，右边一对上下小箭头 */
@Composable internal fun FmModeKnob(modes: List<FmMode>, dial: FmDialState) {
    val p = c
    val h = LocalHapticFeedback.current
    val d = LocalDensity.current
    val itemPx = with(d) { FM_DIAL_ITEM.toPx() }
    val curIdx = modes.indexOfFirst { it.id == FmModes.current }.coerceAtLeast(0)
    // 拨轮开着时把手跟着拨轮显示正转到的那一档
    val shown = if (dial.open) modes.getOrNull(dial.index) else modes.getOrNull(curIdx)
    val lit = dial.open
    Row(
        Modifier.height(30.dp)
            .onGloballyPositioned { dial.anchor = it.boundsInRoot() }
            .background(if (lit) p.k else p.k.copy(alpha = .08f))
            .nbf(1.dp, p.k)
            .pointerInput(modes) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val lp = awaitLongPressOrCancellation(down.id)
                    if (lp == null) {
                        // 没按够久就松开：当作轻点，展开 / 收起
                        if (currentEvent.changes.all { it.changedToUp() }) {
                            if (dial.open) dial.close() else { dial.show(curIdx); dial.autoHide() }
                        }
                        return@awaitEachGesture
                    }
                    dial.grab(curIdx, h)
                    lp.consume()
                    drag(lp.id) { ch -> dial.dragBy(ch.positionChange().y, itemPx, h); ch.consume() }
                    dial.release()
                }
            }
            .fmWheel(dial)
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(shown?.name ?: "", Fs.TAG, if (lit) p.page else p.k, 800, lines = 1)
        Spacer(Modifier.width(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy((-3).dp)) {
            NIcon(NIcons.up, 9.dp, if (lit) p.page else p.s)
            NIcon(NIcons.down, 9.dp, if (lit) p.page else p.s)
        }
    }
}

/** 鼠标滚轮一格换一档 */
private fun Modifier.fmWheel(dial: FmDialState): Modifier = composed {
    val h = LocalHapticFeedback.current
    pointerInput(dial) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent()
                if (ev.type == PointerEventType.Scroll) {
                    val dy = ev.changes.fold(0f) { a, ch -> a + ch.scrollDelta.y }
                    if (dy != 0f) { ev.changes.forEach { it.consume() }; dial.wheel(if (dy > 0) 1 else -1, h) }
                }
            }
        }
    }
}

/**
 * 浮在 FM 页上的拨轮：当前档对准把手，上下各露两档，越远越淡、越小、像鼓面一样往后倒。
 * 放在 FmPage 最外层 Box 的最后，盖在别的东西上面；展开时点外面收起。
 */
@Composable internal fun BoxScope.FmDialOverlay(modes: List<FmMode>, dial: FmDialState) {
    val vis by animateFloatAsState(if (dial.open) 1f else 0f, if (AnimStyle.off) tween(0) else tween(if (dial.open) 160 else 220), label = "fmDial")
    if (vis <= 0f || modes.isEmpty()) return
    val p = c
    val d = LocalDensity.current
    val item = FM_DIAL_ITEM
    val half = FM_DIAL_ROWS / 2
    val panelW = maxOf(with(d) { dial.anchor.width.toDp() }, 148.dp)
    val rel = dial.anchor.topLeft - dial.root
    val x = with(d) { rel.x.toDp() }
    // 当前档那一行始终对准把手；把手离页面顶上太近时上面少露几档，不把整块往下推歪
    val knobC = with(d) { (rel.y + dial.anchor.height / 2f).toDp() }
    val top = (knobC - item * (half + .5f)).coerceAtLeast(4.dp)
    val panelH = knobC + item * (half + .5f) - top
    val line = knobC - top
    val curId = FmModes.current
    // 点在拨轮外面：收起（按住拖动时手指在把手上，这层不会抢）
    if (dial.open && !dial.grabbed) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dial.close() } })
    Box(
        Modifier.offset { IntOffset(x.roundToPx(), top.roundToPx()) }.size(panelW, panelH)
            .graphicsLayer {
                alpha = vis
                // 从把手那一行往上下展开
                transformOrigin = TransformOrigin(.5f, (line / panelH).coerceIn(0f, 1f))
                scaleY = .35f + .65f * vis
                shadowElevation = 18f * vis
            }
            .background(p.pop).nbf(1.dp, p.k).clipToBounds()
            .fmWheel(dial),
    ) {
        // 当前档的底色条和左边强调色竖线
        Box(Modifier.offset(y = line - item / 2).fillMaxWidth().height(item).background(p.k.copy(alpha = .1f)))
        Box(Modifier.offset(y = line - item / 2).width(3.dp).height(item).background(p.p))
        val pos = dial.pos.value
        modes.forEachIndexed { i, m ->
            val dist = i - pos
            if (abs(dist) > half + .9f) return@forEachIndexed
            val k = (abs(dist) / (half + .5f)).coerceIn(0f, 1f)
            Box(
                Modifier.offset(y = line - item / 2).fillMaxWidth().height(item)
                    .graphicsLayer {
                        translationY = dist * item.toPx()
                        alpha = 1f - .75f * k
                        val sc = 1f - .16f * k
                        scaleX = sc; scaleY = sc
                        rotationX = -dist * 16f
                        cameraDistance = 12f * density
                    }
                    .pointerInput(i, dial.grabbed) { if (!dial.grabbed) detectTapGestures { dial.pick(i) } },
                contentAlignment = Alignment.CenterStart,
            ) {
                val on = abs(dist) < .5f
                Row(Modifier.padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(m.name, if (on) Fs.BODY else Fs.SUB, p.k, if (on) 800 else 500, lines = 1, modifier = Modifier.weight(1f))
                    if (m.id == curId) Box(Modifier.size(6.dp).background(p.p))
                }
            }
        }
        // 上下两头淡出
        val edge = p.pop
        val topFade = minOf(item, line - item / 2)
        if (topFade > 2.dp) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(topFade).background(Brush.verticalGradient(listOf(edge, edge.copy(alpha = 0f)))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(item).background(Brush.verticalGradient(listOf(edge.copy(alpha = 0f), edge))))
    }
}
