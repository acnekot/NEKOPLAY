package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ---------- Waveform：彩色滚动波形（低 / 中 / 高三段能量混色） ----------
@Composable fun WaveformMeter(spec: MeterSpec, modifier: Modifier) {
    val cs = spec.colors
    val cLow = cs.color("low", Color(0xFFFF4D6D)); val cMid = cs.color("mid", Color(0xFF4DFFB0)); val cHigh = cs.color("high", Color(0xFF4DA6FF))
    val mono = spec.options.optString("color", "bands") == "mono"; val one = cs.color("line", c.p)
    val seconds = spec.options.optDouble("seconds", 4.0).toFloat().coerceIn(0.5f, 20f)
    MeterCanvas(modifier) { _ ->
        val w = size.width; val h = size.height; val mid = h / 2
        val total = min((seconds * 200).toInt(), MeterEngine.WAVE_COLS)
        // 一个像素最多画一列：源列比像素多时把几列合并（min / max 取极值、三段能量取平均），时间跨度不变、绘制量按宽度封顶
        val per = ((total + w.toInt() - 1) / w.toInt().coerceAtLeast(1)).coerceAtLeast(1)
        val cols = total / per
        val head = MeterEngine.waveHead
        val step = w / cols
        // 合并的分组按绝对列号对齐（不跟着最新一列走），否则每帧分组都变、整条波形会闪；不满一组的零头用小数位移补上，滚动是平滑的
        val done = head - head % per
        val frac = (head % per).toFloat() / per * step
        for (i in 0 until min(cols.toLong(), done / per).toInt()) {
            var lo = 1f; var hi = -1f; var l = 0f; var m = 0f; var hh = 0f
            for (j in 0 until per) {
                val k = ((done - 1 - i * per - j) % MeterEngine.WAVE_COLS).toInt()
                lo = min(lo, MeterEngine.waveMin[k]); hi = max(hi, MeterEngine.waveMax[k])
                l += MeterEngine.waveLow[k]; m += MeterEngine.waveMid[k]; hh += MeterEngine.waveHigh[k]
            }
            val x = w - (i + 1) * step - frac
            val color = if (mono) one else {
                m *= 1.6f; hh *= 2.6f
                val s = l + m + hh + 1e-6f
                Color(
                    (cLow.red * l + cMid.red * m + cHigh.red * hh) / s,
                    (cLow.green * l + cMid.green * m + cHigh.green * hh) / s,
                    (cLow.blue * l + cMid.blue * m + cHigh.blue * hh) / s,
                )
            }
            drawRect(color, Offset(x, mid - hi.coerceIn(-1f, 1f) * mid), Size(step + 0.6f, max(1f, (hi - lo).coerceIn(0f, 2f) * mid)))
        }
    }
}

// ---------- Oscilloscope：过零点触发，波形稳住不乱跳 ----------
@Composable fun ScopeMeter(spec: MeterSpec, modifier: Modifier) {
    val line = spec.colors.color("line", c.p); val grid = spec.colors.color("grid", c.l1)
    val ms = spec.options.optDouble("window", 20.0).toFloat().coerceIn(2f, 40f)
    MeterCanvas(modifier) { f ->
        val w = size.width; val h = size.height; val mid = h / 2
        drawLine(grid, Offset(0f, mid), Offset(w, mid))
        val r = f.recent; val n = r.size / 2
        val span = (f.sampleRate * ms / 1000).toInt().coerceIn(32, n / 2)
        var start = n - span
        for (i in n - span - 1 downTo n / 4) {
            val a = r[i * 2] + r[i * 2 + 1]; val b = r[i * 2 + 2] + r[i * 2 + 3]
            if (a < 0 && b >= 0) { start = i; break }
        }
        val path = Path()
        for (i in 0 until span) {
            val k = (start + i).coerceAtMost(n - 1)
            val y = mid - ((r[k * 2] + r[k * 2 + 1]) * 0.5f).coerceIn(-1f, 1f) * mid * 0.95f
            val x = i * w / (span - 1)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(1.4f))
    }
}

// ---------- Stereometer：李萨如（M/S）点阵 + 相关性条 ----------
@Composable fun StereoMeter(spec: MeterSpec, modifier: Modifier) {
    val dot = spec.colors.color("dot", c.p); val grid = spec.colors.color("grid", c.l1)
    val good = spec.colors.color("good", Color(0xFF3FB950)); val bad = spec.colors.color("bad", c.bad)
    MeterCanvas(modifier) { f ->
        val w = size.width; val h = size.height - 10f
        val s = min(w, h) / 2 * 0.92f; val cx = w / 2; val cy = h / 2
        drawLine(grid, Offset(cx - s, cy - s), Offset(cx + s, cy + s)); drawLine(grid, Offset(cx + s, cy - s), Offset(cx - s, cy + s))
        drawLine(grid, Offset(cx, cy - s), Offset(cx, cy + s))
        val r = f.recent; val n = r.size / 2
        val pts = ArrayList<Offset>(n / 2)
        var i = 0
        while (i < n) {
            val l = r[i * 2]; val rr = r[i * 2 + 1]
            val side = (l - rr) * 0.7071f; val m = (l + rr) * 0.7071f
            pts += Offset(cx + side.coerceIn(-1f, 1f) * s, cy - m.coerceIn(-1f, 1f) * s)
            i += 2
        }
        drawPoints(pts, PointMode.Points, dot.copy(alpha = .55f), strokeWidth = 1.6f)
        // 相关性：-1（反相）… 0 … +1（单声道）
        val y = size.height - 4f
        drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 3f)
        val x = (f.correlation + 1) / 2 * w
        drawLine(if (f.correlation < 0) bad else good, Offset(w / 2, y), Offset(x, y), strokeWidth = 3f)
    }
}

// ---------- Peak / LUFS：大号短时响度 + 峰值、M / S / I 条 ----------
@Composable fun LoudnessMeter(spec: MeterSpec, modifier: Modifier) {
    val p = c
    val o = spec.options; val cs = spec.colors
    val bar = cs.color("bar", p.p); val over = cs.color("over", p.bad); val track = cs.color("track", p.l1)
    val target = o.optDouble("target", -14.0).toFloat()
    val big = o.optString("big", "S")
    // 数字 10 次 / 秒刷新就够了，免得 60Hz 重组
    var shown by remember { mutableStateOf<MeterFrame?>(null) }
    LaunchedEffect(Unit) { while (true) { shown = MeterEngine.frame; kotlinx.coroutines.delay(100) } }
    val peakHold = remember { floatArrayOf(-120f, -120f) }
    // 点一下清零积分响度（I）
    Row(modifier.padding(top = 12.dp).press { MeterEngine.resetLoudness() }) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            val f = shown
            val v = when (big) { "M" -> f?.momentary; "I" -> f?.integrated; else -> f?.shortTerm } ?: -120f
            T(if (v <= -70f) "-∞" else ((v * 100).roundToInt() / 100f).toString(), 22, if (v > target + 1) over else p.k, 800, mono = true)
            T("LUFS $big", 9, p.s, 700, mono = true, ls = .08f)
            if (f != null) T("M ${fmt1(f.momentary)}  I ${fmt1(f.integrated)}", 9, p.s, mono = true)
        }
        MeterCanvas(Modifier.width(64.dp).fillMaxHeight()) { f ->
            val h = size.height
            fun y(db: Float, lo: Float) = h * (1 - ((db - lo) / -lo).coerceIn(0f, 1f))
            val bw = size.width / 5 - 3
            // L / R 峰值（-60…0 dBFS），带 1.5 秒峰值保持
            listOf(f.peakL, f.peakR).forEachIndexed { i, pk ->
                peakHold[i] = if (pk > peakHold[i]) pk else peakHold[i] - 15f * MeterEngine.intervalMs / 1000f // 每秒回落 15 dB
                val x = i * (bw + 3)
                drawRect(track, Offset(x, 0f), Size(bw, h))
                drawRect(if (pk > -1f) over else bar, Offset(x, y(pk, -60f)), Size(bw, h - y(pk, -60f)))
                drawRect(p.k, Offset(x, y(peakHold[i], -60f)), Size(bw, 1.5f))
            }
            // M / S / I（-40…0 LUFS）+ 目标线
            listOf(f.momentary, f.shortTerm, f.integrated).forEachIndexed { i, v ->
                val x = (i + 2) * (bw + 3) + 2
                drawRect(track, Offset(x, 0f), Size(bw, h))
                drawRect(bar.copy(alpha = .75f), Offset(x, y(v, -40f)), Size(bw, h - y(v, -40f)))
            }
            val ty = y(target, -40f)
            drawLine(over.copy(alpha = .8f), Offset(2 * (bw + 3), ty), Offset(size.width, ty), strokeWidth = 1f)
        }
    }
}

private fun fmt1(v: Float) = if (v <= -70f) "-∞" else ((v * 10).roundToInt() / 10f).toString()
