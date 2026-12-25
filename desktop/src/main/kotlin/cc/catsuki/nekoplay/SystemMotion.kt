package cc.catsuki.nekoplay

import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.TimeUnit

/**
 * 系统是不是要求减少动态效果：Windows「动画效果」、macOS「减弱动态效果」、GNOME「动画」。
 * 读一次要调系统接口（Linux 还要起进程），所以在后台读、隔一阵才重读，界面只拿上一次的结果。
 */
internal object SystemMotion {
    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary {
        fun SystemParametersInfoW(action: Int, param: Int, out: IntByReference, winIni: Int): Boolean
    }

    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
    private const val EVERY_MS = 10_000L
    private val os = System.getProperty("os.name").orEmpty().lowercase()
    @Volatile private var value = false
    @Volatile private var readAt = 0L

    val reduced: Boolean get() {
        val now = System.currentTimeMillis()
        if (now - readAt > EVERY_MS) {
            readAt = now
            Thread { value = runCatching { read() }.getOrDefault(false) }.apply { isDaemon = true; name = "system-motion" }.start()
        }
        return value
    }

    private fun read(): Boolean = when {
        "win" in os -> {
            val on = IntByReference(1)
            Native.load("user32", User32::class.java).SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, on, 0) && on.value == 0
        }
        MacObjC.isMac -> run("defaults", "read", "com.apple.universalaccess", "reduceMotion") == "1"
        else -> run("gsettings", "get", "org.gnome.desktop.interface", "enable-animations") == "false"
    }

    private fun run(vararg cmd: String): String? {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroy(); return null }
        return p.inputStream.bufferedReader().readText().trim()
    }
}
