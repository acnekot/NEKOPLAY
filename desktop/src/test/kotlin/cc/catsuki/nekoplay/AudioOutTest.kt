package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** AirPlay 输出（#145）：歌词微调每台设备单独记，切回本机或换设备不沿用；改每首歌的偏移时不把设备微调存进去 */
class AudioOutTest {
    private val hp = AudioOut.Route(AudioOut.AIRPLAY, "客厅 HomePod", "uid-hp")
    private val tv = AudioOut.Route(AudioOut.AIRPLAY, "卧室 Apple TV", "uid-tv")
    private val speaker = AudioOut.Route(AudioOut.LOCAL, "扬声器", "uid-spk")
    private val song = "_t145"

    @BeforeTest fun setUp() { TestEnv.init(); clean() }
    @AfterTest fun tearDown() = clean()
    private fun clean() { AudioOut.setTune(hp, 0); AudioOut.setTune(tv, 0); LyricOffset.set(song, 0); AudioOut.update(AudioOut.Route()) }

    @Test fun tunePerDevice() {
        AudioOut.setTune(hp, 300)
        AudioOut.update(hp)
        assertEquals(300, AudioOut.lyricMs)
        AudioOut.update(tv)
        assertEquals(0, AudioOut.lyricMs, "换到别的 AirPlay 设备不沿用")
        AudioOut.update(speaker)
        assertEquals(0, AudioOut.lyricMs, "切回本机不沿用")
        AudioOut.setTune(speaker, 500)
        assertEquals(0, AudioOut.tuneOf(speaker), "本机不记微调")
        AudioOut.update(hp)
        assertEquals(300, AudioOut.lyricMs, "切回来还记得")
    }

    @Test fun clamped() {
        AudioOut.setTune(hp, 99_000)
        assertEquals(AudioOut.MAX, AudioOut.tuneOf(hp))
        AudioOut.setTune(hp, -99_000)
        assertEquals(-AudioOut.MAX, AudioOut.tuneOf(hp))
    }

    @Test fun lyricOffsetAddsDeviceTune() {
        LyricOffset.set(song, -200)
        AudioOut.setTune(hp, 300)
        AudioOut.update(hp)
        assertEquals(100, LyricOffset.of(song))
        assertEquals(-200, LyricOffset.song(song), "每首歌自己的偏移不含设备微调")
        AudioOut.update(speaker)
        assertEquals(-200, LyricOffset.of(song))
    }

    @Test fun desktopHasNoPicker() {
        assertTrue(!AudioOut.pickable)
        assertTrue(AudioOut.AIRPLAY !in Plat.impl.systemPanels)
    }

    @Test fun translated() {
        for (s in listOf("正在通过 AirPlay 播放", "当前输出", "歌词同步", "按系统补偿", "提前 0.1 秒", "推后 0.1 秒")) {
            assertTrue(s in I18nDict.en, "缺英文：$s")
            assertTrue(s in I18nDict.ja, "缺日文：$s")
        }
    }
}
