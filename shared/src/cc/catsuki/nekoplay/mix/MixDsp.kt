package cc.catsuki.nekoplay.mix

import cc.catsuki.nekoplay.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 一首歌的分析结果（混音过渡用）。时间都是毫秒。
 * 波形按 [blockMs] 一格：amp 是这一格的峰值，lo / mid / hi 是三段频率各占多少（0..255）。
 */
class TrackAnalysis(
    val durationMs: Long,
    /** 0 = 没测出节拍 */
    val bpm: Float,
    /** 第一个小节线（强拍）在哪 */
    val downbeatMs: Long,
    /** 0..11 大调（C=0），12..23 小调（Cm=12）；-1 = 没测出 */
    val key: Int,
    /** 第一处有声音的地方 / 最后一处有声音的地方 */
    val soundStartMs: Long,
    val soundEndMs: Long,
    val blockMs: Float,
    val amp: ByteArray,
    val lo: ByteArray,
    val mid: ByteArray,
    val hi: ByteArray,
) {
    val beatMs: Float get() = if (bpm > 0) 60_000f / bpm else 0f
    val barMs: Float get() = beatMs * 4
    /** Camelot 调号（8B、5A……） */
    val camelot: String? get() = MixDsp.camelot(key)
    /** 把 t 吸附到最近的拍子上（没测出节拍就原样返回） */
    fun snapBeat(t: Long): Long {
        if (bpm <= 0) return t
        val n = roundL((t - downbeatMs) / beatMs)
        return (downbeatMs + n * beatMs).toLong()
    }
    /** t 之后（含）的第一个小节线 */
    fun nextBar(t: Long): Long {
        if (bpm <= 0) return t
        val n = kotlin.math.ceil((t - downbeatMs) / barMs.toDouble()).toLong()
        return (downbeatMs + n * barMs).toLong()
    }
    /** t 之前（含）的最后一个小节线 */
    fun prevBar(t: Long): Long {
        if (bpm <= 0) return t
        val n = kotlin.math.floor((t - downbeatMs) / barMs.toDouble()).toLong()
        return (downbeatMs + n * barMs).toLong()
    }
}

/** 纯计算：节拍、调性、波形。输入单声道 PCM（[SR] Hz） */
/** 和 Math.round 一样的四舍五入（iOS 没有 java.lang.Math） */
internal fun roundL(x: Double): Long = kotlin.math.floor(x + 0.5).toLong()
internal fun roundL(x: Float): Long = roundL(x.toDouble())

object MixDsp {
    const val SR = 11025
    private const val HOP = 256
    private const val WIN = 1024
    private const val KEY_WIN = 4096
    private val NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

    fun keyName(key: Int): String? = when (key) { in 0..11 -> NAMES[key]; in 12..23 -> NAMES[key - 12] + "m"; else -> null }

    fun camelot(key: Int): String? = when (key) {
        in 0..11 -> "${(key * 7 % 12 + 7) % 12 + 1}B"
        in 12..23 -> "${((key - 12 + 3) * 7 % 12 + 7) % 12 + 1}A"
        else -> null
    }

    /** 两个调在 Camelot 轮上是否顺（同号、相邻号、同号换大小调） */
    fun harmonic(a: Int, b: Int): Boolean {
        val ca = camelot(a) ?: return false; val cb = camelot(b) ?: return false
        val na = ca.dropLast(1).toInt(); val nb = cb.dropLast(1).toInt()
        val d = min((na - nb + 12) % 12, (nb - na + 12) % 12)
        return if (ca.last() == cb.last()) d <= 1 else d == 0
    }

    fun analyze(pcm: FloatArray, n: Int = pcm.size): TrackAnalysis {
        val frames = max(0, (n - WIN) / HOP + 1)
        val fps = SR.toFloat() / HOP
        val hann = window(WIN)
        val fft = RealFft.of(WIN)
        val buf = FloatArray(WIN); val mag2 = FloatArray(WIN / 2)
        val half = WIN / 2
        val binHz = SR.toFloat() / WIN
        val loBin = (250 / binHz).toInt(); val midBin = (2000 / binHz).toInt(); val fluxTop = (5000 / binHz).toInt()
        val prev = FloatArray(fluxTop)
        val onset = FloatArray(frames)
        val bassOn = FloatArray(frames)
        val eLo = FloatArray(frames); val eMid = FloatArray(frames); val eHi = FloatArray(frames)
        for (f in 0 until frames) {
            val o = f * HOP
            for (i in 0 until WIN) buf[i] = pcm[o + i] * hann[i]
            fft.power(buf, mag2, 1, half - 1)
            var flux = 0f; var bf = 0f; var l = 0f; var m = 0f; var h = 0f
            for (k in 1 until half) {
                val p = mag2[k]
                // 只有 5 kHz 以下参与起音检测，上面的频段不用算对数
                if (k < fluxTop) {
                    val lg = lnFast(1f + 100f * sqrt(p))
                    val d = lg - prev[k]
                    if (d > 0) { flux += d; if (k < loBin) bf += d }
                    prev[k] = lg
                }
                when { k < loBin -> l += p; k < midBin -> m += p; else -> h += p }
            }
            onset[f] = flux; bassOn[f] = bf; eLo[f] = l; eMid[f] = m; eHi[f] = h
        }
        val env = normalizeOnset(onset, fps)
        val (bpm, phase) = tempo(env, fps)
        // 起音包络比真实起音早约 3 帧（窗口后沿先碰到鼓点，谱通量在窗口约 3/4 处最大），对齐时补回来
        val downbeat = if (bpm > 0) downbeat(normalizeOnset(bassOn, fps), fps, bpm, phase) + 3f else 0f
        // 波形：两帧一格（约 46ms）
        val per = 2
        val blocks = (frames + per - 1) / per
        val amp = ByteArray(blocks); val lo = ByteArray(blocks); val mid = ByteArray(blocks); val hi = ByteArray(blocks)
        var peakMax = 1e-6f
        val peaks = FloatArray(blocks)
        for (b in 0 until blocks) {
            val s0 = b * per * HOP; val s1 = min(n, s0 + per * HOP)
            var p = 0f; for (i in s0 until s1) { val a = abs(pcm[i]); if (a > p) p = a }
            peaks[b] = p; if (p > peakMax) peakMax = p
            var l = 0f; var m = 0f; var h = 0f
            for (f in b * per until min(frames, b * per + per)) { l += eLo[f]; m += eMid[f]; h += eHi[f] }
            // 高频能量天然小，按听感加权后再分比例
            val lw = sqrt(l); val mw = sqrt(m) * 1.6f; val hw = sqrt(h) * 3f
            val sum = lw + mw + hw + 1e-9f
            lo[b] = (lw / sum * 255).toInt().toByte(); mid[b] = (mw / sum * 255).toInt().toByte(); hi[b] = (hw / sum * 255).toInt().toByte()
        }
        for (b in 0 until blocks) amp[b] = (peaks[b] / peakMax * 255).toInt().coerceIn(0, 255).toByte()
        val blockMs = per * HOP * 1000f / SR
        val gate = peakMax * 0.03f
        val first = peaks.indexOfFirst { it > gate }.coerceAtLeast(0)
        val last = peaks.indexOfLast { it > gate }.let { if (it < 0) blocks - 1 else it }
        return TrackAnalysis(
            durationMs = n * 1000L / SR, bpm = bpm, downbeatMs = (downbeat * 1000 / fps).toLong(), key = key(pcm, n),
            soundStartMs = (first * blockMs).toLong(), soundEndMs = ((last + 1) * blockMs).toLong(),
            blockMs = blockMs, amp = amp, lo = lo, mid = mid, hi = hi,
        )
    }

    /** 只测拍子：不算调性和波形，BPM 也不取整（取整差的那一点，放几分钟后就对不上拍了） */
    internal fun beats(pcm: FloatArray): BeatGrid? {
        val frames = max(0, (pcm.size - WIN) / HOP + 1)
        val fps = SR.toFloat() / HOP
        val top = (5000 / (SR.toFloat() / WIN)).toInt()
        val hann = window(WIN)
        val fft = RealFft.of(WIN)
        val buf = FloatArray(WIN); val mag2 = FloatArray(WIN / 2)
        val prev = FloatArray(top); val onset = FloatArray(frames)
        for (f in 0 until frames) {
            for (i in 0 until WIN) buf[i] = pcm[f * HOP + i] * hann[i]
            fft.power(buf, mag2, 1, top - 1)
            var flux = 0f
            for (k in 1 until top) {
                val lg = lnFast(1f + 100f * sqrt(mag2[k]))
                if (lg > prev[k]) flux += lg - prev[k]
                prev[k] = lg
            }
            onset[f] = flux
        }
        val (bpm, phase) = rawTempo(normalizeOnset(onset, fps), fps)
        // 和 analyze 一样补回起音包络早到的约 3 帧
        return BeatGrid.of(bpm, (phase + 3f) * 1000f / fps)
    }

    /** 减去 1 秒滑动平均、只留正值、归一化 */
    private fun normalizeOnset(x: FloatArray, fps: Float): FloatArray {
        val w = fps.toInt().coerceAtLeast(1)
        val out = FloatArray(x.size)
        var acc = 0.0
        for (i in x.indices) {
            acc += x[i]; if (i >= w) acc -= x[i - w]
            val mean = acc / min(i + 1, w)
            out[i] = max(0f, (x[i] - mean).toFloat())
        }
        val m = out.maxOrNull() ?: 0f
        if (m > 0) for (i in out.indices) out[i] /= m
        return out
    }

    /** 粗测（自相关 + 偏好 120 BPM 附近）后在整首歌上细扫 BPM 和相位；返回 (bpm, 第一拍所在帧) */
    internal fun tempo(env: FloatArray, fps: Float): Pair<Float, Float> = rawTempo(env, fps).let { (bpm, ph) -> roundL(bpm * 10) / 10f to ph }

    /** [tempo] 取整之前的结果 */
    private fun rawTempo(env: FloatArray, fps: Float): Pair<Float, Float> {
        if (env.size < fps * 8) return 0f to 0f
        var best = 0f; var bestLag = 0
        val minLag = (fps * 60 / 180).toInt(); val maxLag = (fps * 60 / 70).toInt() + 1
        // 先抹平一点：一拍不是整数帧时，整数延迟的自相关会散到相邻两格
        val sm = FloatArray(env.size) { i ->
            var v = env[i]; var w = 1f
            for (d in 1..2) { val k = if (d == 1) 0.6f else 0.25f; if (i - d >= 0) { v += env[i - d] * k; w += k }; if (i + d < env.size) { v += env[i + d] * k; w += k } }
            v / w
        }
        fun acf(lag: Int): Float {
            if (lag >= sm.size) return 0f
            var s = 0f
            for (i in lag until sm.size) s += sm[i] * sm[i - lag]
            return s / (sm.size - lag)
        }
        val ac = FloatArray(maxLag * 2 + 2) { acf(it) }
        for (lag in minLag..maxLag) {
            // 加上两倍周期的相关：只有半拍成立的「快一倍」和只有两拍成立的「慢一倍」都压下去
            val s = ac[lag] + 0.5f * ac[lag * 2]
            val bpm = fps * 60 / lag
            val w = exp(-0.5 * (ln(bpm / 120.0) / ln(2.0) / 0.9).let { it * it }).toFloat()
            val v = s * w
            if (v > best) { best = v; bestLag = lag }
        }
        if (bestLag == 0 || best <= 0f) return 0f to 0f
        val coarse = fps * 60 / bestLag
        // 一倍、两倍、一半三个候选：在整首歌上细扫，比「拍点上」和「两拍正中间」的起音之比，再乘偏好
        var pick = Triple(0f, 0f, -1f)
        for (c in floatArrayOf(coarse, coarse * 2, coarse / 2)) {
            if (c < 68f || c > 185f) continue
            var top = -1f; var bpm = c; var ph = 0f
            var b = c * 0.96f
            while (b <= c * 1.04f) {
                val (s, p) = bestPhase(env, fps * 60 / b)
                if (s > top) { top = s; bpm = b; ph = p }
                b += 0.02f
            }
            val period = fps * 60 / bpm
            val off = gridMean(env, ph + period / 2, period)
            val prior = exp(-0.5 * (ln(bpm / 120.0) / ln(2.0) / 0.9).let { it * it }).toFloat()
            val score = top / (off + 0.05f) * prior
            if (score > pick.third) pick = Triple(bpm, ph, score)
        }
        val mean = env.average().toFloat()
        val onGrid = gridMean(env, pick.second, fps * 60 / pick.first.coerceAtLeast(1f))
        // 太弱就当没有节拍（纯人声、古典）
        if (pick.first <= 0f || onGrid < mean * 2.2f) return 0f to 0f
        return pick.first to pick.second
    }

    private fun gridMean(env: FloatArray, start: Float, period: Float): Float {
        var t = start; var sum = 0f; var c = 0
        while (t < env.size - 1) {
            val i = t.toInt(); val fr = t - i
            sum += env[i] * (1 - fr) + env[i + 1] * fr; c++
            t += period
        }
        return if (c > 0) sum / c else 0f
    }

    private fun bestPhase(env: FloatArray, period: Float): Pair<Float, Float> {
        val steps = period.toInt().coerceAtLeast(1)
        var top = -1f; var ph = 0f
        for (s in 0 until steps) {
            val v = gridMean(env, s.toFloat(), period)
            if (v > top) { top = v; ph = s.toFloat() }
        }
        return top to ph
    }

    /** 四个拍位里低频起音最多的当强拍 */
    private fun downbeat(bass: FloatArray, fps: Float, bpm: Float, phase: Float): Float {
        val period = fps * 60 / bpm
        val score = FloatArray(4)
        var t = phase; var k = 0
        while (t < bass.size) { score[k % 4] += bass[t.toInt()]; t += period; k++ }
        val best = score.indices.maxByOrNull { score[it] } ?: 0
        return phase + best * period
    }

    // Krumhansl-Kessler 调性轮廓
    private val MAJOR = floatArrayOf(6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f)
    private val MINOR = floatArrayOf(6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f)

    internal fun key(pcm: FloatArray, n: Int): Int {
        if (n < KEY_WIN * 4) return -1
        val chroma = FloatArray(12)
        val hann = window(KEY_WIN)
        val fft = RealFft.of(KEY_WIN)
        val buf = FloatArray(KEY_WIN); val mag2 = FloatArray(KEY_WIN / 2)
        val binHz = SR.toFloat() / KEY_WIN
        val k0 = (55 / binHz).toInt().coerceAtLeast(1); val k1 = (2000 / binHz).toInt()
        val pc = IntArray(k1 + 1) { k -> if (k < k0) -1 else ((roundL(12 * ln(k * binHz / 261.6256) / ln(2.0)) % 12 + 12) % 12).toInt() }
        val frame = FloatArray(12)
        var o = 0
        while (o + KEY_WIN <= n) {
            for (i in 0 until KEY_WIN) buf[i] = pcm[o + i] * hann[i]
            // 只算 55 Hz–2 kHz 这几百个频点
            fft.power(buf, mag2, k0, k1)
            frame.fill(0f)
            for (k in k0..k1) frame[pc[k]] += sqrt(mag2[k])
            val s = frame.sum()
            if (s > 1e-6f) for (i in 0 until 12) chroma[i] += frame[i] / s
            o += KEY_WIN / 2
        }
        if (chroma.sum() <= 0f) return -1
        var best = -2f; var key = -1
        for (mode in 0..1) for (root in 0 until 12) {
            val prof = if (mode == 0) MAJOR else MINOR
            val r = corr(chroma) { prof[(it - root + 12) % 12] }
            if (r > best) { best = r; key = mode * 12 + root }
        }
        return key
    }

    private inline fun corr(x: FloatArray, y: (Int) -> Float): Float {
        val mx = x.average().toFloat(); var my = 0f; for (i in 0 until 12) my += y(i); my /= 12
        var num = 0f; var dx = 0f; var dy = 0f
        for (i in 0 until 12) { val a = x[i] - mx; val b = y(i) - my; num += a * b; dx += a * a; dy += b * b }
        return if (dx <= 0 || dy <= 0) 0f else num / sqrt(dx * dy)
    }

    /** Hann 窗 */
    private fun window(n: Int): FloatArray = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }

    /** ln(x)，x ≥ 1 时误差约 1e-5：拆成 2 的指数 + [1, 2) 上的级数，比系统 ln 快，起音检测够用 */
    internal fun lnFast(x: Float): Float {
        val bits = x.toRawBits()
        val e = ((bits ushr 23) and 0xff) - 127
        val m = Float.fromBits((bits and 0x7fffff) or 0x3f800000)
        val t = (m - 1f) / (m + 1f); val t2 = t * t
        return e * 0.6931472f + 2f * t * (1f + t2 * (1f / 3f + t2 * (0.2f + t2 * (1f / 7f + t2 / 9f))))
    }
}

/**
 * 实数输入的基 2 FFT：把 n 个实数当 n/2 个复数做一次半长 FFT，再拆回前半边频谱（比按复数做整长 FFT 快一倍）。
 * 旋转因子和位反转表建实例时算一次；实例不跨线程共用（每次分析各建各的）。
 */
internal class RealFft private constructor(private val n: Int) {
    private val m = n / 2
    private val re = FloatArray(m); private val im = FloatArray(m)
    private val t = Tables(n)

    /** 输入 x（长度 n，会被读不会改），输出 k 在 [from, to] 的功率 |X[k]|² 写进 out[k] */
    fun power(x: FloatArray, out: FloatArray, from: Int, to: Int) {
        val rev = t.rev
        for (i in 0 until m) { val j = rev[i]; re[j] = x[2 * i]; im[j] = x[2 * i + 1] }
        var len = 2
        while (len <= m) {
            val h = len / 2; val step = m / len
            var i = 0
            while (i < m) {
                for (k in 0 until h) {
                    val wr = t.cosM[k * step]; val wi = -t.sinM[k * step]
                    val a = i + k; val b = a + h
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
        for (k in from..to) {
            val c = if (k == 0) 0 else m - k
            val zr = re[k]; val zi = im[k]; val cr = re[c]; val ci = -im[c]
            val er = (zr + cr) * 0.5f; val ei = (zi + ci) * 0.5f
            val pr = (zi - ci) * 0.5f; val pi = -(zr - cr) * 0.5f
            val wc = t.cosN[k]; val ws = t.sinN[k]
            val xr = er + wc * pr + ws * pi; val xi = ei + wc * pi - ws * pr
            out[k] = xr * xr + xi * xi
        }
    }

    private class Tables(n: Int) {
        val m = n / 2
        val rev = IntArray(m).also { r ->
            var bits = 0; while (1 shl bits < m) bits++
            for (i in 0 until m) { var v = 0; var x = i; repeat(bits) { v = (v shl 1) or (x and 1); x = x shr 1 }; r[i] = v }
        }
        val cosM = FloatArray(m / 2) { cos(2 * PI * it / m).toFloat() }
        val sinM = FloatArray(m / 2) { sin(2 * PI * it / m).toFloat() }
        val cosN = FloatArray(m) { cos(2 * PI * it / n).toFloat() }
        val sinN = FloatArray(m) { sin(2 * PI * it / n).toFloat() }
    }

    companion object {
        fun of(n: Int): RealFft { require(n >= 4 && n and (n - 1) == 0); return RealFft(n) }
    }
}
