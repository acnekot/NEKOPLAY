package cc.catsuki.nekoplay

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.cancellation.CancellationException

// ======================= 列表拖动排序：按住三横线上下拖 =======================
// 队列、首页布局、通知栏按钮、混音、VST 插件链共用。拿起时震一下，整行跟着手指走，拖到列表上下边缘自动滚动，松手才真的改顺序。
// 手势挂在列表上而不是行上：拖动中行会换位置、重新组合，挂在行上手势会断。

/** 拖动中的顺序：第 [from] 行暂时排在第 [at] 位；没在拖时两个都是 -1 */
internal data class SortOrder(val from: Int, val at: Int) {
    /** 屏幕上第 [k] 位放的是原来的第几行 */
    fun orig(k: Int): Int = when {
        k == at -> from
        k in from until at -> k + 1
        k in (at + 1)..from -> k - 1
        else -> k
    }

    /** 原来的第 [i] 行现在显示在第几位 */
    fun shown(i: Int): Int = when {
        i == from -> at
        i in (from + 1)..at -> i - 1
        i in at until from -> i + 1
        else -> i
    }

    companion object { val NONE = SortOrder(-1, -1) }
}

/** 一行在列表里的位置：[at] 是显示的第几位，[top] 从列表顶边算 */
internal class SortSlot(val at: Int, val top: Float, val height: Float) { val mid get() = top + height / 2 }

/**
 * 拖着的那行（顶边 [top]，高 [height]，现在排第 [at] 位）该排到第几位：它的边压过哪一行的中线就换过去。
 * 用边对中线、不用中心对边界：行高不一样时（混音的行带着过渡）换过去之后不会马上又换回来；[slack] 防止手指停在线上来回抖。
 */
internal fun sortTarget(slots: List<SortSlot>, at: Int, top: Float, height: Float, slack: Float): Int {
    var to = at
    for (s in slots) {
        if (s.at > at && top + height > s.mid) to = maxOf(to, s.at)
        if (s.at < at && top < s.mid - slack) to = if (to > at) to else minOf(to, s.at)
    }
    return to
}

@Stable internal class DragSort(val ls: LazyListState) {
    private var keys: List<Any> = emptyList()
    private var index: Map<Any, Int>? = null
    private var range: IntRange = IntRange.EMPTY
    private var onMove: (Int, Int) -> Boolean = { _, _ -> false }
    internal var haptic: HapticFeedback? = null
    internal var slack = 0f
    internal var edge = 0f

    /** 拿起时的那份顺序；松手后还留着，等新顺序传过来再放开，中间不会闪回旧顺序 */
    private var base by mutableStateOf<List<Any>?>(null)
    private var moving by mutableStateOf(SortOrder.NONE)

    /** 拿着的（或刚放下还在归位的）那一行 */
    internal var held by mutableStateOf<Any?>(null); private set
    internal var dragging by mutableStateOf(false); private set
    internal var drops by mutableIntStateOf(0); private set
    private var top by mutableFloatStateOf(0f)
    private var rest by mutableFloatStateOf(0f)
    private var height = 0f
    private var grab = 0f
    private var downY = 0f
    private var y = 0f

    /** 手柄先收到按下，把行号放在这里，外层列表的手势接着拿走 */
    internal var armed = -1

    /** 能不能排：一行都没有、只有一行，或者现在不允许排 */
    var enabled by mutableStateOf(false); private set
    internal val waiting get() = base != null && !dragging

    internal fun update(keys: List<Any>, range: IntRange, onMove: (Int, Int) -> Boolean) {
        if (keys !== this.keys) { this.keys = keys; index = null }
        this.range = range; this.onMove = onMove
        val on = range.last > range.first
        if (on != enabled) enabled = on
    }

    /** [keys] 还是拿起时那份就按拖动中的顺序显示，已经换过了就照实显示 */
    internal fun order(keys: List<Any>): SortOrder = if (base.let { it != null && (it === keys || it == keys) }) moving else SortOrder.NONE

    /** 顺序已经变了（松手后的新顺序到了，或者拖到一半列表被别处改了）：收掉拖动中的样子 */
    internal fun settle() {
        val b = base ?: return
        if (b === keys || b == keys) return
        if (dragging) { dragging = false; held = null }
        reset()
    }
    internal fun reset() { base = null; moving = SortOrder.NONE }

    private fun slots(): List<Pair<Int, SortSlot>> {
        val idx = index ?: HashMap<Any, Int>(keys.size * 2).also { m -> keys.forEachIndexed { i, k -> m[k] = i }; index = m }
        val info = ls.layoutInfo
        return info.visibleItemsInfo.mapNotNull { v -> idx[v.key]?.let { v.index to SortSlot(moving.shown(it), (v.offset - info.viewportStartOffset).toFloat(), v.size.toFloat()) } }
    }
    private fun slotTop(): Float? = ls.layoutInfo.let { info -> info.visibleItemsInfo.firstOrNull { it.key == held }?.let { (it.offset - info.viewportStartOffset).toFloat() } }

    internal fun pick(i: Int, at: Float): Boolean {
        if (!enabled || base != null || i !in range) return false
        val key = keys.getOrNull(i) ?: return false
        val info = ls.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return false
        base = keys; moving = SortOrder(i, i); held = key
        top = (row.offset - info.viewportStartOffset).toFloat(); height = row.size.toFloat()
        downY = at; y = at; grab = at - top; dragging = true
        haptic?.performHapticFeedback(HapticFeedbackType.LongPress)
        return true
    }

    internal fun drag(to: Float) {
        if (!dragging) return
        y = to
        top = (to - grab).coerceIn(0f, (ls.layoutInfo.viewportSize.height - height).coerceAtLeast(0f))
        sync()
    }

    private fun sync() {
        val seen = slots()
        // 刚换过位、列表还没重新排版时，行号和显示位置对不上：等下一帧
        val lead = seen.map { (lazy, s) -> lazy - s.at }.distinct().singleOrNull() ?: return
        val at = moving.at
        val to = sortTarget(seen.map { it.second }.filter { it.at in range }, at, top, height, slack)
        if (to == at) return
        // 列表按第一行的 key 记滚动位置：换位的正好是第一行时，不按住它会跟着那一行跳走
        val first = ls.firstVisibleItemIndex; val off = ls.firstVisibleItemScrollOffset
        moving = moving.copy(at = to)
        if (first - lead in minOf(at, to)..maxOf(at, to)) ls.requestScrollToItem(first, off)
    }

    /** 松手。[commit] 为 false（手势被打断）时放回原处 */
    internal fun drop(commit: Boolean) {
        if (!dragging) return
        val (from, at) = moving
        dragging = false
        val moved = commit && from != at && onMove(from, at)
        rest = if (moved || from == at) slotTop()?.let { top - it } ?: 0f else 0f
        if (!moved) reset()
        drops++
    }

    /** 不拖，直接挪一位（读屏软件用） */
    internal fun step(i: Int, d: Int): Boolean = base == null && i in range && i + d in range && onMove(i, i + d)

    /** 拿着的那行相对自己那格偏多少 */
    internal fun shift(): Float = if (dragging) slotTop()?.let { top - it } ?: 0f else rest

    internal suspend fun autoScroll() {
        ls.stopScroll()
        var last = 0L
        while (dragging) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, .05f)
            last = now
            val v = speed() * dt
            // 拖着的时候又滚了滚轮：这一帧让给滚轮，接着跟
            if (v != 0f) try { ls.scrollBy(v) } catch (_: CancellationException) { currentCoroutineContext().ensureActive() }
            if (dragging) sync()
        }
    }

    /** 离上下边缘越近滚得越快，最快一秒约 12 行；往边缘那头挪了才滚，免得边上那行一拿起就跑 */
    private fun speed(): Float {
        if (edge <= 0f) return 0f
        val h = ls.layoutInfo.viewportSize.height
        return edge * 12f * when {
            y < edge && y < downY - slack -> -((edge - y) / edge).coerceAtMost(1f)
            y > h - edge && y > downY + slack -> ((y - h + edge) / edge).coerceAtMost(1f)
            else -> 0f
        }
    }

    internal suspend fun land() {
        if (rest != 0f) animate(rest, 0f, animationSpec = Motion.quick()) { v, _ -> rest = v }
        rest = 0f
        if (!dragging) held = null
    }
}

/**
 * [keys] 是列表里能排的各行的 key（要和真实顺序一致、不重复），[range] 是其中能挪的那一段，给空的就不能排。
 * [onMove] 把第 from 行挪到第 to 行，没挪成返回 false。列表上挂 [dragSort]，行用 [sortItems] 放，行里放 [SortHandle]。
 */
@Composable internal fun rememberDragSort(ls: LazyListState, keys: List<Any>, range: IntRange = keys.indices, onMove: (Int, Int) -> Boolean): DragSort {
    val s = remember(ls) { DragSort(ls) }
    s.haptic = LocalHapticFeedback.current
    with(LocalDensity.current) { s.slack = 6.dp.toPx(); s.edge = 64.dp.toPx() }
    s.update(keys, range, onMove)
    SideEffect { s.settle() }
    if (s.dragging) LaunchedEffect(s) { s.autoScroll() }
    if (s.drops > 0) LaunchedEffect(s, s.drops) { s.land() }
    // 新顺序一直没来（控制别的设备、对方没理）：退回真实的顺序
    if (s.waiting) LaunchedEffect(s) { delay(SORT_WAIT_MS); s.reset() }
    return s
}

private const val SORT_WAIT_MS = 3_000L

/** 挂在 LazyColumn 上：手柄按下后由它接管整个拖动，列表和外面的下拉手势都收不到 */
internal fun Modifier.dragSort(s: DragSort): Modifier = pointerInput(s) {
    awaitEachGesture {
        s.armed = -1
        val down = awaitFirstDown(requireUnconsumed = false)
        val i = s.armed
        s.armed = -1
        if (i < 0 || !s.pick(i, down.position.y)) return@awaitEachGesture
        var done = false
        try {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                s.drag(ch.position.y)
                e.changes.forEach { it.consume() }
                if (!ch.pressed) { done = true; break }
            }
        } finally { s.drop(done) }
    }
}

/** 能排的那几行：[row] 收到的是显示的第几位和真实的第几行。[range] 要和给 [rememberDragSort] 的同一段或者包着它 */
internal fun LazyListScope.sortItems(
    s: DragSort, keys: List<Any>, range: IntRange = keys.indices, contentType: Any? = null, bg: Color = Color.Transparent,
    row: @Composable LazyItemScope.(at: Int, i: Int) -> Unit,
) {
    val o = s.order(keys)
    items((range.last - range.first + 1).coerceAtLeast(0), key = { keys[o.orig(range.first + it)] }, contentType = { contentType }) { k ->
        val at = range.first + k
        val i = o.orig(at)
        // 拿着的那行比列表底色亮一点，看得出是哪行被拿起来了
        Box(sortSlot(s, keys[i], c.k.copy(alpha = .08f).compositeOver(bg))) { row(at, i) }
    }
}

/** 拿着的那行浮在上面跟手指走，别的行让位时滑过去 */
private fun LazyItemScope.sortSlot(s: DragSort, key: Any, bg: Color): Modifier = when {
    s.held == key -> Modifier.zIndex(1f).graphicsLayer { translationY = s.shift() }.background(bg)
    !s.enabled || AnimStyle.off -> Modifier
    else -> Modifier.animateItem(fadeInSpec = null, placementSpec = Motion.standard(), fadeOutSpec = null)
}

/** 三横线手柄，[i] 是真实的第几行。读屏软件没法拖，给「上移」「下移」两个动作 */
@Composable internal fun SortHandle(s: DragSort, i: Int, color: Color = c.s, width: Dp = 40.dp, height: Dp = 44.dp) {
    if (!s.enabled) return
    val what = tr("拖动排序"); val up = tr("上移"); val down = tr("下移")
    Box(
        Modifier.size(width, height).pointerInput(s, i) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false)
                if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                s.armed = i
                d.consume()
            }
        }.semantics {
            contentDescription = what
            customActions = listOf(CustomAccessibilityAction(up) { s.step(i, -1) }, CustomAccessibilityAction(down) { s.step(i, 1) })
        },
        contentAlignment = Alignment.Center,
    ) { NIcon(NIcons.queue, 20.dp, color) }
}
