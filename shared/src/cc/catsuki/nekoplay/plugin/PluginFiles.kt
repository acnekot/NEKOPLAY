package cc.catsuki.nekoplay

import java.io.File
import kotlin.random.Random

/**
 * 交给插件发出去的本机文件：插件只拿到一个句柄，放进 nk.http 的 bodyFile，内容由宿主从磁盘流式发出，
 * 不经过脚本、不占内存。句柄只认发给的那个插件，用完就收回，插件不能拿它读文件内容，也不能自己造一个。
 */
internal object PluginFiles {
    private class Grant(val pid: String, val file: File) { val onRevoke = mutableListOf<() -> Unit>() }
    private val grants = HashMap<String, Grant>()

    fun grant(s: JsSource, file: File): String {
        val h = "f" + Random.nextLong().toULong().toString(16) + Random.nextLong().toULong().toString(16)
        synchronized(grants) { grants[h] = Grant(s.id, file) }
        return h
    }

    fun open(s: JsSource, handle: String): File =
        synchronized(grants) { grants[handle] }?.takeIf { it.pid == s.id }?.file ?: throw SourceError("bodyFile 不是宿主给的文件，或者已经用完了", ErrCode.INVALID)

    /** 收回时调 [block]；已经收回的马上调 */
    fun onRevoke(handle: String, block: () -> Unit) {
        val gone = synchronized(grants) { grants[handle]?.onRevoke?.add(block) == null }
        if (gone) block()
    }

    fun revoke(handle: String) { synchronized(grants) { grants.remove(handle) }?.onRevoke?.forEach { runCatching(it) } }
}
