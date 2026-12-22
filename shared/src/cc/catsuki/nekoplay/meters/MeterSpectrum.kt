package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * 频谱仪表（1.2 重新设计）。三种样式：
 *  bars   柱状：按倍频程分段的圆头柱 + 峰值小帽（默认，小尺寸也看得清）
 *  curve  曲线：平滑曲线 + 渐变填充 + dB 横线（老的 fill / line 也走这里，line 不填充）
 *  mirror 倒影：柱子立在中线上，下面一层淡出的倒影（播放页这类装饰位置）
 * 颜色默认全取主题（强调色 / 文字色 / 分隔色），换深浅色和外观主题自动跟着变
 */

/** 柱状、倒影每倍频程几根柱：auto 按宽度挑（每根大约 10dp 宽），也可以写死 */
internal fun spectrumBandsPerOctave(opt: String, widthDp: Float): Int = opt.toIntOrNull()?.coerceIn(1, 24)
    ?: listOf(3, 4, 6, 8, 12).lastOrNull { it * 10 * 11f <= widthDp } ?: 3

/** 20Hz–20kHz 按每倍频程 bpo 根切开，返回每根的 [低, 高] 频率 */
internal fun spectrumBands(bpo: Int): List<Pair<Float, Float>> {
    val n = ceil(log2(1000f) * bpo).toInt()
    return (0 until n).map { k -> 20f * 2f.pow(k.toFloat() / bpo) to min(20000f, 20f * 2f.pow((k + 1).toFloat() / bpo)) }
}

/** 底部频率刻度：窄的只标三个 */
internal fun spectrumAxisHz(widthDp: Float) = if (widthDp < 300f) listOf(100f, 1000f, 10000f) else listOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f)
internal fun axisLabel(hz: Float) = if (hz >= 1000f) "${(hz / 1000f).roundToInt()}k" else hz.roundToInt().toString()

@Composable fun SpectrumMeter(spec: MeterSpec, modifier: Modifier) {
    val o = spec.options; val cs = spec.colors
    val p = c
    val style = o.optString("style", "bars").let { if (it == "fill" || it == "line") "curve" else it }
    val fillOn = o.optString("style", "bars") != "line"
    val line = cs.color("line", p.p); val grid = cs.color("grid", p.l1)
    val fillTop = cs.color("fill", line.copy(alpha = .32f))
    val holdC = cs.color("hold", p.k.copy(alpha = .55f))
    val lo = o.optJSONArray("range")?.optDouble(0, -90.0)?.toFloat() ?: -90f
    val hi = o.optJSONArray("range")?.optDouble(1, 0.0)?.toFloat() ?: 0f
    val slope = o.optDouble("slope", 4.5).toFloat()
    val release = o.optDouble("release", 40.0).toFloat() // dB / 秒
    val hold = o.optBoolean("hold", true)
    val bandOpt = o.optString("bands", "auto")
    // 刻度：auto 时够高（≥ 72dp）才画，免得仪表带里挤
    val axisOpt = o.opt("axis")
    val smooth = remember { FloatArray(MeterEngine.FFT_N / 2) { -120f } }
    val peak = remember { FloatArray(MeterEngine.FFT_N / 2) { -120f } }
    val bandPeak = remember { arrayOf(FloatArray(0)) }
    var hover by remember { mutableStateOf<Float?>(null) }
    var wPx by remember { mutableFloatStateOf(1f) }
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = p.s.copy(alpha = .75f), fontSize = 9.sp, fontFamily = Mono, fontWeight = FontWeight(600))
    Box(modifier.onWidth { wPx = it }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                // 鼠标移出 / 手指抬起时收起读数（手机上按住拖动看读数）
                hover = if (e.type == PointerEventType.Exit || e.type == PointerEventType.Release) null else e.changes.firstOrNull()?.position?.x
            }
        }
    }) {
        MeterCanvas(Modifier.fillMaxSize()) { f ->
            val w = size.width
            val axis = when (axisOpt) { is Boolean -> axisOpt; else -> size.height >= 72.dp.toPx() }
            val axisH = if (axis) 14.dp.toPx() else 0f
            val h = size.height - axisH
            val sr = f.sampleRate
            val n = f.spectrum.size
            // 1. 每个 FFT 格子：倾斜补偿 → 快起慢落 → 峰值保持
            val dec = release * MeterEngine.intervalMs / 1000f
            for (i in 1 until n) {
                val hz = i.toFloat() * sr / (n * 2)
                val v = f.spectrum[i] + slope * log2(max(hz, 1f) / 1000f)
                smooth[i] = if (v > smooth[i]) v else smooth[i] - dec
                peak[i] = if (smooth[i] > peak[i]) smooth[i] else peak[i] - dec * 0.15f
            }
            fun level(db: Float) = ((db - lo) / (hi - lo)).coerceIn(0f, 1f)
            /** 一段频率里的最大值（不足一个格子时线性插值） */
            fun bandMax(arr: FloatArray, f0: Float, f1: Float): Float {
                val b0 = f0 * n * 2 / sr; val b1 = f1 * n * 2 / sr
                if (b1 - b0 < 1f) { val i = b0.toInt().coerceIn(1, n - 2); val t = b0 - i; return arr[i] + (arr[i + 1] - arr[i]) * t }
                var v = -200f
                for (i in b0.toInt().coerceIn(1, n - 1)..b1.toInt().coerceIn(1, n - 1)) v = max(v, arr[i])
                return v
            }
            fun xOf(hz: Float) = (ln(hz / 20f) / ln(1000f)) * w
            when (style) {
                "curve" -> drawCurve(w, h, grid, line, fillTop, holdC, fillOn, hold, lo, hi, ::xOf) { x0, x1, pk ->
                    val f0 = 20f * 1000f.pow(x0 / w); val f1 = 20f * 1000f.pow(x1 / w)
                    level(bandMax(if (pk) peak else smooth, f0, f1))
                }
                else -> {
                    val bpo = spectrumBandsPerOctave(bandOpt, w / density)
                    val bands = spectrumBands(bpo)
                    if (bandPeak[0].size != bands.size) bandPeak[0] = FloatArray(bands.size)
                    val vals = FloatArray(bands.size) { level(bandMax(smooth, bands[it].first, bands[it].second)) }
                    // 峰值小帽：顶上停一会儿再慢慢落
                    val caps = bandPeak[0]
                    for (i in vals.indices) caps[i] = if (vals[i] >= caps[i]) vals[i] else max(vals[i], caps[i] - dec / (hi - lo) * 0.35f)
                    drawBars(w, h, vals, caps, line, holdC, hold, mirror = style == "mirror")
                }
            }
            if (axis) drawAxis(measurer, axisStyle, w, size.height, axisH, spectrumAxisHz(w / density), ::xOf)
            hover?.let { hx -> drawLine(p.k.copy(alpha = .35f), Offset(hx, 0f), Offset(hx, h), strokeWidth = 1.dp.toPx()) }
        }
        hover?.let { hx ->
            // 悬停读数：频率 · 音高 · 电平
            val hz = 20f * 1000f.pow((hx / wPx).coerceIn(0f, 1f))
            val fr = MeterEngine.frame
            val db = fr?.let { val i = (hz * it.spectrum.size * 2 / it.sampleRate).toInt().coerceIn(1, it.spectrum.size - 1); smooth[i] } ?: -120f
            val tagMod = Modifier.align(Alignment.TopEnd).background(p.page.copy(alpha = .86f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp)
            T("${fmtHz(hz)} · ${noteOf(hz)} · ${db.roundToInt()} dB", 10, p.k, 600, mono = true, modifier = tagMod)
        }
    }
}

/** 柱状 / 倒影：圆头柱，从下往上由淡变实；mirror 时柱子立在 64% 高度的中线上，下面画一层淡出的倒影 */
private fun DrawScope.drawBars(w: Float, h: Float, vals: FloatArray, caps: FloatArray, col: Color, capC: Color, hold: Boolean, mirror: Boolean) {
    val nb = vals.size
    val gap = max(1.dp.toPx(), w / nb * 0.28f)
    val bw = ((w - gap * (nb - 1)) / nb).coerceAtLeast(1f)
    val r = min(bw / 2f, 3.dp.toPx())
    val base = if (mirror) h * 0.64f else h
    val capH = 2.dp.toPx()
    val minH = 1.5.dp.toPx()
    val body = Brush.verticalGradient(listOf(col, col.copy(alpha = .45f)), startY = 0f, endY = base)
    val reflect = Brush.verticalGradient(listOf(col.copy(alpha = .28f), col.copy(alpha = 0f)), startY = base, endY = h)
    val top = base - capH - 2.dp.toPx()
    for (i in 0 until nb) {
        val x = i * (bw + gap)
        val bh = max(minH, vals[i] * top)
        // 顶上圆角、底边平：圆角矩形往下多画一截，再按中线截掉
        clipRect(0f, 0f, w, base) { drawRoundRect(body, Offset(x, base - bh), Size(bw, bh + r), CornerRadius(r)) }
        if (mirror) clipRect(0f, base + 1.dp.toPx(), w, h) {
            drawRoundRect(reflect, Offset(x, base + 1.dp.toPx() - r), Size(bw, bh * 0.5f + r), CornerRadius(r))
        }
        if (hold && caps[i] > vals[i] + 0.015f) drawRoundRect(capC, Offset(x, base - caps[i] * top - capH - 1.dp.toPx()), Size(bw, capH), CornerRadius(capH / 2))
    }
}

/** 曲线：dB 横线 + 平滑曲线（每 3px 取一点，中点二次贝塞尔连起来）+ 渐变填充 + 虚线峰值 */
private fun DrawScope.drawCurve(
    w: Float, h: Float, grid: Color, col: Color, fillTop: Color, holdC: Color, fill: Boolean, hold: Boolean, lo: Float, hi: Float,
    xOf: (Float) -> Float, sample: (Float, Float, Boolean) -> Float,
) {
    // dB 横线：每 12dB 一条（范围很窄时每 6dB）
    val step = if (hi - lo <= 36f) 6f else 12f
    var g = ceil(lo / step) * step
    while (g < hi) { val y = h * (1 - (g - lo) / (hi - lo)); drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f); g += step }
    for (hz in listOf(100f, 1000f, 10000f)) drawLine(grid, Offset(xOf(hz), 0f), Offset(xOf(hz), h), strokeWidth = 1f)
    val dx = 3.dp.toPx() / 1.5f
    val pts = ArrayList<Offset>(); val pk = ArrayList<Offset>()
    var x = 0f
    while (x <= w) { val x1 = min(w, x + dx); pts += Offset(x, h * (1 - sample(x, x1, false))); pk += Offset(x, h * (1 - sample(x, x1, true))); x += dx }
    fun smoothPath(ps: List<Offset>) = Path().apply {
        moveTo(ps[0].x, ps[0].y)
        for (i in 1 until ps.size - 1) { val m = (ps[i] + ps[i + 1]) / 2f; quadraticTo(ps[i].x, ps[i].y, m.x, m.y) }
        lineTo(ps.last().x, ps.last().y)
    }
    if (pts.size < 3) return
    val path = smoothPath(pts)
    if (fill) {
        val fp = Path().apply { addPath(path); lineTo(w, h); lineTo(0f, h); close() }
        drawPath(fp, Brush.verticalGradient(listOf(fillTop, fillTop.copy(alpha = 0f)), startY = 0f, endY = h))
    }
    drawPath(path, col, style = Stroke(2.dp.toPx() / 1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (hold) drawPath(smoothPath(pk), holdC, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
}

/** 底部频率刻度（50 100 … 10k），压在频谱下面单独一行 */
private fun DrawScope.drawAxis(m: TextMeasurer, st: TextStyle, w: Float, fullH: Float, axisH: Float, hzs: List<Float>, xOf: (Float) -> Float) {
    for (hz in hzs) {
        val r = m.measure(axisLabel(hz), st)
        val x = (xOf(hz) - r.size.width / 2f).coerceIn(0f, w - r.size.width)
        drawText(r, topLeft = Offset(x, fullH - axisH + (axisH - r.size.height) / 2f))
    }
}
