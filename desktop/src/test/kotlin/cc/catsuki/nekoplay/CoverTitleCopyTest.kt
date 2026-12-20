package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 封面沉浸布局长按歌名复制会闪退：长按挂在 basicMarquee 里面时，按下那一刻插入的 graphicsLayer
 * 让测试进程直接栈溢出（Linux SIGSEGV / Windows 0xC00000FD）。
 * 现在长按挂在跑马灯外层，长按、轻点都不应崩，长按要正好复制一次。
 */
@OptIn(ExperimentalTestApi::class)
class CoverTitleCopyTest {
    private val long = "一首很长很长很长很长很长很长很长很长很长很长很长很长的歌名，长到要跑马灯滚动"

    @Test fun longPressLongTitleCopiesOnce() = runComposeUiTest {
        TestEnv.init()
        var copied = 0; var opened = 0
        setContent { Box(Modifier.width(120.dp).testTag("t")) { CoverMarqueeTitle(long, { opened++ }) { copied++ } } }
        onNodeWithTag("t").performTouchInput { longClick() }
        waitForIdle()
        assertEquals(1, copied)
        assertEquals(0, opened)
        // 再长按一次、再轻点一次：按下态动画和跑马灯同时在跑也不能出问题
        onNodeWithTag("t").performTouchInput { longClick() }
        onNodeWithTag("t").performTouchInput { click() }
        waitForIdle()
        assertEquals(2, copied)
        assertEquals(1, opened)
    }

    @Test fun longPressShortTitle() = runComposeUiTest {
        TestEnv.init()
        var copied = 0; var opened = 0
        // 短歌名不滚动，可按区域就是文字本身那么宽：外层不给固定宽度，长按点在文字中间
        setContent { Box(Modifier.testTag("t")) { CoverMarqueeTitle("短歌名", { opened++ }) { copied++ } } }
        onNodeWithTag("t").performTouchInput { longClick() }
        waitForIdle()
        assertEquals(1, copied)
        assertEquals(0, opened)
    }
}
