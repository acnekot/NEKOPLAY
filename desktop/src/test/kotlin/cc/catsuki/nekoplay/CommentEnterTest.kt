package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 评论区：逐条进场按批错开、见过的不重播；带进场动效的评论长按复制、轻点回复都正常 */
@OptIn(ExperimentalTestApi::class)
class CommentEnterTest {
    @Test fun sameBatchIsStaggeredAndCapped() {
        val st = CommentEnterState()
        val step = CommentEnterState.STEP_MS
        val delays = (0 until 12).map { st.delayFor(1_000L + it, step) }
        assertEquals(0L, delays[0])
        assertEquals(step, delays[1])
        assertEquals(step * 3, delays[3])
        // 一批最多错开 MAX_STEPS 条，后面的一起出来，不会越排越久
        assertEquals(step * CommentEnterState.MAX_STEPS, delays[11])
    }

    @Test fun newBatchStartsOver() {
        val st = CommentEnterState()
        val step = CommentEnterState.STEP_MS
        st.delayFor(1_000L, step); st.delayFor(1_010L, step); st.delayFor(1_020L, step)
        // 隔一会儿加载出来的下一页从头错开
        assertEquals(0L, st.delayFor(1_020L + CommentEnterState.BATCH_GAP_MS + 1, step))
    }

    @Test fun seenOnlyOnce() {
        val st = CommentEnterState()
        assertTrue(st.firstSeen(7L))
        assertFalse(st.firstSeen(7L))
        assertTrue(st.firstSeen(8L))
    }

    @Test fun longPressCopiesWithEnterOn() = runComposeUiTest {
        TestEnv.init()
        CommentBg.enter = true
        val st = CommentEnterState()
        var copied = 0; var replied = 0
        setContent {
            Box(Modifier.commentEnter(1L, st).testTag("c")) {
                T("这是一条评论", 15, modifier = Modifier.press(onLong = { copied++ }) { replied++ })
            }
        }
        onNodeWithTag("c").performTouchInput { longClick() }
        waitForIdle()
        assertEquals(1, copied)
        onNodeWithTag("c").performTouchInput { click() }
        waitForIdle()
        assertEquals(1, replied)
        assertEquals(1, copied)
    }

    /** 淡入完每一条的头像都要是原色：以前晚浮现的几条，头像会停在淡入时的透明度上 */
    @Test fun avatarsAreOpaqueAfterEntering() {
        TestEnv.init()
        CommentBg.enter = true
        val st = CommentEnterState()
        val s = ImageComposeScene(100, 200, Density(1f)) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                for (i in 0L..3L) Box(Modifier.commentEnter(i, st).size(100.dp, 50.dp)) { Box(Modifier.size(36.dp).background(Color.Red).press { }) }
            }
        }
        try {
            var t = 0L
            while (t < 1_600) { s.render(t * 1_000_000).close(); Thread.sleep(8); t += 16 }
            val px = s.render(t * 1_000_000).use { it.toComposeImageBitmap().toPixelMap() }
            for (i in 0..3) assertEquals(Color.Red, px[18, i * 50 + 18], "第 ${i + 1} 条")
        } finally { s.close() }
    }
}
