package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.MixDsp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MixDspTest {
    private val sr = MixDsp.SR

    /** 底鼓（每拍）+ 军鼓（2、4 拍）+ 和弦长音；lead 秒静音开头 */
    private fun song(bpm: Double, seconds: Int, chord: List<Int>, lead: Double = 0.0, offsetBeats: Int = 0): FloatArray {
        val n = sr * seconds
        val out = FloatArray(n)
        val beat = 60.0 / bpm
        val rnd = Random(7)
        var k = 0
        while (true) {
            val t0 = lead + k * beat
            val s0 = (t0 * sr).toInt(); if (s0 >= n) break
            val kick = (k + offsetBeats) % 4 == 0
            for (i in 0 until (0.25 * sr).toInt()) {
                val s = s0 + i; if (s >= n) break
                val t = i.toDouble() / sr
                val f = 50 + 90 * exp(-t * 30)
                out[s] += ((if (kick) 1.0 else 0.6) * sin(2 * PI * f * t) * exp(-t * 12)).toFloat()
                if ((k + offsetBeats) % 2 == 1 && i < sr / 10) out[s] += (0.25 * (rnd.nextDouble() * 2 - 1) * exp(-t * 30)).toFloat()
            }
            k++
        }
        val start = (lead * sr).toInt()
        for (s in start until n) {
            val t = s.toDouble() / sr
            var v = 0.0
            for (m in chord) { val f = 440.0 * 2.0.pow((m - 69) / 12.0); v += sin(2 * PI * f * t) + 0.4 * sin(4 * PI * f * t) }
            out[s] += (0.08 * v).toFloat()
        }
        return out
    }

    @Test fun tempoAndPhase() {
        for (bpm in listOf(98.0, 111.0, 124.0, 140.0)) {
            val a = MixDsp.analyze(song(bpm, 40, listOf(57, 60, 64), lead = 1.5))
            assertTrue(abs(a.bpm - bpm) < 0.6, "bpm $bpm -> ${a.bpm}")
            // 强拍落在 1.5 秒起的某个整小节上（允许一帧误差）
            val bar = 4 * 60_000.0 / bpm
            val rel = ((a.downbeatMs - 1500) % bar + bar) % bar
            assertTrue(rel < 40 || bar - rel < 40, "downbeat ${a.downbeatMs} bar $bar rel $rel")
            assertTrue(abs(a.soundStartMs - 1500) < 80, "sound start ${a.soundStartMs}")
        }
    }

    /** 只听开头 90 秒测出来的拍子，放到第 5 分钟还对得上（私人 FM 的红点） */
    @Test fun beatsStayInTime() {
        for (bpm in listOf(93.7, 111.0, 128.0)) {
            val g = MixDsp.beats(song(bpm, 90, listOf(57, 60, 64), lead = 1.5))!!
            assertTrue(abs(60_000 / g.beatMs - bpm) < .05, "bpm $bpm -> ${60_000 / g.beatMs}")
            for (beat in listOf(0, 100, (300 * bpm / 60).toInt())) {
                val s = g.since((1_500 + beat * 60_000 / bpm).toFloat())
                assertTrue(minOf(s, g.beatMs - s) < 70, "$bpm BPM 第 $beat 拍差 $s / ${g.beatMs}")
            }
        }
        assertNull(MixDsp.beats(FloatArray(sr * 20)), "静音没有拍子")
        assertNull(MixDsp.beats(FloatArray(100)))
    }

    @Test fun keyAndCamelot() {
        // A 小调（A C E + 低音 A）→ 8A；C 大调（C E G）→ 8B；G 大调 → 9B；C 小调 → 5A
        assertEquals("8A", MixDsp.analyze(song(120.0, 20, listOf(45, 57, 60, 64))).camelot)
        assertEquals("8B", MixDsp.analyze(song(120.0, 20, listOf(48, 60, 64, 67))).camelot)
        assertEquals("9B", MixDsp.analyze(song(120.0, 20, listOf(43, 55, 59, 62))).camelot)
        assertEquals("5A", MixDsp.analyze(song(120.0, 20, listOf(48, 60, 63, 67))).camelot)
        assertTrue(MixDsp.harmonic(21, 0))   // 8A 和 8B
        assertTrue(MixDsp.harmonic(0, 7))    // 8B 和 9B
        assertTrue(!MixDsp.harmonic(0, 6))   // 8B 和 2B
    }

    @Test fun silenceHasNoBeat() {
        val a = MixDsp.analyze(FloatArray(sr * 10))
        assertEquals(0f, a.bpm)
        assertEquals(-1, MixDsp.analyze(FloatArray(100)).key)
    }
    /** 存盘再读回来，字段和波形都一样；版本不对或文件截断时返回 null */
    @Test fun saveAndLoad() {
        val a = MixDsp.analyze(song(124.0, 20, listOf(48, 60, 64, 67)))
        val f = kotlin.io.path.createTempFile("mix", ".bin").toFile()
        try {
            MixAnalysis.write(f, a)
            val b = MixAnalysis.read(f)!!
            assertEquals(listOf(a.durationMs, a.downbeatMs, a.soundStartMs, a.soundEndMs), listOf(b.durationMs, b.downbeatMs, b.soundStartMs, b.soundEndMs))
            assertEquals(a.bpm, b.bpm); assertEquals(a.key, b.key); assertEquals(a.blockMs, b.blockMs)
            assertTrue(a.amp.contentEquals(b.amp) && a.lo.contentEquals(b.lo) && a.mid.contentEquals(b.mid) && a.hi.contentEquals(b.hi))
            f.writeBytes(f.readBytes().copyOf(f.length().toInt() - 1))
            assertEquals(null, MixAnalysis.read(f))
        } finally { f.delete() }
    }

    /** 实数 FFT（半长复数 FFT 再拆开）和直接按定义算的 DFT 功率一致 */
    @Test fun realFftMatchesDft() {
        val n = 64
        val rnd = Random(3)
        val x = FloatArray(n) { (rnd.nextDouble() * 2 - 1).toFloat() }
        val out = FloatArray(n / 2)
        cc.catsuki.nekoplay.mix.RealFft.of(n).power(x, out, 0, n / 2 - 1)
        for (k in 0 until n / 2) {
            var re = 0.0; var im = 0.0
            for (i in 0 until n) { re += x[i] * kotlin.math.cos(2 * PI * k * i / n); im -= x[i] * sin(2 * PI * k * i / n) }
            val want = re * re + im * im
            assertTrue(abs(out[k] - want) < 1e-3 * (1 + want), "bin $k: ${out[k]} vs $want")
        }
    }

    /** 起音检测用的快速对数：1 到 1e6 之间和系统 ln 差不到 1e-4 */
    @Test fun lnFastIsClose() {
        var x = 1f
        while (x < 1e6f) {
            assertTrue(abs(MixDsp.lnFast(x) - kotlin.math.ln(x)) < 1e-4f, "ln $x")
            x *= 1.37f
        }
    }
}
