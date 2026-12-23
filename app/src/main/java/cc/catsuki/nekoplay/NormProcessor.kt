package cc.catsuki.nekoplay

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * 音量均衡的增益：在 ExoPlayer 的处理链里乘，不受播放器音量上限 1 的限制（提升量已按峰值封顶，不会削波）。
 *
 * 无缝接歌时 ExoPlayer 不会在歌与歌之间通知处理器，而处理链比实际出声早几百毫秒，等「换歌了」的回调再改就晚了。
 * 所以按帧数自己算交界：每次打开 / 跳转前 [anchor] 告诉它接下来的数据从哪个位置开始，
 * 排好下一首时 [schedule] 给出这首的时长和下一首的增益，处理到交界那一帧就换。算不准（时长未知、没有锚点）时
 * 退回到换歌回调里 [advanced] 再换。增益变化 20ms 内平滑，不出咔哒声。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class NormProcessor : BaseAudioProcessor() {
    private val lock = Any()
    private var sr = 44100
    private var ch = 2
    private var float = false

    /** 目标增益（线性）和平滑中的当前增益 */
    private var target = 1f
    private var cur = 1f
    private var coef = 0f

    /** 下一首的增益与交界（这首内容的毫秒数），没有排歌时 NaN / -1 */
    private var nextGain = Float.NaN
    private var nextAtMs = -1L
    /** 处理器已经按帧数换到了下一首、换歌回调还没来 */
    private var switchedEarly = false

    /** 刷新后第一帧对应的内容位置（毫秒）；NaN = 不知道（不按帧数换） */
    private var baseMs = Double.NaN
    private var armedMs = -1L
    private var needBase = true
    private var frames = 0L

    // ---------- 主线程调用 ----------
    /** 即将打开 / 跳到 [ms]：下一次刷新后的数据从这里开始 */
    fun anchor(ms: Long) = synchronized(lock) { armedMs = ms.coerceAtLeast(0) }

    /** 打开新歌：直接用这个增益（新歌开头，不用过渡） */
    fun restart(gain: Float) = synchronized(lock) {
        target = gain; cur = gain
        nextGain = Float.NaN; nextAtMs = -1; switchedEarly = false
    }

    /** 正在放的这首改增益（平滑过去） */
    fun setCurrent(gain: Float) = synchronized(lock) { target = gain }

    /** 排好了下一首：这首内容放到 [endMs] 时换成 [gain]（时长未知传 -1） */
    fun schedule(gain: Float, endMs: Long) = synchronized(lock) {
        nextGain = gain; nextAtMs = endMs; switchedEarly = false
    }

    /** 下一首的增益更新了（测完了）：还没换就改排着的值，已经提前换了就改当前值 */
    fun updateNext(gain: Float) = synchronized(lock) {
        if (switchedEarly) target = gain else if (!nextGain.isNaN()) nextGain = gain
    }

    fun clearNext() = synchronized(lock) { nextGain = Float.NaN; nextAtMs = -1 }

    /** 换歌回调：处理器已经按帧数换过就只清标记，没换过（算不准）现在换 */
    fun advanced(gain: Float) = synchronized(lock) {
        if (!switchedEarly) target = gain
        switchedEarly = false
        nextGain = Float.NaN; nextAtMs = -1
    }

    // ---------- 播放线程 ----------
    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT && f.encoding != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(f)
        sr = f.sampleRate; ch = f.channelCount; float = f.encoding == C.ENCODING_PCM_FLOAT
        coef = exp(-1.0 / (0.02 * sr)).toFloat()
        return f
    }

    override fun onFlush() { synchronized(lock) { needBase = true; frames = 0 } }
    override fun onReset() { synchronized(lock) { needBase = true; frames = 0; baseMs = Double.NaN } }

    override fun queueInput(input: ByteBuffer) {
        val n = input.remaining()
        if (n == 0) return
        val bytes = if (float) 4 else 2
        val total = n / (bytes * ch)
        var switchAt = -1L
        var nextG = 1f
        synchronized(lock) {
            if (needBase) {
                needBase = false
                val armed = armedMs
                armedMs = -1
                if (armed >= 0) baseMs = armed.toDouble()
                else if (!nextGain.isNaN()) {
                    // 没人跳转却刷新了：通常是下一首格式不同、在交界处重新配置，正好在这里换
                    target = nextGain; cur = nextGain; nextGain = Float.NaN; nextAtMs = -1; switchedEarly = true; baseMs = 0.0
                } else baseMs = Double.NaN
            }
            if (!nextGain.isNaN() && nextAtMs > 0 && !baseMs.isNaN()) {
                val at = ((nextAtMs - baseMs) * sr / 1000.0).toLong() - frames
                if (at < total) { switchAt = at.coerceAtLeast(0); nextG = nextGain }
            }
        }
        val out = replaceOutputBuffer(n)
        val src = input.order(ByteOrder.nativeOrder())
        if (switchAt < 0 && target == 1f && cur == 1f) {
            out.put(input); out.flip()
            synchronized(lock) { frames += total }
            return
        }
        var g = cur
        var t = target
        val k = coef
        for (f in 0 until total) {
            if (f.toLong() == switchAt) {
                synchronized(lock) {
                    target = nextG; nextGain = Float.NaN; nextAtMs = -1; switchedEarly = true
                    baseMs = 0.0; frames = -f.toLong()
                }
                t = nextG
            }
            g = t + (g - t) * k
            if (kotlin.math.abs(g - t) < 1e-5f) g = t
            repeat(ch) {
                if (float) out.putFloat(src.float * g)
                else out.putShort((src.short * g).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        while (src.hasRemaining()) out.put(src.get())
        out.flip()
        synchronized(lock) { cur = g; frames += total }
    }
}
