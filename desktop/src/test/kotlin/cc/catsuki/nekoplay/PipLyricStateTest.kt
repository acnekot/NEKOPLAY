package cc.catsuki.nekoplay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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

    /** 调字号、行数要改画面（#359）：窗口宽度归系统管，画布越扁窗口占的面积越小 */
    @Test fun layoutFollowsSizeAndLineCount() {
        val two = PipLyricState.layout(22, twoLines = true)
        val one = PipLyricState.layout(22, twoLines = false)
        assertTrue(two.width / two.height.toFloat() >= 6.5f, "默认双行应当是扁长条：${two.width}×${two.height}")
        assertTrue(one.height < two.height, "单行比双行矮：$one $two")
        var last = two
        for (size in 18..60) for (lines in listOf(true, false)) {
            val l = PipLyricState.layout(size, lines)
            assertEquals(0, l.height % 2, "视频画面的高要是偶数：$l")
            assertTrue(l.top >= 0f && l.top + l.mainH <= l.height + .5f, "主句出界：$l")
            if (lines) {
                assertTrue(l.subTop >= l.top + l.mainH && l.subTop + l.subH <= l.height + .5f, "第二行压着主句或出界：$l")
                if (size > 22) assertTrue(l.main > last.main && l.height >= last.height, "字号变大画面没跟着变：$l")
                last = l
            }
        }
    }

    @Test fun accentStaysReadableOnDarkBackground() {
        fun contrast(c: Color) = (c.luminance() + .05f) / (PipLyricColor.BG.luminance() + .05f)
        for (c in DeskLyric.COLORS.filterNotNull() + listOf(Light.p, Dark.p, Color(0xFF101010), Color.Black)) {
            assertTrue(contrast(PipLyricColor.readable(c)) >= 4.5f, "看不清：$c → ${PipLyricColor.readable(c)}")
        }
        // 本来就够亮的颜色原样用
        assertEquals(Color(0xFFFFB703), PipLyricColor.readable(Color(0xFFFFB703)))
        assertEquals(Color.White, PipLyricColor.readable(Color.White))
    }

    /** 画中画的窗口归系统管：底板、描边、锁定、位置调了没用，设置页里不列 */
    @Test fun settingsShot() {
        val dir = System.getenv("SHOT_DIR") ?: return
        Boot.initFast()
        val real = Plat.impl
        val pip = object : DeskLyricHost {
            @androidx.compose.runtime.Composable override fun toggler(): (Boolean) -> Boolean = { true }
            override val ownWindow get() = false
        }
        try {
            for (ios in listOf(true, false)) {
                Plat.impl = object : PlatImpl by real { override val name = if (ios) "ios" else "android"; override val deskLyric get() = if (ios) pip else null }
                val s = androidx.compose.ui.ImageComposeScene(1194 * 2, 834 * 2, androidx.compose.ui.unit.Density(2f)) { NekoTheme { Root() } }
                var t = 0L
                repeat(6) { s.render(t); t += 50_000_000L }
                Keys.nav?.let { it.stack.clear(); it.push(Page.SetSub("desklyric")) }
                repeat(40) { s.render(t); t += 50_000_000L }
                java.io.File(dir).mkdirs()
                java.io.File(dir, "desklyric-${if (ios) "ios" else "android"}.png").writeBytes(s.render(t).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
                s.close()
            }
        } finally { Plat.impl = real }
    }
}
