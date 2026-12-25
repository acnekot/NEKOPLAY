package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 电脑上播放页盖住底栏，每种样式的播放页里都要有一条够得着的音量：拖得动、滚轮调得动 */
@OptIn(ExperimentalTestApi::class)
class PlayerVolumeTest {
    private val keepState = Engine.state.value
    private val keepVol = Vol.v
    private var keepLang = I18n.AUTO

    @BeforeTest fun setUp() {
        TestEnv.init(); Boot.initFast()
        keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN); SpPanel.dismiss(); YtmPanel.open = false; Remote.reset()
        Engine.state.value = PlayState(queue = listOf(Track("vol1", "雨天专属", "猫月乐队", "雨后", 180_000, null)), index = 0)
    }

    @AfterTest fun tearDown() {
        Screen.wide = false; PlayerLayout.setStyle(0); SpPanel.dismiss(); YtmPanel.open = false
        Engine.state.value = keepState; Vol.set(keepVol); I18n.set(keepLang)
    }

    /** 现在摆在窗口里的音量控件；[track] 为 true 只要能拖的那一条，不算喇叭按钮。底栏那条被播放页盖住、没有摆出来，不算 */
    private fun DesktopComposeUiTest.volumes(track: Boolean): List<Rect> =
        onAllNodesWithContentDescription("音量", useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.layoutInfo.isPlaced && (it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null) == track }.map { it.boundsInRoot }

    private fun player(style: Int, w: Int, h: Int, body: DesktopComposeUiTest.(String) -> Unit) = runDesktopComposeUiTest(w, h) {
        Screen.wide = w >= 900; PlayerLayout.setStyle(style)
        mainClock.autoAdvance = false
        setContent { NekoTheme { Root(chrome = { Spacer(Modifier.height(60.dp)) }) } }
        mainClock.advanceTimeBy(100)
        runOnUiThread { if (Onboard.showing) Onboard.finish(); Keys.nav!!.apply { stack.clear(); tab = 0; player = true } }
        mainClock.advanceTimeBy(1500)
        body("${PlayerLayout.STYLES[style]} $w×$h")
    }

    @Test fun everyStyleHasAWorkingVolume() {
        for ((w, h) in listOf(1280 to 740, 900 to 560, 412 to 800, 760 to 620)) for (style in PlayerLayout.STYLES.indices) player(style, w, h) { name ->
            if (style == 3 && w >= 900) { // 宽窗口的 YT Music 平时只有喇叭，鼠标移上去才展开
                assertTrue(volumes(true).isEmpty(), "$name 平时收着，不挤歌名")
                val icon = assertNotNull(volumes(false).singleOrNull(), "$name 要有喇叭")
                onRoot().performMouseInput { moveTo(icon.center) }
                mainClock.advanceTimeBy(500)
            }
            val at = assertNotNull(volumes(true).singleOrNull(), "$name 要有一条音量，现在有 ${volumes(true)}")
            assertTrue(at.left >= 0f && at.right <= w && at.top >= 60f && at.bottom <= h - 4, "$name 音量条要完整露在窗口里：$at")
            assertTrue(at.width >= 40f, "$name 音量条太短：$at")
            runOnUiThread { Vol.set(.2f) }
            onRoot().performMouseInput { moveTo(Offset(at.left + at.width * .3f, at.center.y)); press(); moveTo(Offset(at.left + at.width * .75f, at.center.y)); release() }
            mainClock.advanceTimeBy(100)
            assertTrue(abs(Vol.v - .75f) < .03f, "$name 拖到四分之三：${Vol.v}")
            val before = Vol.v
            onRoot().performMouseInput { scroll(-1f) }
            mainClock.advanceTimeBy(100)
            assertEquals(before + .05f, Vol.v, .002f, "$name 往上滚一格加 5%")
            assertTrue(Keys.nav!!.player && Keys.nav!!.comments == null, "$name 调音量不碰别的")
        }
    }

    /** 宽窗口的 YT Music：拖的时候滑出去不收起来，松手移开才收 */
    @Test fun ytmVolumeStaysOpenWhileDragging() = player(3, 1280, 740) { name ->
        onRoot().performMouseInput { moveTo(volumes(false).single().center) }
        mainClock.advanceTimeBy(500)
        val at = volumes(true).single()
        onRoot().performMouseInput { moveTo(at.center); press(); moveTo(Offset(at.left + 1, at.top - 120)) }
        mainClock.advanceTimeBy(500)
        assertEquals(1, volumes(true).size, "$name 还按着")
        assertTrue(Vol.v < .05f, "$name ${Vol.v}")
        onRoot().performMouseInput { release(); moveBy(Offset(0f, -20f)) }
        mainClock.advanceTimeBy(700)
        assertTrue(volumes(true).isEmpty(), "$name 松手移开就收起")
    }

    /** 播放页开着时 Ctrl + ↑ / ↓ 也能调，页里的音量条跟着动 */
    @Test fun keysMoveTheSliderInThePlayer() = player(0, 1280, 740) {
        fun shown() = onAllNodesWithContentDescription("音量", useUnmergedTree = true).fetchSemanticsNodes()
            .single { it.layoutInfo.isPlaced }.config[SemanticsProperties.ProgressBarRangeInfo].current
        runOnUiThread { Vol.set(.5f); Keys.handleCtrl(androidx.compose.ui.input.key.Key.DirectionUp, true) }
        mainClock.advanceTimeBy(100)
        assertEquals(.55f, shown(), .001f)
    }
}
