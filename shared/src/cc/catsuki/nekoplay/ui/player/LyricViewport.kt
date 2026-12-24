package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** 未见过的行只保存预估高度。实测新行时固定视口里的基准句，补齐上方行高时画面不跳。 */
internal class LyricRows(size: Int, estimate: Int) {
    private val heights = IntArray(size) { estimate }
    val tops = FloatArray(size) { it * estimate.toFloat() }

    fun lineHeight(i: Int, gap: Float): Float = heights[i] - gap

    fun indexAt(y: Float): Int {
        // 找到顶部坐标不大于 y 的最后一行。直接查数组，兼容 Kotlin/Native。
        var lo = 0
        var hi = tops.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (tops[mid] <= y) lo = mid + 1 else hi = mid
        }
        return (lo - 1).coerceAtLeast(0)
    }

    fun resize(i: Int, height: Int): Boolean {
        if (heights[i] == height) return false
        heights[i] = height
        return true
    }

    fun align(pivot: Int) {
        for (i in pivot - 1 downTo 0) tops[i] = tops[i + 1] - heights[i]
        for (i in pivot + 1 until tops.size) tops[i] = tops[i - 1] + heights[i - 1]
    }
}

@Composable internal fun rememberLyricRows(lines: List<LyricLine>): LyricRows {
    val estimate = with(LocalDensity.current) { (LyricPref.size * 1.3f + LyricPref.gap).dp.roundToPx() }
    return remember(lines) { LyricRows(lines.size, estimate.coerceAtLeast(1)) }
}

/** 只排可见区和换句需要的相邻行。逐帧的弹簧和拖动位移仍在各行的绘制层读取。 */
@Composable internal fun LyricViewport(
    rows: LyricRows,
    current: Int,
    scroll: LyricScroll,
    manual: State<Float>,
    ready: State<Boolean>,
    viewport: Float,
    modifier: Modifier,
    onMeasured: (Boolean) -> Unit,
    line: @Composable (Int) -> Unit,
) {
    val tops = rows.tops
    if (tops.isEmpty()) return
    // 动画起点还在封面上。先让播放页量好歌词区，下一帧再按真实高度排歌词。
    if (viewport <= 0f && !AnimStyle.off && LocalPlayerLyrics.current?.showing?.value == false) return
    val focus = current.coerceIn(tops.indices)
    val pivot by remember(rows, focus, scroll, manual, viewport, ready) {
        derivedStateOf {
            val shift = scroll[focus] + manual.value
            // 跳转刚发生时仍显示旧位置。等滚动器接到目标再切换可见窗口。
            if (!ready.value || viewport <= 0f || (manual.value == 0f && tops[focus] + shift in -viewport * .2f..viewport)) focus
            else rows.indexAt(viewport * .5f - shift)
        }
    }
    // 靠上停靠时，大部分可见行都在当前句下方。拖动或跨段跳转时仍留出整段滚动的余量。
    val dock = when (LyricPref.anchor) { 2 -> .3f; 3 -> .5f; else -> 0f }
    val compact by remember(rows, focus, scroll, manual, viewport, ready, dock) {
        val band = (dock - .1f) * viewport..(dock + .2f) * viewport
        derivedStateOf {
            !ready.value || (manual.value == 0f && tops[focus] + scroll[focus] in band)
        }
    }
    // 按行高表的身份区分歌曲，切换时清空复用槽，不遍历整份歌词。
    key(rows) {
        SubcomposeLayout(modifier) { cs ->
            val rowConstraints = cs.copy(minHeight = 0, maxHeight = Constraints.Infinity)
            val anchor = pivot
            val height = cs.maxHeight
            val places = mutableListOf<Pair<Int, Placeable>>()
            var changed = false
            fun measure(i: Int): Int {
                val p = subcompose(i) { line(i) }.single().measure(rowConstraints)
                places.add(i to p)
                if (rows.resize(i, p.height)) changed = true
                return p.height
            }
            val aboveLimit = height * (if (compact) dock + .2f else .8f)
            val belowLimit = height * (if (compact) 1.1f - dock else 1.35f)
            var above = 0
            var first = anchor
            while (first > 0 && (above < aboveLimit || first > anchor - 2)) above += measure(--first)
            var below = 0
            var end = anchor
            while (end < tops.size && (below < belowLimit || end < anchor + 2)) below += measure(end++)
            if (changed) rows.align(anchor)
            // 完成标记和行高版本只用于通知滚动器，不能让本次测量订阅自己的结果。
            Snapshot.withoutReadObservation { onMeasured(changed) }
            layout(cs.maxWidth, height) {
                for ((i, p) in places) p.place(0, tops[i].roundToInt())
            }
        }
    }
}

/**
 * 要建模糊图层的行：视口内的，加上上下各 [LYRIC_BLUR_MARGIN] 屏的余量。
 * 余量比 [LyricViewport] 停稳时预排的范围大，新行一排进来就带着模糊，不会滚到边上才突然变糊；
 * 只有跨段跳转时多排的远处行落在外面。[shift] 是当前句的滚动位移，[above] 是歌词列上方也看得见的高度。
 */
internal fun lyricBlurRows(rows: LyricRows, shift: Float, viewport: Float, above: Int): IntRange {
    if (viewport <= 0f) return rows.tops.indices
    val margin = viewport * LYRIC_BLUR_MARGIN
    return rows.indexAt(-above - margin - shift)..rows.indexAt(viewport + margin - shift)
}

/** 滚动时整页每帧只按当前句的位移算一次，范围没变就不重组任何一行。行高量准后 [measured] 变化，范围跟着更新 */
@Composable internal fun rememberLyricBlurRows(
    rows: LyricRows, current: Int, scroll: LyricScroll, manual: State<Float>, viewport: Float, above: Int, measured: () -> Int,
): State<IntRange> {
    val focus = rememberUpdatedState(current)
    val view = rememberUpdatedState(viewport)
    val head = rememberUpdatedState(above)
    return remember(rows, scroll) {
        derivedStateOf {
            measured()
            if (rows.tops.isEmpty()) IntRange.EMPTY
            else lyricBlurRows(rows, scroll[focus.value.coerceIn(rows.tops.indices)] + manual.value, view.value, head.value)
        }
    }
}

private const val LYRIC_BLUR_MARGIN = .4f

/** 当前句指示条跟随每一行的弹簧，换句时在前后两行的中线之间移动。 */
internal fun DrawScope.drawLyricBar(rows: LyricRows, scroll: LyricScroll, manual: Float, gap: Float, index: Float, alpha: Float, accent: Color) {
    if (alpha <= .01f || rows.tops.isEmpty()) return
    fun mid(i: Int) = rows.tops[i] + scroll[i] + manual + rows.lineHeight(i, gap) / 2f
    val f = index.coerceIn(0f, rows.tops.lastIndex.toFloat())
    val i = f.toInt()
    val start = mid(i)
    val y = start + (mid((i + 1).coerceAtMost(rows.tops.lastIndex)) - start) * (f - i)
    val h = (LyricPref.size * 1.15f).dp.toPx()
    drawRect(accent.copy(alpha = alpha), Offset(0f, y - h / 2f), Size(3.dp.toPx(), h))
}
