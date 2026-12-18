package cc.catsuki.nekoplay

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** 当前句位置、当前句指示条是独立设置：换滚动样式不碰它们，样式 JSON 也不带位置 */
class LyricAnchorIndependentTest {
    private val keepStyle = LyricPref.style
    private val keepAnchor = LyricPref.anchor
    private val keepAlign = LyricPref.align
    private val keepBar = LyricPref.accentBar
    @AfterTest fun restore() {
        LyricPref.style = keepStyle; LyricPref.anchor = keepAnchor; LyricPref.align = keepAlign; LyricPref.accentBar = keepBar; LyricPref.save()
    }

    @Test fun presetKeepsAnchor() {
        TestEnv.init()
        for (want in 0..3) {
            LyricPref.changeAnchor(want)
            for (style in LyricPref.STYLES.indices) {
                LyricPref.applyPreset(style)
                assertEquals(want, LyricPref.anchor, "切到样式 $style 后当前句位置不该变")
            }
            LyricPref.anchor = -1
            LyricPref.load()
            assertEquals(want, LyricPref.anchor, "存下来的也是用户选的位置")
        }
    }

    @Test fun presetKeepsAccentBar() {
        TestEnv.init()
        for (on in listOf(true, false)) {
            LyricPref.accentBar = on; LyricPref.save()
            for (style in LyricPref.STYLES.indices) {
                LyricPref.applyPreset(style)
                assertEquals(on, LyricPref.accentBar, "切到样式 $style 后当前句指示条开关不该变")
            }
        }
    }

    @Test fun styleJsonLeavesAnchorAlone() {
        TestEnv.init()
        LyricPref.changeAnchor(0)
        assertFalse(org.json.JSONObject(LyricPref.exportJson()).has("anchor"), "导出的样式 JSON 不带位置")
        LyricPref.importJson("""{"style": 2, "anchor": 3}""")
        assertEquals(2, LyricPref.style)
        assertEquals(0, LyricPref.anchor, "旧样式 JSON 里的 anchor 被忽略")
    }
}
