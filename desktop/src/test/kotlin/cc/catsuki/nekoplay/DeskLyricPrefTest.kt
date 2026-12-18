package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 安卓桌面歌词（#53）：功能开关两端都有，新的「在 NEKOPLAY 里隐藏」能存能读 */
class DeskLyricPrefTest {
    @Test fun deskFeatureStaysOnDesktopWithoutAMobileHost() {
        assertTrue(Plat.isDesktop)
        assertEquals(null, Plat.impl.deskLyric)
        assertTrue(Features.list.any { it.id == "desk" }, "电脑版照常有桌面歌词")
    }

    @Test fun pipStyleHostStartsOffAfterRelaunch() {
        val pip = object : DeskLyricHost {
            @androidx.compose.runtime.Composable override fun toggler(): (Boolean) -> Boolean = { true }
            override val restoresOnLaunch get() = false
        }
        val overlay = object : DeskLyricHost {
            @androidx.compose.runtime.Composable override fun toggler(): (Boolean) -> Boolean = { true }
        }
        assertFalse(DeskLyric.onAfterLaunch(true, pip), "iOS 画中画重开后开关回到关闭（#220）")
        assertTrue(DeskLyric.onAfterLaunch(true, overlay), "安卓悬浮窗照常恢复")
        assertTrue(DeskLyric.onAfterLaunch(true, null), "电脑版照常恢复")
        assertFalse(DeskLyric.onAfterLaunch(false, overlay))
    }

    @Test fun hideInAppSurvivesSaveAndLoad() {
        val before = DeskLyric.hideInApp
        try {
            DeskLyric.hideInApp = false; DeskLyric.save()
            DeskLyric.hideInApp = true; DeskLyric.load()
            assertFalse(DeskLyric.hideInApp)
            DeskLyric.hideInApp = true; DeskLyric.save(); DeskLyric.load()
            assertTrue(DeskLyric.hideInApp)
        } finally {
            DeskLyric.hideInApp = before; DeskLyric.save()
        }
    }
}
