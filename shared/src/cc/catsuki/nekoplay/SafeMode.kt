package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * 安全模式：连续几次打不开（[CrashLog.SAFE_AFTER]）时，启动先不加载设置、插件和播放队列，
 * 只显示安全模式页（ui/SafeModePage.kt），让用户先处理再启动。
 * 这里的操作只直接改文件和设置，不碰播放器、插件这些可能就是闪退原因的模块
 */
object SafeMode {
    /** 正在显示安全模式页；用户选了启动方式后关掉，各端接着正常初始化 */
    var active by mutableStateOf(false)

    /** 重置设置时清空的设置组：外观、播放、音效这些；账号、歌单、插件、下载相关的不动 */
    val RESET_GROUPS = listOf("ui", "fx", "bg", "mix", "meters", "vst", "lyricOffset")

    /** 下次加载插件时全部停用（插件 id 要读插件文件才知道，交给 Plugins.load） */
    fun disablePlugins() = Plat.prefs("plugins").edit().putBoolean(DISABLE_ALL, true).apply()

    /** 清空上次的播放队列（不恢复上次没放完的歌） */
    fun clearQueue() {
        File(File(Plat.impl.filesDir, "cache"), "queue.json").delete()
        Plat.prefs("store").edit().remove("qi").remove("qp").apply()
    }

    /** 删掉图片和歌曲缓存；返回删掉的文件数 */
    fun clearCache(): Int {
        var n = 0
        (Plat.impl.cacheDir.listFiles() ?: emptyArray()).forEach { f -> n += if (f.isDirectory) f.walk().count { it.isFile } else 1; f.deleteRecursively() }
        return n
    }

    /** 设置恢复默认；开发者选项的解锁状态保留 */
    fun resetSettings() {
        val dev = Plat.prefs("ui").getBoolean("dev", false)
        RESET_GROUPS.forEach { Plat.prefs(it).edit().clear().apply() }
        if (dev) Plat.prefs("ui").edit().putBoolean("dev", true).apply()
    }

    const val DISABLE_ALL = "safeDisableAll"
}
