package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

// 年度总结里一格一格画的图：点阵年份、全年日历、方格柱子。
// 都只在绘制阶段读进度 [t]（0..1），亮完以后不再重画；导出的图片里固定是 1

/** 5×7 点阵数字 */
private val GLYPHS = listOf(
    "01110100011000110001100011000101110", "00100011000010000100001000010001110", "01110100010000100010001000100011111", "11111000100010000010000011000101110",
    "00010001100101010010111110001000010", "11111100001111000001000011000101110", "00110010001000011110100011000101110", "11111000010001000100010000100001000",
    "01110100011000101110100011000101110", "01110100011000101111000010001001100",
)
private val FULL: () -> Float = { 1f }

private fun DrawScope.cell(x: Int, y: Int, step: Float, color: Color) {
    val gap = step * .14f
    drawRect(color, Offset(x * step + gap / 2, y * step + gap / 2), Size(step - gap, step - gap))
}

/** 点阵数字，占满宽度；每个点再分四格，越往下越稀，和应用里图片边缘的像素消失是同一种花纹 */
@Composable internal fun PixelDigits(text: String, color: Color, modifier: Modifier = Modifier, t: () -> Float = FULL) {
    val cols = (text.length * 6 - 1) * 2
    val cells = remember(text) {
        buildList {
            text.forEachIndexed { i, ch ->
                val g = GLYPHS[ch.digitToInt()]
                for (y in 0 until 14) for (x in 0 until 10) if (g[y / 2 * 5 + x / 2] == '1') add(Triple(i * 12 + x, y, PixelFade.threshold(i * 12 + x, y)))
            }
        }
    }
    Box(modifier.fillMaxWidth().aspectRatio(cols / 14f).semantics { contentDescription = text }.drawBehind {
        val step = size.width / cols; val on = t()
        cells.forEach { (x, y, th) -> if (th <= on) cell(x, y, step, if (th > y / 13f * .9f) color else color.copy(alpha = color.alpha * .5f)) }
    })
}

/** 一天听多久算第几档：15 分钟以内、45 分钟以内、一个半小时以内、更久；没听是 0 */
internal fun dayLevel(sec: Long): Int = when { sec <= 0 -> 0; sec < 900 -> 1; sec < 2700 -> 2; sec < 5400 -> 3; else -> 4 }

/** 全年日历：一列一周、从周一到周日，颜色越实听得越久。第一条记录以前的日子画得更淡 */
@Composable internal fun YearMap(r: YearRecap, ink: Color, accent: Color, modifier: Modifier = Modifier, t: () -> Float = FULL) {
    val from = remember(r.year) { Recap.epochDay("${r.year}-01-01") }
    val lead = Recap.weekday(from)
    val n = Recap.daysIn(r.year)
    val cols = (lead + n + 6) / 7
    val levels = remember(r) { IntArray(n).also { a -> r.days.forEach { (d, s) -> a[Recap.epochDay(d) - from] = dayLevel(s) } } }
    val kept = remember(r) { Recap.epochDay(r.first) - from..Recap.epochDay(r.last) - from }
    Box(modifier.fillMaxWidth().aspectRatio(cols / 7f).drawBehind {
        val step = size.width / cols; val on = t() * cols
        for (i in 0 until n) {
            val x = (lead + i) / 7; if (x > on) continue
            val lv = levels[i]
            cell(x, (lead + i) % 7, step, if (lv > 0) accent.copy(alpha = accent.alpha * (.25f + .25f * (lv - 1))) else ink.copy(alpha = if (i in kept) .14f else .06f))
        }
    })
}

/** 十二个月各一小块月历，四个一排；一行一周，深浅和 [YearMap] 一样 */
@Composable internal fun MonthMaps(r: YearRecap, modifier: Modifier = Modifier, t: () -> Float = FULL) = Column(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    val p = c
    (1..12).chunked(4).forEach { line ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            line.forEach { m ->
                val from = remember(r.year) { Recap.epochDay("${r.year}-${two(m)}-01") }
                val n = remember(r.year) { (if (m == 12) Recap.epochDay("${r.year + 1}-01-01") else Recap.epochDay("${r.year}-${two(m + 1)}-01")) - from }
                val levels = remember(r) { IntArray(n) { d -> dayLevel(r.days["${r.year}-${two(m)}-${two(d + 1)}"] ?: 0) } }
                val lead = Recap.weekday(from)
                Column(Modifier.weight(1f)) {
                    T("$m", 11, if (levels.any { it > 0 }) p.k else p.s, 700, mono = true)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().aspectRatio(7f / 6f).drawBehind {
                        val step = size.width / 7; val on = t() * 12
                        for (d in 0 until n) {
                            val lv = if (m - 1 <= on) levels[d] else 0
                            cell((lead + d) % 7, (lead + d) / 7, step, if (lv > 0) p.p.copy(alpha = p.p.alpha * (.25f + .25f * (lv - 1))) else p.k.copy(alpha = .1f))
                        }
                    })
                }
            }
        }
    }
}

/** 方格堆起来的柱子，[hot] 那根是实色；[labels] 写在柱子下面，空的不写 */
@Composable internal fun PixelBars(values: List<Long>, hot: Int, height: Dp, labels: List<String>, modifier: Modifier = Modifier, t: () -> Float = FULL) {
    val p = c
    val mx = values.max().coerceAtLeast(1)
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(height).drawBehind {
            val step = 6.dp.toPx(); val rows = (size.height / step).toInt().coerceAtLeast(1)
            val colW = size.width / values.size
            val wide = ((colW - 2.dp.toPx()) / step).toInt().coerceAtLeast(1)
            // 一根柱子至少要能放下一格，放不下时按柱宽缩小格子
            val s = minOf(step, colW - 1.dp.toPx())
            values.forEachIndexed { i, v ->
                val n = if (v <= 0) 0 else ceil(v * rows / mx.toDouble() * t()).toInt()
                val left = i * colW + (colW - wide * s) / 2
                for (y in 0 until maxOf(n, 1)) for (x in 0 until wide) {
                    val color = when { n == 0 -> p.k.copy(alpha = .1f); i == hot -> p.p; else -> p.p.copy(alpha = p.p.alpha * .45f) }
                    drawRect(color, Offset(left + x * s + s * .07f, size.height - (y + 1) * s + s * .07f), Size(s * .86f, s * .86f))
                }
            }
        })
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, l ->
                // 一根柱子可能比字窄：不限宽，字以柱子为中心往两边出
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    T(l, 10, if (i == hot) p.p else p.s, if (i == hot) 700 else 400, mono = true, align = TextAlign.Center, modifier = Modifier.wrapContentWidth(unbounded = true))
                }
            }
        }
    }
}

/** 横着的方格条：歌手听了多久 */
@Composable internal fun PixelLine(part: Float, color: Color, modifier: Modifier = Modifier, t: () -> Float = FULL) =
    Box(modifier.fillMaxWidth().height(12.dp).drawBehind {
        val s = size.height / 2; val n = (size.width / s).toInt()
        val on = ceil(n * part * t()).toInt()
        for (x in 0 until n) for (y in 0..1) cell(x, y, s, if (x < on) color else color.copy(alpha = color.alpha * .12f))
    })

/** 列表行左边的小方块：年份后两位 */
@Composable internal fun RecapBadge(year: Int, size: Dp) = Box(Modifier.size(size).background(c.p).padding(size * .2f), contentAlignment = Alignment.Center) {
    PixelDigits(two(year % 100), c.onP)
}
