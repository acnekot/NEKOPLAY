package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 歌词翻译字号（#111）：默认跟原来一样，单独设了只改译文，存取和样式 JSON 都带上 */
class LyricTrSizeTest {
    private val keepSize = LyricPref.size
    private val keepTr = LyricPref.trSize
    @AfterTest fun restore() { LyricPref.size = keepSize; LyricPref.trSize = keepTr; LyricPref.save() }

    @Test fun defaultKeepsOldSizes() {
        TestEnv.init()
        LyricPref.trSize = 0
        assertEquals(13f, LyricPref.trSp(13f))
        assertEquals(16.8f, LyricPref.trSp((30 * .56f).coerceIn(12f, 18f)), 0.001f)
    }

    @Test fun customOnlyChangesTranslation() {
        TestEnv.init()
        LyricPref.size = 24; LyricPref.trSize = 20; LyricPref.save()
        assertEquals(20f, LyricPref.trSp(13f))
        LyricPref.trSize = 0; LyricPref.size = 30
        LyricPref.load()
        assertEquals(20, LyricPref.trSize)
        assertEquals(24, LyricPref.size, "原文字号不受影响")
    }

    @Test fun styleJsonCarriesIt() {
        TestEnv.init()
        LyricPref.trSize = 18
        val json = LyricPref.exportJson()
        LyricPref.trSize = 0
        LyricPref.importJson(json)
        assertEquals(18, LyricPref.trSize)
        LyricPref.importJson("""{"trSize": 99}""")
        assertEquals(LyricPref.TR_MAX, LyricPref.trSize)
        LyricPref.importJson("""{"trSize": 0}""")
        assertEquals(0, LyricPref.trSize)
    }
}
