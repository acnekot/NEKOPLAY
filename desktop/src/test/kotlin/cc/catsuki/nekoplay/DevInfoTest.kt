package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 开发者选项：连点解锁、插件出错统计、诊断信息里不带用户目录和凭据 */
class DevInfoTest {
    @Test fun unlockNeedsSevenQuickTaps() {
        TestEnv.init()
        Debug.saveDev(false)
        var t = 1_000_000L
        val left = (1..Debug.UNLOCK_TAPS).map { Debug.unlockTap(t).also { t += 200 } }
        assertEquals((Debug.UNLOCK_TAPS - 1 downTo 0).toList(), left)
        assertTrue(Debug.dev)
        assertEquals(-1, Debug.unlockTap(t))
        assertTrue(Plat.prefs("ui").getBoolean("dev", false), "解锁要记住，重启后入口还在")
        Debug.saveDev(false)
        assertFalse(Plat.prefs("ui").getBoolean("dev", true))
    }

    @Test fun slowTapsStartOver() {
        TestEnv.init()
        Debug.saveDev(false)
        var t = 5_000_000L
        repeat(Debug.UNLOCK_TAPS - 1) { Debug.unlockTap(t); t += 200 }
        // 停太久再点：重新数
        t += Debug.TAP_GAP_MS + 1
        assertEquals(Debug.UNLOCK_TAPS - 1, Debug.unlockTap(t))
        assertFalse(Debug.dev)
    }

    @Test fun pluginErrorsOnlyCountThatPluginsErrors() {
        val reqs = listOf(
            Debug.Req(3, "js:netease.search", 0, 10, "error", "timeout"),
            Debug.Req(2, "js:netease.url", 200, 10, "application/json", "{}"),
            Debug.Req(1, "js:netease2.search", 0, 10, "error", "other plugin"),
            Debug.Req(0, "js:netease.lyric", 0, 10, "error", "older"),
        )
        val (n, last) = DevInfo.pluginErrors(reqs, "netease")
        assertEquals(2, n)
        assertEquals("search: timeout", last)
        assertEquals(0 to null, DevInfo.pluginErrors(reqs, "qq"))
    }

    @Test fun formatting() {
        assertEquals("0:00", DevInfo.clock(-5))
        assertEquals("3:07", DevInfo.clock(187_400))
        assertEquals("flac · 44100Hz · 16bit · 2ch", DevInfo.decoder(AudioInfo("flac", 44100, 16, 2, 0)))
        assertEquals("-", DevInfo.commitTime(0))
    }

    @Test fun homeFolderIsHidden() {
        assertEquals("~/AppData/NEKOPLAY", DevInfo.homeless("/Users/alice/AppData/NEKOPLAY", "/Users/alice"))
        assertEquals("/data/user/0/app/files", DevInfo.homeless("/data/user/0/app/files", "/Users/alice"))
        assertEquals("/x", DevInfo.homeless("/x", null))
    }

    @Test fun buildRowsCarryVersion() {
        TestEnv.init()
        val rows = DevInfo.build()
        assertEquals(APP_VERSION, rows.first { it.key == "版本" }.value)
        assertEquals(BuildNumber.text, rows.first { it.key == "构建版本号" }.value)
        assertNull(rows.firstOrNull { it.value.isEmpty() }, "空值要显示成 -")
    }
}
