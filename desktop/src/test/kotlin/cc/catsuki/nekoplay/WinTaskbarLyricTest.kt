package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WinTaskbarLyricTest {
    @Test
    fun placesInLeftSpaceForWin11CenteredTaskbar() {
        val bar = RectI(0, 1032, 1920, 1080)
        val tasks = RectI(700, 1032, 1220, 1080)
        val tray = RectI(1680, 1032, 1920, 1080)
        val slot = WinTaskbarGeo.computeSlot(bar, tray, tasks, desiredWidth = 260)
        assertNotNull(slot)
        assertEquals(16, slot.left)
        assertEquals(276, slot.right)
        assertEquals(1032, slot.top)
        assertEquals(1080, slot.bottom)
    }

    @Test
    fun placesBeforeSystemTrayForLeftAlignedTaskbar() {
        val bar = RectI(0, 1040, 1920, 1080)
        val tasks = RectI(48, 1040, 600, 1080)
        val tray = RectI(1700, 1040, 1920, 1080)
        val slot = WinTaskbarGeo.computeSlot(bar, tray, tasks, desiredWidth = 240)
        assertNotNull(slot)
        assertEquals(1700 - 240 - 12, slot.left)
        assertEquals(1700 - 12, slot.right)
    }

    @Test
    fun clampsUserOffsetAndRejectsInvalidBar() {
        val bar = RectI(0, 1040, 1280, 1080)
        val slot = WinTaskbarGeo.computeSlot(bar, tray = null, tasks = null, desiredWidth = 240, userOffsetX = 9999)
        assertNotNull(slot)
        assertEquals(1280 - 8, slot.right)

        // 竖向任务栏或极小矩形返回 null
        assertNull(WinTaskbarGeo.computeSlot(RectI(0, 0, 60, 1080), null, null, 240))
    }

    @Test
    fun detectsFullscreenWindowCoveringScreen() {
        val screen = RectI(0, 0, 1920, 1080)
        assertTrue(WinTaskbarGeo.isFullscreenCovering(RectI(0, 0, 1920, 1080), screen))
        assertFalse(WinTaskbarGeo.isFullscreenCovering(RectI(100, 100, 1200, 800), screen))
        assertFalse(WinTaskbarGeo.isFullscreenCovering(null, screen))
    }

    @Test
    fun convertsPhysicalPixelsToLogicalDpForHiDpiScaling() {
        val physical = RectI(24, 1548, 414, 1620)
        val logical = WinTaskbarGeo.toLogicalDp(physical, 1.5, 1.5)
        assertEquals(RectI(16, 1032, 276, 1080), logical)
    }
}
