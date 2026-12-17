package cc.catsuki.nekoplay

import java.io.File

/** 桌面端的崩溃记录：main 一开始就装上，比 DesktopPlat、设置、插件都早 */
object DesktopCrash {
    fun install() {
        CrashLog.install(File(DesktopPlat.homeDir(), "files/crash"), device())
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            CrashLog.record(t.name, e)
            if (prev != null) prev.uncaughtException(t, e) else e.printStackTrace()
        }
    }

    private fun device(): String = runCatching {
        val os = System.getProperty("os.name") ?: "Desktop"
        val ver = System.getProperty("os.version") ?: ""
        val arch = System.getProperty("os.arch") ?: ""
        val jvm = System.getProperty("java.version") ?: ""
        "$os $ver ($arch) / JVM $jvm"
    }.getOrDefault("desktop")
}
