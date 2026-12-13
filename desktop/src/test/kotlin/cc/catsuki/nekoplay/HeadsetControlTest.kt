package cc.catsuki.nekoplay

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeadsetControlTest {
    @BeforeTest
    fun setUp() {
        TestEnv.init()
        HeadsetControl.setEnabled(true)
    }

    @Test
    fun recognizesSingleDoubleAndTripleClicks() = runBlocking {
        val actions = mutableListOf<HeadsetAction>()
        val tracker = HeadsetClickTracker(this, windowMs = 60L) { actions += it }

        // 单击 -> 播放/暂停
        tracker.press()
        delay(100L)
        assertEquals(listOf(HeadsetAction.TOGGLE), actions)

        // 双击 -> 下一首
        actions.clear()
        tracker.press()
        delay(20L)
        tracker.press()
        delay(100L)
        assertEquals(listOf(HeadsetAction.NEXT), actions)

        // 三击 -> 立即触发上一首
        actions.clear()
        tracker.press()
        tracker.press()
        tracker.press()
        assertEquals(listOf(HeadsetAction.PREV), actions)
    }

    @Test
    fun respectsEnabledPreference() {
        assertTrue(HeadsetControl.isEnabled)
        HeadsetControl.setEnabled(false)
        assertFalse(HeadsetControl.isEnabled)
        assertFalse(HeadsetControl.handleButtonPress())
        HeadsetControl.setEnabled(true)
        assertTrue(HeadsetControl.isEnabled)
    }
}
