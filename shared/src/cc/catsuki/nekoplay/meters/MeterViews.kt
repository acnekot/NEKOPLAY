package cc.catsuki.nekoplay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlin.math.log2
import kotlin.math.roundToInt

// ---------- 颜色：十六进制，或者主题变量（跟随皮肤和深浅色） ----------
@Composable private fun themeColor(token: String): Color? {
    val p = c
    return when (token) {
        "\$accent" -> p.p; "\$k" -> p.k; "\$s" -> p.s; "\$l1" -> p.l1; "\$l2" -> p.l2; "\$l3" -> p.l3
        "\$bg" -> p.page; "\$sheet" -> p.sheet; "\$bad" -> p.bad
        else -> parseHex(token)
    }
}
private fun parseHex(s: String): Color? {
    val h = s.trim().removePrefix("#")
    val v = h.toLongOrNull(16) ?: return null
    return when (h.length) {
        6 -> Color(0xFF000000 or v)
        8 -> Color(((v and 0xFF) shl 24) or (v shr 8)) // #RRGGBBAA
        else -> null
    }
}
@Composable internal fun JSONObject.color(key: String, def: Color): Color = optString(key).takeIf { it.isNotEmpty() }?.let { themeColor(it) } ?: def
@Composable private fun JSONObject.colors(key: String, def: List<Color>): List<Color> =
    optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { themeColor(a.optString(it)) } }?.takeIf { it.size >= 2 } ?: def

private fun gradient(stops: List<Color>, t: Float): Color {
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceAtMost(stops.size - 2)
    return lerp(stops[i], stops[i + 1], x - i)
}

private val NOTES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
/** 频率 → 「A4 +3¢」 */
fun noteOf(f: Float): String {
    if (f <= 0f) return ""
    val midi = 69 + 12 * log2(f / 440f)
    val n = midi.roundToInt(); val cents = ((midi - n) * 100).roundToInt()
    return "${NOTES[((n % 12) + 12) % 12]}${n / 12 - 1} ${if (cents >= 0) "+" else ""}$cents¢"
}
internal fun fmtHz(f: Float) = if (f >= 1000) "${(f / 100).roundToInt() / 10f} kHz" else "${f.roundToInt()} Hz"

/** 仪表条：一排圆角仪表块，块之间的空隙就是拖动手柄（左右拖调宽度，宽度按预设存，插件更新不会覆盖） */
@Composable fun MeterBarView(preset: MeterPreset, specs: Map<String, MeterSpec>, modifier: Modifier = Modifier) {
    DisposableEffect(Unit) { MeterEngine.acquire(); onDispose { MeterEngine.release() } }
    val p = c
    val weights = remember(preset.key) { mutableStateListOf<Float>().apply { preset.items.forEachIndexed { i, it -> add(MeterBar.weight(preset, i, it.weight)) } } }
    var totalW by remember { mutableFloatStateOf(1f) }
    Box(modifier.background(p.page).padding(METER_GAP)) {
        Row(Modifier.fillMaxSize().onWidth { totalW = it }) {
            preset.items.forEachIndexed { i, item ->
                Box(Modifier.weight(weights[i]).fillMaxHeight()) {
                    when (item) {
                        is BarItem.One -> MeterCell(specs[item.meter], Modifier.fillMaxSize().meterTile())
                        is BarItem.Stack -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(METER_GAP)) {
                            item.meters.forEach { m -> MeterCell(specs[m], Modifier.fillMaxWidth().weight(1f).meterTile()) }
                        }
                    }
                }
                if (i < preset.items.lastIndex) {
                    // 两块之间的空隙：左右拖动在相邻两格之间挪宽度
                    Box(Modifier.width(METER_GAP).fillMaxHeight().pointerInput(i) {
                        detectHorizontalDragGestures(onDragEnd = { MeterBar.setWeight(preset, i, weights[i]); MeterBar.setWeight(preset, i + 1, weights[i + 1]) }) { _, dx ->
                            val sum = weights.sum()
                            val dw = dx / totalW * sum
                            val a = weights[i] + dw; val b = weights[i + 1] - dw
                            if (a > sum * 0.04f && b > sum * 0.04f) { weights[i] = a; weights[i + 1] = b }
                        }
                    })
                }
            }
        }
        MeterEngine.error?.let { T(it, 12, p.bad, modifier = Modifier.align(Alignment.Center)) }
    }
}

/** 仪表块之间的空隙 */
internal val METER_GAP = 6.dp

/** 仪表块：无边框风格的浅色底块 + 圆角（跟着深浅色和外观主题的配色走） */
@Composable internal fun Modifier.meterTile(radius: androidx.compose.ui.unit.Dp = 10.dp): Modifier =
    clip(androidx.compose.foundation.shape.RoundedCornerShape(radius)).background(c.l1)

internal fun Modifier.onWidth(f: (Float) -> Unit) = this.onSizeChanged { f(it.width.toFloat()) }

/** 一格仪表：左上角小标题 + 本体积木 */
@Composable fun MeterCell(spec: MeterSpec?, modifier: Modifier, label: Boolean = true) {
    val p = c
    val showLabel = label && spec?.options?.optBoolean("label", true) == true
    Box(modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        if (spec == null) { T("?", 11, p.s, mono = true, modifier = Modifier.align(Alignment.Center)); return@Box }
        // 有标题时仪表往下让出一行，标题不再压在图上
        val body = Modifier.fillMaxSize().padding(top = if (showLabel && spec.type != "loudness") 14.dp else 0.dp)
        when (spec.type) {
            "spectrum" -> SpectrumMeter(spec, body)
            "spectrogram" -> SpectrogramMeter(spec, body)
            "waveform" -> WaveformMeter(spec, body)
            "oscilloscope" -> ScopeMeter(spec, body)
            "stereometer" -> StereoMeter(spec, body)
            "loudness" -> LoudnessMeter(spec, body)
        }
        if (showLabel) T(spec.title, 10, p.s, 600, modifier = Modifier.align(Alignment.TopStart))
    }
}

/** 每帧重画：只在 draw 阶段读 tick，不触发重组 */
@Composable internal fun MeterCanvas(modifier: Modifier, draw: DrawScope.(MeterFrame) -> Unit) =
    // 每个仪表一个独立图层：每帧重画只重录自己，不连带父布局（播放页有模糊背景，连带重录很贵）
    Canvas(modifier.graphicsLayer {}) { MeterEngine.tick; MeterEngine.frame?.let { draw(it) } }

// ---------- Spectrum：见 MeterSpectrum.kt（柱状 / 曲线 / 倒影） ----------

// ---------- Spectrogram：瀑布式频谱图（从右往左滚） ----------
@Composable fun SpectrogramMeter(spec: MeterSpec, modifier: Modifier) {
    val o = spec.options
    val stops = spec.colors.colors("map", listOf(Color(0xFF000004), Color(0xFF3B0F70), Color(0xFF8C2981), Color(0xFFDE4968), Color(0xFFFE9F6D), Color(0xFFFCFDBF)))
    val lo = o.optJSONArray("range")?.optDouble(0, -100.0)?.toFloat() ?: -100f
    val hi = o.optJSONArray("range")?.optDouble(1, -10.0)?.toFloat() ?: -10f
    val colPx = o.optDouble("colWidth", 2.0).toFloat().coerceIn(1f, 8f)
    val lut = remember(stops) { Array(64) { gradient(stops, it / 63f) } }
    // 环形位图：一列频谱 = 位图的一列像素，一个频段 = 一行；每帧只画新来的列，再整张贴上去（按 colWidth 放大）
    val ring = remember { arrayOfNulls<androidx.compose.ui.graphics.ImageBitmap>(1) }
    val ringCv = remember { arrayOfNulls<androidx.compose.ui.graphics.Canvas>(1) } // 每帧新建 Canvas 会堆原生对象，跟位图一起缓存
    val drawn = remember { longArrayOf(0L) }
    val paint = remember { androidx.compose.ui.graphics.Paint() }
    MeterCanvas(modifier) { _ ->
        val w = size.width; val h = size.height
        val cols = (w / colPx).toInt().coerceAtLeast(1)
        val rows = MeterEngine.SG_BINS
        var bmp = ring[0]
        val head = MeterEngine.sgHead
        if (bmp == null || bmp.width != cols) {
            bmp = androidx.compose.ui.graphics.ImageBitmap(cols, rows); ring[0] = bmp
            ringCv[0] = androidx.compose.ui.graphics.Canvas(bmp)
            ringCv[0]!!.drawRect(0f, 0f, cols.toFloat(), rows.toFloat(), paint.apply { color = lut[0] })
            drawn[0] = maxOf(0L, head - minOf(cols, MeterEngine.SG_COLS))
        }
        val cv = ringCv[0]!!
        // 落后太多（比如刚切回来）只补最近一屏
        var c0 = maxOf(drawn[0], head - minOf(cols, MeterEngine.SG_COLS))
        while (c0 < head) {
            val col = MeterEngine.sgram[(c0 % MeterEngine.SG_COLS).toInt()]
            val x = (c0 % cols).toFloat()
            for (r in 0 until rows) {
                val tt = ((col[r] - lo) / (hi - lo)).coerceIn(0f, 1f)
                paint.color = lut[(tt * 63).toInt()]
                cv.drawRect(x, (rows - 1 - r).toFloat(), x + 1f, (rows - r).toFloat(), paint)
            }
            c0++
        }
        drawn[0] = head
        // 环形缓冲分两段贴：最旧的在左边，最新的在右边
        val split = (head % cols).toInt()
        val (iw, leftW, rightW) = spectroSlices(w, cols, split, colPx)
        drawRect(lut[0])
        drawImage(bmp, androidx.compose.ui.unit.IntOffset(split, 0), androidx.compose.ui.unit.IntSize(cols - split, rows),
            androidx.compose.ui.unit.IntOffset(iw, 0), androidx.compose.ui.unit.IntSize(leftW, h.toInt()))
        if (split > 0) drawImage(bmp, androidx.compose.ui.unit.IntOffset(0, 0), androidx.compose.ui.unit.IntSize(split, rows),
            androidx.compose.ui.unit.IntOffset(iw + leftW, 0), androidx.compose.ui.unit.IntSize(rightW, h.toInt()))
    }
}

/**
 * 瀑布频谱图两段贴图的位置：返回（左边空出的零头, 旧的那段放大后的宽度, 新的那段放大后的宽度）。
 * 列宽可以是小数（如 1.5）：按四舍五入算放大后的宽度，最后一段补齐到仪表右边缘，不然右边留一条缝（0.7.1）
 */
internal fun spectroSlices(w: Float, cols: Int, split: Int, colPx: Float): Triple<Int, Int, Int> {
    var iw = (w - cols * colPx).toInt().coerceAtLeast(0) // 余下的零头放在左边；仪表比一列还窄时没有零头
    var left = ((cols - split) * colPx).roundToInt()
    // 旧段四舍五入进位后新段可能只剩 0 像素：先从左边零头借，不够再让旧段少 1 像素，不然新段会越过右边缘
    if (split > 0) {
        val over = iw + left + 1 - w.toInt()
        if (over > 0) { val take = minOf(over, iw); iw -= take; left = (left - (over - take)).coerceAtLeast(0) }
    }
    return Triple(iw, left, (w.toInt() - iw - left).coerceAtLeast(1))
}
