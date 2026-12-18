package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 新手向导：只有全新安装才自动出现，没走完下次接着出现，走完或跳过以后不再出现；从向导去恢复备份，恢复完向导结束 */
class OnboardTest {
    @Test fun freshOnlyWhenEveryGroupIsEmpty() {
        assertTrue(Onboard.isFresh(listOf(emptySet(), emptySet(), emptySet())))
        assertFalse(Onboard.isFresh(listOf(emptySet(), setOf("theme"), emptySet())))
        assertFalse(Onboard.isFresh(listOf(setOf("qi"))))
    }

    @Test fun pendingResumesAndDoneSticks() {
        TestEnv.init()
        val ui = Plat.prefs("ui")
        val done0 = ui.getBoolean("onboard_done", false)
        val pending0 = ui.getBoolean("onboard_pending", false)
        try {
            // 上次向导没走完就退出了：这次接着出现，从第一步开始
            ui.edit().remove("onboard_done").putBoolean("onboard_pending", true).apply()
            Onboard.decide()
            assertTrue(Onboard.showing)
            assertEquals(0, Onboard.step)
            Onboard.next(); Onboard.next()
            assertEquals(2, Onboard.step)
            Onboard.prev()
            assertEquals(1, Onboard.step)

            // 跳去恢复备份：那一页开着时向导藏起来，恢复完重读设置向导就结束
            Onboard.away(1, Page.Backup)
            assertTrue(Onboard.hiddenFor(1))
            assertFalse(Onboard.hiddenFor(0))
            Onboard.onPrefsReloaded()
            assertFalse(Onboard.showing)
            assertTrue(ui.getBoolean("onboard_done", false))
            assertFalse(ui.getBoolean("onboard_pending", false))

            // 走完以后再启动不会出现
            Onboard.decide()
            assertFalse(Onboard.showing)

            // 从设置里再打开：从第一步走到最后一步结束
            Onboard.open()
            assertTrue(Onboard.showing)
            assertEquals(0, Onboard.step)
            repeat(Onboard.STEPS) { Onboard.next() }
            assertFalse(Onboard.showing)

            // 去 WebDAV 这类页面不会让向导提前结束
            Onboard.open()
            Onboard.away(1, Page.Dav)
            Onboard.onPrefsReloaded()
            assertTrue(Onboard.showing)
            Onboard.finish()
            assertFalse(Onboard.showing)
        } finally {
            ui.edit().putBoolean("onboard_done", done0).putBoolean("onboard_pending", pending0).apply()
            if (!done0) ui.edit().remove("onboard_done").apply()
            if (!pending0) ui.edit().remove("onboard_pending").apply()
        }
    }
}
