package cc.catsuki.nekoplay

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 混音过渡的低音搁架 + 高通 + 低通（RBJ 双二阶），参数由主线程每帧写入。
 * 三个参数都是中性值时整块原样拷贝，不做任何计算。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MixProcessor : BaseAudioProcessor() {
    @Volatile var lowDb = 0f
    @Volatile var hpHz = 0f
    @Volatile var lpHz = 0f

    private class Bq {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var z1 = 0.0; var z2 = 0.0
        fun run(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
            b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        }
        fun reset() { z1 = 0.0; z2 = 0.0 }
    }

    private val maxCh = 8
    private val shelf = Array(maxCh) { Bq() }
    private val hp = Array(maxCh) { Bq() }
    private val lp = Array(maxCh) { Bq() }
    private var sr = 44100
    private var ch = 2
    private var float = false
    private val cur = FloatArray(3) { Float.NaN }
    private var dirty = false

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT && f.encoding != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(f)
        sr = f.sampleRate; ch = f.channelCount; float = f.encoding == C.ENCODING_PCM_FLOAT
        cur.fill(Float.NaN)
        return f
    }

    override fun onFlush() { resetAll() }
    override fun onReset() { resetAll(); cur.fill(Float.NaN) }
    private fun resetAll() { for (i in 0 until maxCh) { shelf[i].reset(); hp[i].reset(); lp[i].reset() }; dirty = false }

    private fun coeffs(l: Float, h: Float, p: Float) {
        if (l != cur[0]) {
            val a = 10.0.pow(l / 40.0); val w = 2 * PI * 180.0 / sr; val cs = cos(w); val al = sin(w) / 2 * sqrt(2.0)
            val sa = 2 * sqrt(a) * al
            for (b in shelf) b.set(a * ((a + 1) - (a - 1) * cs + sa), 2 * a * ((a - 1) - (a + 1) * cs), a * ((a + 1) - (a - 1) * cs - sa),
                (a + 1) + (a - 1) * cs + sa, -2 * ((a - 1) + (a + 1) * cs), (a + 1) + (a - 1) * cs - sa)
            cur[0] = l
        }
        if (h != cur[1] && h > 0f) {
            val w = 2 * PI * h.coerceAtMost(sr * 0.45f) / sr; val cs = cos(w); val al = sin(w) / (2 * 0.707)
            for (b in hp) b.set((1 + cs) / 2, -(1 + cs), (1 + cs) / 2, 1 + al, -2 * cs, 1 - al)
        }
        cur[1] = h
        if (p != cur[2] && p > 0f) {
            val w = 2 * PI * p.coerceAtMost(sr * 0.45f) / sr; val cs = cos(w); val al = sin(w) / (2 * 0.707)
            for (b in lp) b.set((1 - cs) / 2, 1 - cs, (1 - cs) / 2, 1 + al, -2 * cs, 1 - al)
        }
        cur[2] = p
    }

    override fun queueInput(input: ByteBuffer) {
        val n = input.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        val l = lowDb; val h = hpHz; val p = lpHz
        if (l == 0f && h == 0f && p == 0f) {
            if (dirty) resetAll()
            out.put(input); out.flip(); return
        }
        dirty = true
        coeffs(l, h, p)
        val src = input.order(ByteOrder.nativeOrder())
        val bytes = if (float) 4 else 2
        val frames = n / (bytes * ch)
        val chans = ch.coerceAtMost(maxCh)
        for (f in 0 until frames) {
            for (c in 0 until ch) {
                var x = if (float) src.float.toDouble() else src.short / 32768.0
                if (c < chans) {
                    if (l != 0f) x = shelf[c].run(x)
                    if (h > 0f) x = hp[c].run(x)
                    if (p > 0f) x = lp[c].run(x)
                }
                if (float) out.putFloat(x.toFloat())
                else out.putShort((x * 32768.0).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        // 不足一帧的尾巴原样带过
        while (src.hasRemaining()) out.put(src.get())
        out.flip()
    }
}
