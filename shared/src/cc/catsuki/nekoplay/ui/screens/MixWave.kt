package cc.catsuki.nekoplay.ui.screens

import cc.catsuki.nekoplay.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.mix.MixCurves
import cc.catsuki.nekoplay.mix.MixFilter
import cc.catsuki.nekoplay.mix.MixFrame
import cc.catsuki.nekoplay.mix.MixPlan
import cc.catsuki.nekoplay.mix.TrackAnalysis
import kotlin.math.ln
import kotlin.math.max

/** 过渡编辑页的颜色：波形按低 / 中 / 高频着色，曲线各一色 */
object MixColors {
    val low = Color(0xFFE8963A)
    val mid = Color(0xFFF1E4CC)
    val high = Color(0xFF3B6CFF)
    val vol = Color(0xFF4FB3E8)
    val bass = Color(0xFFE88AD8)
    val filter = Color(0xFFF5C542)
    val head = Color(0xFF3DDC84)
    /** Camelot 轮上每个号一个颜色（相邻号颜色相近，和 DJ 软件习惯一致） */
    fun camelot(code: String?): Color {
        val n = code?.dropLast(1)?.toIntOrNull() ?: return Color(0xFF8A8F98)
        val hue = ((n - 1) * 30f + 330f) % 360f
        return Color.hsv(hue, if (code.endsWith("A")) 0.55f else 0.42f, 0.95f)
    }
}

/**
 * 两条时间对齐的波形：上面是上一首，下面是下一首，中间圆角块是过渡区，叠着音量 / 低音 / 滤波曲线。
 * 横向拖上面那条改上一首的出点，拖下面那条改下一首的入点（毫秒差，松手时由调用方吸附到拍子上）。
 */
@Composable fun MixWave(
    oa: TrackAnalysis?, ia: TrackAnalysis?, plan: MixPlan, playheadMs: Long?,
    card: Color, grid: Color, modifier: Modifier = Modifier,
    onDrag: (top: Boolean, deltaMs: Long) -> Unit, onDragEnd: (top: Boolean) -> Unit,
) {
    val pre = max(plan.lenMs * 0.4f, 4000f)
    val span = pre * 2 + plan.lenMs
    val cb by rememberUpdatedState(onDrag)
    val ce by rememberUpdatedState(onDragEnd)
    var top by remember { mutableStateOf(true) }
    var acc by remember { mutableStateOf(0f) }
    val frame = remember { MixFrame() }
    Canvas(modifier.pointerInput(span) {
        detectHorizontalDragGestures(
            onDragStart = { o -> top = o.y < size.height / 2f; acc = 0f },
            onDragEnd = { ce(top) }, onDragCancel = { ce(top) },
        ) { ch, dx ->
            ch.consume()
            acc += dx
            val ms = (-acc / size.width * span).toLong()
            if (ms != 0L) { cb(top, ms); acc += ms * size.width / span }
        }
    }) {
        val w = size.width; val h = size.height; val lane = h / 2f
        fun x(t: Float) = (t + pre) / span * w
        // 过渡区
        drawRoundRect(card, Offset(x(0f), 0f), Size(x(plan.lenMs.toFloat()) - x(0f), h), CornerRadius(14.dp.toPx()))
        // 上一首的小节线
        if (oa != null && oa.bpm > 0) {
            var b = oa.prevBar((plan.outStart - pre).toLong()).toFloat()
            while (b < plan.outStart + plan.lenMs + pre) {
                val xx = x(b - plan.outStart)
                if (xx in 0f..w) drawLine(grid, Offset(xx, 0f), Offset(xx, h), 1f)
                b += oa.barMs
            }
        }
        val bar = 2.dp.toPx()
        lane(oa, plan.outStart.toFloat(), 1f, 0f, lane, w, bar, pre, span) { t -> t > plan.lenMs }
        lane(ia, plan.inStart.toFloat(), plan.rateIn, lane, lane, w, bar, pre, span) { t -> t < 0 }
        // 曲线：在过渡区里取样，区外延平
        curves(plan, frame, ::x, lane, h)
        playheadMs?.let { ph ->
            val xx = x((ph - plan.outStart).toFloat())
            if (xx in 0f..w) drawLine(MixColors.head, Offset(xx, 0f), Offset(xx, h), 3.dp.toPx())
        }
    }
}

/** 一条波形：每 [bar] 像素一根，按低 / 中 / 高频比例混色；过渡区外不出声的部分压暗 */
private fun DrawScope.lane(
    a: TrackAnalysis?, start: Float, rate: Float, y0: Float, lh: Float, w: Float, bar: Float, pre: Float, span: Float, mute: (Float) -> Boolean,
) {
    val mid = y0 + lh / 2f
    if (a == null || a.amp.isEmpty()) {
        drawLine(Color(0x55FFFFFF), Offset(0f, mid), Offset(w, mid), 1f)
        return
    }
    var px = 0f
    while (px < w) {
        val t = px / w * span - pre
        val songMs = start + t * rate
        val i = (songMs / a.blockMs).toInt()
        if (i in a.amp.indices && songMs >= 0) {
            val amp = (a.amp[i].toInt() and 255) / 255f
            val lo = (a.lo[i].toInt() and 255) / 255f; val hi = (a.hi[i].toInt() and 255) / 255f
            var col = lerp(MixColors.mid, MixColors.low, (lo * 1.4f).coerceIn(0f, 1f))
            col = lerp(col, MixColors.high, (hi * 1.6f).coerceIn(0f, 1f))
            val alpha = if (mute(t)) 0.28f else 1f
            val half = amp * lh * 0.42f
            drawRect(col.copy(alpha = alpha), Offset(px, mid - half), Size(bar * 0.7f, half * 2 + 1f))
        }
        px += bar
    }
}

private fun DrawScope.curves(plan: MixPlan, f: MixFrame, x: (Float) -> Float, lane: Float, h: Float) {
    val n = 48
    val volOut = Path(); val volIn = Path(); val bassOut = Path(); val bassIn = Path(); val filt = Path()
    val pad = lane * 0.1f
    fun yTop(v: Float) = pad + (1 - v) * (lane - 2 * pad)
    fun yBot(v: Float) = lane + pad + (1 - v) * (lane - 2 * pad)
    fun bass(db: Float) = 1f - db / MixCurves.CUT_DB
    val hasFilter = plan.style.filter != MixFilter.NONE
    for (k in 0..n) {
        val t = k / n.toFloat()
        MixCurves.frame(plan.style, t, f)
        val xx = x(t * plan.lenMs)
        val fv = when (plan.style.filter) {
            MixFilter.RISE -> hz01(f.outHp); MixFilter.SINK -> 1f - hz01(f.outLp.takeIf { it > 0 } ?: 20000f); MixFilter.WASH -> hz01(f.inHp); MixFilter.NONE -> 0f
        }
        if (k == 0) {
            volOut.moveTo(0f, yTop(f.outGain)); volOut.lineTo(xx, yTop(f.outGain))
            volIn.moveTo(xx, yBot(f.inGain))
            bassOut.moveTo(0f, yTop(bass(f.outLow))); bassOut.lineTo(xx, yTop(bass(f.outLow)))
            bassIn.moveTo(xx, yBot(bass(f.inLow)))
            filt.moveTo(xx, if (plan.style.filter == MixFilter.WASH) yBot(fv) else yTop(fv))
        } else {
            volOut.lineTo(xx, yTop(f.outGain)); volIn.lineTo(xx, yBot(f.inGain))
            bassOut.lineTo(xx, yTop(bass(f.outLow))); bassIn.lineTo(xx, yBot(bass(f.inLow)))
            filt.lineTo(xx, if (plan.style.filter == MixFilter.WASH) yBot(fv) else yTop(fv))
        }
    }
    MixCurves.frame(plan.style, 1f, f)
    volIn.lineTo(x(plan.lenMs * 10f), yBot(f.inGain)); bassIn.lineTo(x(plan.lenMs * 10f), yBot(bass(f.inLow)))
    val sw = Stroke(2.5f * density)
    drawPath(bassOut, MixColors.bass, style = sw); drawPath(bassIn, MixColors.bass, style = sw)
    drawPath(volOut, MixColors.vol, style = sw); drawPath(volIn, MixColors.vol, style = sw)
    if (hasFilter) drawPath(filt, MixColors.filter, style = sw)
}

/** 截止频率映射到 0..1（对数，30Hz → 0，1500Hz 及以上 → 1） */
private fun hz01(hz: Float): Float = if (hz <= 0f) 0f else (ln(hz / 30f) / ln(1500f / 30f)).coerceIn(0f, 1f)
