package cc.catsuki.nekoplay

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VolumeNormTest {
    @BeforeTest
    fun setUp() {
        TestEnv.init()
        VolumeNorm.setSong(false)
        VolumeNorm.setPodcast(true)
    }

    /** 交错立体声：左右同一个 1 kHz 正弦，幅度 [amp]；[silentSec] 秒静音接在后面 */
    private fun sine(sr: Int, sec: Double, amp: Double, ch: Int = 2, silentSec: Double = 0.0): FloatArray {
        val n = (sr * sec).toInt(); val z = (sr * silentSec).toInt()
        val out = FloatArray((n + z) * ch)
        for (i in 0 until n) { val v = (amp * sin(2 * PI * 1000.0 * i / sr)).toFloat(); for (c in 0 until ch) out[i * ch + c] = v }
        return out
    }

    private fun measure(sr: Int, ch: Int, pcm: FloatArray, chunk: Int = 1000): LoudnessResult? {
        val m = LoudnessMeter()
        m.format(sr, ch)
        var off = 0
        val buf = FloatArray(chunk * ch)
        while (off < pcm.size) {
            val n = minOf(buf.size, pcm.size - off)
            pcm.copyInto(buf, 0, off, off + n)
            m.pcm(buf, n / ch)
            off += n
        }
        return m.result()
    }

    @Test
    fun sineLevelsMatchBs1770() {
        // EBU Tech 3341：1 kHz 正弦、两个声道 -23 dBFS → -23 LUFS（容差 ±0.1）
        for (sr in listOf(32000, 44100, 48000)) {
            val amp = Math.pow(10.0, -23.0 / 20.0)
            val r = assertNotNull(measure(sr, 2, sine(sr, 10.0, amp)))
            assertTrue(abs(r.lufs + 23f) < 0.1f, "sr=$sr lufs=${r.lufs}")
            assertTrue(abs(r.peakDb + 23f) < 0.05f, "sr=$sr peak=${r.peakDb}")
        }
    }

    @Test
    fun silenceIsGatedAndMonoCountsAsBothSpeakers() {
        val sr = 48000
        val amp = Math.pow(10.0, -20.0 / 20.0)
        val plain = assertNotNull(measure(sr, 2, sine(sr, 8.0, amp)))
        // 后面接 30 秒静音：绝对门限把静音剔掉，响度不变
        val padded = assertNotNull(measure(sr, 2, sine(sr, 8.0, amp, silentSec = 30.0)))
        assertTrue(abs(plain.lufs - padded.lufs) < 0.15f, "${plain.lufs} vs ${padded.lufs}")
        // 单声道文件两边喇叭都放：和同内容的立体声一样响
        val mono = assertNotNull(measure(sr, 1, sine(sr, 8.0, amp, ch = 1)))
        assertTrue(abs(mono.lufs - plain.lufs) < 0.05f, "${mono.lufs} vs ${plain.lufs}")
        // 全静音、不到 400ms：没有结果
        assertNull(measure(sr, 2, FloatArray(sr * 2 * 3)))
        assertNull(measure(sr, 2, sine(sr, 0.3, amp)))
    }

    @Test
    fun widerStereoIsLouderThanMonoDownmixWouldSay() {
        // 左右不相关的噪声：按声道功率相加，比两路先混成单声道再测响约 3 dB（旧实现的误差来源）
        val sr = 44100; val n = sr * 6
        val rnd = Random(7)
        val wide = FloatArray(n * 2) { (rnd.nextFloat() - 0.5f) * 0.4f }
        val mid = FloatArray(n) { (wide[it * 2] + wide[it * 2 + 1]) / 2f }
        val a = assertNotNull(measure(sr, 2, wide)).lufs
        val b = assertNotNull(measure(sr, 1, mid)).lufs // 单声道按两路计，正好等于把混音放两边
        assertTrue(a - b in 2.5f..3.5f, "wide=$a mono=$b")
    }

    @Test
    fun gainTargetsLoudnessAndNeverClips() {
        // 响的歌压到 -14
        assertEquals(-6f, VolumeNorm.gainDb(-8f, -0.1f), 1e-4f)
        // 安静但峰值有余量：提升到目标
        assertEquals(6f, VolumeNorm.gainDb(-20f, -12f), 1e-4f)
        // 安静但峰值已接近满幅：只提升到峰值 -1 dBFS
        assertEquals(2f, VolumeNorm.gainDb(-20f, -3f), 1e-4f)
        // 峰值已经过了 -1 dBFS：不提升
        assertEquals(0f, VolumeNorm.gainDb(-20f, -0.2f), 1e-4f)
        // 提升上限
        assertEquals(VolumeNorm.MAX_BOOST_DB, VolumeNorm.gainDb(-40f, -40f), 1e-4f)
        // 压低下限
        assertEquals(VolumeNorm.MAX_CUT_DB, VolumeNorm.gainDb(10f, 0f), 1e-4f)
        // 测不出（静音）不动
        assertEquals(0f, VolumeNorm.gainDb(Float.NaN, 0f), 1e-4f)
        assertEquals(1f, VolumeNorm.linear(0f), 1e-6f)
        assertEquals(0.5f, VolumeNorm.linear(-6.0206f), 1e-4f)
    }

    @Test
    fun disabledTracksGetUnityGain() {
        val song = Track("p:vn-off", "Song", "Artist", "Album", 180_000L, null)
        assertEquals(0f, VolumeNorm.gainDbFor(song), 1e-6f)
    }

    @Test
    fun separatesSongAndPodcastToggles() {
        val song = Track("p:1", "Song", "Artist", "Album", 180_000L, null)
        val podcast = Track("radio:9", "Ep 1", "Host", "科技播客", 600_000L, null)

        assertFalse(VolumeNorm.enabledFor(song))
        assertTrue(VolumeNorm.enabledFor(podcast))

        VolumeNorm.setSong(true)
        VolumeNorm.setPodcast(false)
        assertTrue(VolumeNorm.enabledFor(song))
        assertFalse(VolumeNorm.enabledFor(podcast))
    }

    @Test
    fun chunkSizeDoesNotChangeTheResult() {
        val sr = 44100
        val rnd = Random(3)
        val pcm = FloatArray(sr * 5 * 2) { (rnd.nextFloat() - 0.5f) * 0.3f * sqrt((it % 7 + 1).toFloat()) }
        val a = assertNotNull(measure(sr, 2, pcm, chunk = 17)).lufs
        val b = assertNotNull(measure(sr, 2, pcm, chunk = 4096)).lufs
        assertEquals(a, b, 1e-4f)
    }
}
