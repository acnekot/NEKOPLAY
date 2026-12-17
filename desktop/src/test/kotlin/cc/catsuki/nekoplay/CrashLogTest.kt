package cc.catsuki.nekoplay

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 崩溃记录：落盘、只留最近几条、打码；连续打不开几次后进安全模式 */
class CrashLogTest {
    private fun dir() = Files.createTempDirectory("crash").toFile()

    @Test fun twoFailedLaunchesInARowOpenSafeMode() {
        val d = dir()
        CrashLog.install(d, "test", now = 1_000L)
        assertFalse(CrashLog.safe)
        CrashLog.uiStart()
        // 界面开着就没了（原生崩溃、被系统杀）：下次启动算一次
        CrashLog.install(d, "test", now = 2_000L)
        assertEquals(1, CrashLog.streak)
        assertFalse(CrashLog.safe)
        CrashLog.uiStart()
        CrashLog.record("main", IllegalStateException("boom"), now = 2_500L)
        CrashLog.install(d, "test", now = 3_000L)
        assertEquals(2, CrashLog.streak, "启动阶段的崩溃只算一次，不会和启动中标记重复算")
        assertTrue(CrashLog.safe)
    }

    @Test fun leavingOrStayingUpResetsTheCount() {
        val d = dir()
        CrashLog.install(d, "test", now = 1_000L)
        CrashLog.uiStart(); CrashLog.left()
        CrashLog.install(d, "test", now = 2_000L)
        assertEquals(0, CrashLog.streak, "自己退到后台不算打不开")
        CrashLog.uiStart()
        CrashLog.install(d, "test", now = 3_000L)
        assertEquals(1, CrashLog.streak)
        CrashLog.uiStart(); CrashLog.stable()
        CrashLog.record("worker", RuntimeException("late"), now = 20_000L)
        CrashLog.install(d, "test", now = 30_000L)
        assertEquals(0, CrashLog.streak, "稳定后的崩溃只记录，不算打不开")
        assertEquals(1, CrashLog.list().size)
    }

    @Test fun keepsNewestEntriesAndMasksSecrets() {
        val d = dir()
        CrashLog.install(d, "test", now = 1_000L)
        CrashLog.stable()
        repeat(CrashLog.KEEP + 3) { i -> CrashLog.record("main", RuntimeException("e$i Cookie: MUSIC_U=abcdef123456"), now = 10_000L + i) }
        val all = CrashLog.list()
        assertEquals(CrashLog.KEEP, all.size)
        assertEquals(10_000L + CrashLog.KEEP + 2, all.first().at, "新的在前")
        assertTrue(all.first().head.contains("RuntimeException"))
        assertFalse(CrashLog.report().contains("abcdef123456"), "凭据要打码")
        assertTrue(CrashLog.report().contains("NEKOPLAY crash"))
        assertEquals(CrashLog.KEEP, CrashLog.fresh())
        CrashLog.markSeen()
        assertEquals(0, CrashLog.fresh())
        CrashLog.clear()
        assertTrue(CrashLog.list().isEmpty())
    }

    @Test fun systemExitReasonsAreRecordedOnce() {
        val d = dir()
        CrashLog.install(d, "test", now = 1_000L)
        CrashLog.external(50_000L, "native crash", "signal 11")
        CrashLog.external(50_000L, "native crash", "signal 11")
        assertEquals(1, CrashLog.list().size)
        assertEquals(50_000L, CrashLog.exitSeen())
        CrashLog.record("main", RuntimeException("x"), now = 100_000L)
        CrashLog.external(103_000L, "crash", "same one")
        assertEquals(2, CrashLog.list().size, "和本地已记的同一次崩溃不重复记")
    }
}
