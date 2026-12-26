package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 私人 FM 底部按钮：放哪几个、什么顺序。手机和宽屏共用一套，在 设置 → 播放页 → 播放页按钮 → 私人 FM 里改。
 * 播放键不能拿掉；最多放 [MAX] 个，再多手机上字就挤不下了。
 * 「喜欢」放进底栏时，歌名右边那个大的喜欢键就不再显示，免得两个一样的。
 */
object FmDockLayout {
    class B(val key: String, val name: String, val icon: String, val feature: String? = null)
    val BTNS = listOf(
        B("prev", "上一首", NIcons.prev), B("trash", "不喜欢", NIcons.trash), B("play", "播放", NIcons.play),
        B("next", "下一首", NIcons.next), B("like", "喜欢", NIcons.heartLine), B("comment", "评论", NIcons.comment),
        B("queue", "播放列表", NIcons.queue), B("dl", "下载", NIcons.download, "dl"), B("more", "更多", NIcons.more),
    )
    val DEF = listOf("prev", "trash", "play", "next")
    const val MAX = 5

    fun btn(k: String) = BTNS.first { it.key == k }
    fun avail(k: String) = BTNS.firstOrNull { it.key == k }?.let { b -> b.feature?.let { Features.on(it) } ?: true } ?: false

    var keys by mutableStateOf(DEF); private set

    /** 底栏实际显示的按钮（关掉的功能不显示） */
    fun shown() = keys.filter { avail(it) }
    /** 没放进底栏的 */
    fun hidden() = BTNS.map { it.key }.filter { avail(it) && it !in keys }
    /** 歌名右边要不要显示喜欢键 */
    val titleHeart get() = "like" !in shown()

    /** 加到底栏最后；满了返回 false */
    fun add(k: String): Boolean {
        if (k in keys) return true
        if (shown().size >= MAX) return false
        put(keys + k); return true
    }
    fun remove(k: String) { if (k != "play") put(keys - k) }
    fun shift(k: String, d: Int) {
        val l = keys.toMutableList(); val i = l.indexOf(k); val j = i + d
        if (i < 0 || j !in l.indices) return
        l[i] = l[j]; l[j] = k; put(l)
    }
    /** 恢复默认；返回的函数用来放回原来的按钮 */
    fun reset(): () -> Unit { val old = keys; put(DEF); return { put(old) } }

    /** 存下来的串转回列表：不认识的去掉、重复的去掉、播放键补回去、超出的截掉 */
    internal fun dec(s: String?): List<String>? {
        val l = s?.split(",")?.map { it.trim() }?.filter { k -> BTNS.any { it.key == k } }?.distinct() ?: return null
        if (l.isEmpty()) return null
        val withPlay = if ("play" in l) l else l + "play"
        return if (withPlay.size <= MAX) withPlay else withPlay.filter { it == "play" || withPlay.indexOf(it) < MAX - 1 }.take(MAX)
    }

    fun load() { keys = dec(Plat.prefs("ui").getString("lay_fm", null)) ?: DEF }
    private fun put(l: List<String>) { keys = l; Plat.prefs("ui").edit().putString("lay_fm", l.joinToString(",")).apply() }
}

/** 私人 FM 的一种电台模式（插件 fmModes() 给的），比如网易云的「熟悉」「探索」「专注」 */
data class FmMode(val id: String, val name: String, val desc: String = "")

/**
 * 私人 FM 电台模式：每个音源插件各记一个选择（prefs ui / fm_mode_<插件 id>）。
 * [list] 是当前提供私人 FM 的插件给的模式，FM 页打开时读一次。
 */
object FmModes {
    var pid by mutableStateOf<String?>(null); internal set
    var list by mutableStateOf<List<FmMode>>(emptyList()); internal set
    /** 选择存在 prefs 里不会触发重组，改了就跳一下这个 */
    private var ver by mutableStateOf(0)

    fun selected(pid: String): String? = Plat.prefs("ui").getString("fm_mode_$pid", null)?.takeIf { it.isNotEmpty() }

    /** 当前选中的模式 id；存的模式插件已经不给了就当没选（用第一个，一般是默认推荐） */
    val current: String? get() {
        val p = pid ?: return null
        if (ver < 0) return null
        val sel = selected(p)
        return if (sel != null && list.any { it.id == sel }) sel else list.firstOrNull()?.id
    }

    suspend fun refresh() {
        val r = runCatching { SourceApi.fmModes() }.getOrNull()
        pid = r?.first; list = r?.second.orEmpty()
    }

    /** 选一个模式：存下来，正在放私人 FM 就把后面排着的歌换成新模式的 */
    fun choose(id: String) {
        val p = pid ?: return
        if (id == current) return
        Plat.prefs("ui").edit().putString("fm_mode_$p", id).apply()
        ver++
        Ctl.fmRefill()
    }
}
