package cc.catsuki.nekoplay.mix

import cc.catsuki.nekoplay.*
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** 音量曲线：上一首怎么退、下一首怎么进 */
enum class MixVol(val label: String) { LINEAR("交叉"), EQUAL("等功率"), IN_SLOW_OUT_FAST("淡入快出"), IN_FAST_OUT_SLOW("快入淡出") }
/** 低音：两首歌的鼓和贝斯叠在一起会糊，DJ 一般只留一边的低音 */
enum class MixEq(val label: String) { NONE("无"), SWAP("低音交换"), BLEND("低音渐变") }
/** 滤波扫频 */
enum class MixFilter(val label: String) { NONE("无"), RISE("上升"), SINK("下沉"), WASH("进场滤波") }
enum class MixPreset(val label: String) { AUTO("自动"), CUSTOM("自定义"), FADE("淡入淡出"), RISE("上升"), SWAP("低音交换"), CUT("快切") }

/** 一段过渡的风格（不含具体时间点） */
data class MixStyle(
    val preset: MixPreset = MixPreset.AUTO,
    val vol: MixVol = MixVol.EQUAL,
    val eq: MixEq = MixEq.NONE,
    val filter: MixFilter = MixFilter.NONE,
    val bars: Int = 8,
    /** 把下一首的速度临时调到和上一首一样，过渡完再慢慢回到原速 */
    val tempo: Boolean = true,
    /** 手动拉过的曲线（见 [MixLines]）；null = 全按类型算 */
    val curves: MixCustom? = null,
) {
    fun json(): JSONObject = JSONObject().put("p", preset.name).put("v", vol.name).put("e", eq.name).put("f", filter.name).put("b", bars).put("t", tempo)
        .apply { curves?.let { put("c", it.json()) } }
    companion object {
        val BARS = listOf(1, 2, 4, 8, 16, 32)
        fun from(o: JSONObject?): MixStyle? = o?.let {
            runCatching {
                MixStyle(MixPreset.valueOf(it.getString("p")), MixVol.valueOf(it.getString("v")), MixEq.valueOf(it.getString("e")),
                    MixFilter.valueOf(it.getString("f")), it.getInt("b").coerceIn(1, 32), it.optBoolean("t", true), MixCustom.from(it.optJSONObject("c")))
            }.getOrNull()
        }
        /** 预设对应的具体曲线；自动和自定义不在这里（由 MixPlanner 决定） */
        fun of(p: MixPreset, bars: Int? = null): MixStyle = when (p) {
            MixPreset.FADE -> MixStyle(p, MixVol.EQUAL, MixEq.NONE, MixFilter.NONE, bars ?: 8, false)
            MixPreset.RISE -> MixStyle(p, MixVol.IN_SLOW_OUT_FAST, MixEq.SWAP, MixFilter.RISE, bars ?: 8, true)
            MixPreset.SWAP -> MixStyle(p, MixVol.LINEAR, MixEq.SWAP, MixFilter.NONE, bars ?: 8, true)
            MixPreset.CUT -> MixStyle(p, MixVol.LINEAR, MixEq.NONE, MixFilter.NONE, bars ?: 1, false)
            MixPreset.AUTO, MixPreset.CUSTOM -> MixStyle(p, bars = bars ?: 8)
        }
    }
}

/**
 * 一段具体的过渡：上一首播到 [outStart] 时下一首从 [inStart] 开始一起放，持续 [lenMs]。
 * [rateIn] 是下一首在过渡期间的播放速度（1 = 原速）。过了 [switchAt]（0..1）播放器把「正在播放」换成下一首。
 */
data class MixPlan(
    val outStart: Long,
    val inStart: Long,
    val lenMs: Long,
    val style: MixStyle,
    val rateIn: Float = 1f,
    /** 两首都测出了节拍、速度够近、开了对齐节拍：过渡中按位置微调速度，保持鼓点对齐 */
    val locked: Boolean = false,
    val switchAt: Float = 0.5f,
)

/** 某个时刻两台播放器各自的参数 */
class MixFrame {
    var outGain = 1f; var inGain = 0f
    /** 低音增益（dB，≤ 0） */
    var outLow = 0f; var inLow = 0f
    /** 高通 / 低通截止频率（Hz，0 = 关） */
    var outHp = 0f; var inHp = 0f
    var outLp = 0f; var inLp = 0f
    /** 滤波力度 0..1（0 = 不滤）：上升 / 下沉作用在上一首，进场滤波作用在下一首 */
    var filt = 0f
}

object MixCurves {
    const val CUT_DB = -26f

    private fun ramp(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    private fun smooth(x: Float) = x * x * (3 - 2 * x)
    private fun expHz(from: Float, to: Float, x: Float) = (from * (to / from).toDouble().pow(x.toDouble())).toFloat()

    /** t：过渡进度 0..1 */
    fun frame(s: MixStyle, t0: Float, f: MixFrame = MixFrame()): MixFrame {
        val t = t0.coerceIn(0f, 1f)
        when (s.vol) {
            MixVol.LINEAR -> { f.outGain = 1 - t; f.inGain = t }
            MixVol.EQUAL -> { f.outGain = cos(t * PI / 2).toFloat(); f.inGain = sin(t * PI / 2).toFloat() }
            MixVol.IN_SLOW_OUT_FAST -> { f.inGain = smooth(ramp(t, 0f, 0.5f)); f.outGain = cos(ramp(t, 0.75f, 1f) * PI / 2).toFloat() }
            MixVol.IN_FAST_OUT_SLOW -> { f.inGain = smooth(ramp(t, 0f, 0.25f)); f.outGain = cos(ramp(t, 0.25f, 1f) * PI / 2).toFloat() }
        }
        when (s.eq) {
            MixEq.NONE -> { f.outLow = 0f; f.inLow = 0f }
            MixEq.SWAP -> { val x = smooth(ramp(t, 0.46f, 0.54f)); f.outLow = CUT_DB * x; f.inLow = CUT_DB * (1 - x) }
            MixEq.BLEND -> { val x = ramp(t, 0.25f, 0.75f); f.outLow = CUT_DB * x; f.inLow = CUT_DB * (1 - x) }
        }
        f.filt = when (s.filter) {
            MixFilter.NONE -> 0f
            MixFilter.RISE, MixFilter.SINK -> ramp(t, 0.05f, 1f)
            MixFilter.WASH -> 1f - ramp(t, 0f, 0.6f)
        }
        // 手动拉过的线盖掉按类型算的值
        s.curves?.lines?.forEach { (id, l) ->
            val v = l.at(t).coerceIn(0f, 1f)
            when (id) {
                MixLines.OUT_VOL -> { f.outGain = v }
                MixLines.IN_VOL -> { f.inGain = v }
                MixLines.OUT_BASS -> { f.outLow = CUT_DB * (1 - v) }
                MixLines.IN_BASS -> { f.inLow = CUT_DB * (1 - v) }
                MixLines.FILTER -> { if (s.filter != MixFilter.NONE) f.filt = v }
            }
        }
        f.outHp = 0f; f.inHp = 0f; f.outLp = 0f; f.inLp = 0f
        val a = f.filt
        if (a > 0f) {
            when (s.filter) {
                MixFilter.NONE -> {}
                MixFilter.RISE -> { f.outHp = expHz(30f, 1500f, a) }
                MixFilter.SINK -> { f.outLp = expHz(18000f, 350f, a) }
                MixFilter.WASH -> { f.inHp = expHz(30f, 1200f, a) }
            }
        }
        return f
    }
}
