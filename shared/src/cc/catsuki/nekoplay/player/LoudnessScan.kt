package cc.catsuki.nekoplay

import kotlin.math.abs
import kotlin.math.log10

/** 平台解码器把 PCM 分块交过来（响度分析用）：先报格式，再一块块给交错的 float（-1..1） */
interface PcmSink {
    fun format(sampleRate: Int, channels: Int)
    /** [buf] 里前 [frames] 帧（每帧 channels 个样本）有效 */
    fun pcm(buf: FloatArray, frames: Int)
}

/** 一首歌的响度测量结果：整合响度（LUFS）和采样峰值（dBFS） */
data class LoudnessResult(val lufs: Float, val peakDb: Float)

/**
 * 整首歌的 EBU R128 / ITU-R BS.1770 整合响度（和 Spotify、YouTube、Apple 的响度标准化同一套算法），
 * 计算复用仪表的 [Loudness]（K 加权 → 400ms 块 → -70 LUFS 绝对门限 + -10 LU 相对门限），这里只管喂数据和峰值。
 * 单声道按两边喇叭同放计（和同内容的立体声一样响），多于两声道只取前两路。
 */
class LoudnessMeter : PcmSink {
    private var meter: Loudness? = null
    private var ch = 0
    private var peak = 0f

    override fun format(sampleRate: Int, channels: Int) {
        // 中途换格式（极少见）：按第一种格式继续
        if (meter != null || sampleRate <= 0 || channels <= 0) return
        meter = Loudness(sampleRate)
        ch = channels
    }

    override fun pcm(buf: FloatArray, frames: Int) {
        val m = meter ?: return
        val n = frames.coerceAtMost(buf.size / ch)
        var i = 0
        repeat(n) {
            val a = buf[i]
            val b = if (ch >= 2) buf[i + 1] else a
            val pa = abs(a); val pb = abs(b)
            if (pa > peak) peak = pa
            if (pb > peak) peak = pb
            m.push(a, b)
            i += ch
        }
    }

    /** 测完的结果；不到一个 400ms 块或全是静音时 null */
    fun result(): LoudnessResult? {
        val v = meter?.integrated() ?: return null
        if (v <= -70f) return null
        val pk = if (peak > 0f) (20.0 * log10(peak.toDouble())).toFloat() else -120f
        return LoudnessResult(v, pk)
    }
}
