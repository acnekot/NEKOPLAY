package cc.catsuki.nekoplay

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.components.*
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CopyTitleReproTest {
    @Test fun marqueeLongPress() = runComposeUiTest {
        var n = 0
        setContent {
            Box(Modifier.width(120.dp)) {
                T("一首很长很长很长很长很长很长很长很长很长很长的歌名", 21, modifier = Modifier.testTag("t").basicMarquee().press(onLong = { n++ }) {})
            }
        }
        onNodeWithTag("t").performTouchInput { longClick() }
        waitForIdle()
        assertEquals(1, n)
    }
}
