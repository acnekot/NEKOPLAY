package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** iOS 画中画桌面歌词（#154）：逐字 / 逐句 / 无歌词 / 译文切换 / 长句滚动 / AirPlay 同步 */
class PipLyricStateTest {
    private val t1 = Track("p154_1", "夜曲", "周杰伦", "十一月的萧邦", 220_000, null)
    private val t2 = Track("p154_2", "纯音乐", "乐队", "专辑", 180_000, null)
    private val hp = AudioOut.Route(AudioOut.AIRPLAY, "客厅 HomePod", "uid-pip-hp")

    private val karaokeLines = listOf(
        LyricLine(
            1000, "为你弹奏萧邦的夜曲", "Playing Chopin's nocturne for you",
            listOf(Word(1000, 1000, "为你弹奏"), Word(2000, 1000, "萧邦的夜曲")),
        ),
        LyricLine(4000, "纪念我死去的爱情", null),
    )

    @BeforeTest fun setUp() { TestEnv.init(); clean() }
    @AfterTest fun tearDown() = clean()
    private fun clean() { AudioOut.setTune(hp, 0); LyricOffset.set(t1.id, 0); AudioOut.update(AudioOut.Route()) }

    @Test fun noLyricsShowsPlaceholderWithoutStaleContent() {
        val f1 = PipLyricState.compute(t1, karaokeLines, 1500, playing = true, buffering = false, lineMode = 2, karaoke = true)
        assertTrue(f1.hasLyrics)
        assertEquals("为你弹奏萧邦的夜曲", f1.main)
        // 切到无歌词曲目时显示「暂无歌词」，不残留上一首内容
        val f2 = PipLyricState.compute(t2, emptyList(), 5000, playing = true, buffering = false, lineMode = 2, karaoke = true)
        assertFalse(f2.hasLyrics)
        assertEquals(tr("暂无歌词"), f2.main)
        assertEquals("", f2.sub)
        assertEquals(0f, f2.progress)
    }

    @Test fun karaokeWordProgressAndLineMode() {
        // 1500ms：第一个词（4字）播了一半 -> 2/9
        val mid = PipLyricState.compute(t1, karaokeLines, 1500, playing = true, buffering = false, lineMode = 1, karaoke = true)
        assertTrue(mid.karaoke)
        assertEquals("Playing Chopin's nocturne for you", mid.sub)
        assertTrue(mid.progress in 0.20f..0.25f, "progress=${mid.progress}")

        // lineMode = 2：第二行显示下一句而不是译文
        val nextMode = PipLyricState.compute(t1, karaokeLines, 2500, playing = true, buffering = false, lineMode = 2, karaoke = true)
        assertEquals("纪念我死去的爱情", nextMode.sub)
        assertTrue(nextMode.progress in 0.65f..0.80f, "progress=${nextMode.progress}")

        // lineMode = 0：单行模式无副行
        val single = PipLyricState.compute(t1, karaokeLines, 2500, playing = true, buffering = false, lineMode = 0, karaoke = true)
        assertEquals("", single.sub)

        // 逐句歌词（无 words）整句高亮
        val lineOnly = PipLyricState.compute(t1, karaokeLines, 4200, playing = true, buffering = false, lineMode = 2, karaoke = true)
        assertFalse(lineOnly.karaoke)
        assertEquals("纪念我死去的爱情", lineOnly.main)
        assertEquals(1f, lineOnly.progress)
    }

    @Test fun longLineScrollKeepsActivePortionReadable() {
        assertEquals(0f, PipLyricState.scrollOffset(500f, 800f, 0.5f))
        assertEquals(0f, PipLyricState.scrollOffset(1600f, 800f, 0.1f))
        assertEquals(400f, PipLyricState.scrollOffset(1600f, 800f, 0.5f))
        assertEquals(800f, PipLyricState.scrollOffset(1600f, 800f, 0.95f))
    }

    @Test fun syncPosUsesSongOffsetAndAirPlayTune() {
        LyricOffset.set(t1.id, -100)
        AudioOut.setTune(hp, 300)
        AudioOut.update(hp)
        assertEquals(5200L, PipLyricState.syncPosMs(t1.id, 5000L))
        // 切回本机后自动去掉 AirPlay 设备微调
        AudioOut.update(AudioOut.Route())
        assertEquals(4900L, PipLyricState.syncPosMs(t1.id, 5000L))
    }

    @Test fun translationsPresent() {
        for (s in listOf("当前设备或系统版本不支持画中画", "通过系统画中画浮窗显示歌词，切到主屏幕或其他应用后继续更新", "桌面歌词 · 已开启")) {
            assertTrue(s in I18nDict.en, "缺英文：$s")
            assertTrue(s in I18nDict.ja, "缺日文：$s")
        }
    }
}
