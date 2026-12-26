package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「默认推荐 / 风格推荐」切换只淡入淡出，不像进新页面那样整页横滑（否则两页一样的标签条会左右晃）；
 * 设置页不再出现被压成「内存…」的标题、单独一行的「…」
 */
class DailyTabSwapTest {
    private val daily = Page.Detail("daily", "daily", "每日推荐")

    @Test fun swapBetweenDailyTabsOnly() {
        assertTrue(dailyTabSwap(daily, Page.DailyStyle))
        assertTrue(dailyTabSwap(Page.DailyStyle, daily))
        assertFalse(dailyTabSwap(Page.DailyStyle, Page.DailyStyle))
        assertFalse(dailyTabSwap(null, Page.DailyStyle), "从首页进来还是正常的进页动画")
        assertFalse(dailyTabSwap(Page.DailyStyle, Page.History))
        assertFalse(dailyTabSwap(Page.Detail("playlist", "1", "歌单"), Page.DailyStyle))
    }

    @Test fun bothPageHostsUseTheSwap() {
        listOf("../shared/src/cc/catsuki/nekoplay/ui/RootNav.kt", "../shared/src/cc/catsuki/nekoplay/ui/Wide.kt").forEach {
            assertTrue("dailyTabSwap(initialState, targetState)" in File(it).readText(), "$it 应当对两个每日推荐标签页单独处理")
        }
    }

    @Test fun settingsRowsDoNotSqueezeTitles() {
        val src = File("../shared/src/cc/catsuki/nekoplay/ui/screens/SettingsSections.kt").readText()
        assertFalse("else \"…\"" in src, "性能区不应再单独显示一个「…」")
        assertTrue("TitleValue(tr(\"内存占用\")" in src, "内存占用一行应当用 TitleValue，标题不被压成省略号")
    }
}
