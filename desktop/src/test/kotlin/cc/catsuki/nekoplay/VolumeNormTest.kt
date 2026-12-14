package cc.catsuki.nekoplay

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VolumeNormTest {
    @BeforeTest
    fun setUp() {
        TestEnv.init()
        VolumeNorm.setSong(false)
        VolumeNorm.setPodcast(true)
    }

    @Test
    fun analyzesQuietAndLoudSignalsWithoutClipping() {
        // 很轻的信号：放大但受 MAX_GAIN 上限约束
        val quiet = FloatArray(1000) { if (it % 2 == 0) 0.05f else -0.05f }
        val quietGain = VolumeNorm.analyzePcm(quiet)
        assertTrue(quietGain > 1.5f && quietGain <= VolumeNorm.MAX_GAIN)

        // 很响的信号：衰减到目标响度
        val loud = FloatArray(1000) { if (it % 2 == 0) 0.80f else -0.80f }
        val loudGain = VolumeNorm.analyzePcm(loud)
        assertTrue(loudGain < 0.5f && loudGain >= VolumeNorm.MIN_GAIN)

        // 带高尖峰的低 RMS 信号：必须受峰值防削波限制
        val spiky = FloatArray(1000) { if (it == 0) 0.95f else 0.05f }
        val spikyGain = VolumeNorm.analyzePcm(spiky)
        assertTrue(0.95f * spikyGain <= VolumeNorm.PEAK_CEILING + 0.001f)

        // 静音返回中性 1.0
        assertEquals(1f, VolumeNorm.analyzePcm(FloatArray(512)))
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
}
