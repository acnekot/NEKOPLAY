package cc.catsuki.nekoplay

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 播放通知里的自定义按钮（#113）：用户选哪些、什么顺序。默认一个都不加，通知保持原来的样子。
 * 按钮走系统标准的媒体会话（Media3 的 CommandButton），能显示几个、锁屏上有没有由系统决定，位置不够时先显示排在前面的。
 */
object NotifyButtons {
    const val LIKE = "like"
    const val DESK = "desk"
    const val MODE = "mode"
    val ALL = listOf(LIKE, DESK, MODE)

    /** 用户选的按钮，按显示顺序 */
    val chosen = MutableStateFlow<List<String>>(emptyList())

    private val prefs get() = Plat.prefs("ui")
    fun load() { chosen.value = parse(prefs.getString("notifyButtons", "") ?: "") }
    private fun save() { prefs.edit().putString("notifyButtons", chosen.value.joinToString(",")).apply() }
    internal fun parse(raw: String) = raw.split(',').map { it.trim() }.filter { it in ALL }.distinct()

    fun label(id: String): String = when (id) { LIKE -> "喜欢"; DESK -> "桌面歌词"; else -> "播放模式" }
    fun desc(id: String): String = when (id) {
        LIKE -> "喜欢 / 取消喜欢正在放的歌，图标跟着变"
        DESK -> "开关桌面歌词；没有悬浮窗权限时提示去授权"
        else -> "在列表循环、单曲循环、随机播放之间切换"
    }

    fun setOn(id: String, on: Boolean) {
        val cur = chosen.value
        chosen.value = if (on) (cur - id) + id else cur - id
        save()
    }
    /** 往前（负数）或往后挪 [delta] 位 */
    fun move(id: String, delta: Int) {
        val l = chosen.value.toMutableList(); val i = l.indexOf(id); val j = i + delta
        if (i < 0 || j !in l.indices) return
        l.removeAt(i); l.add(j, id); chosen.value = l; save()
    }

    /** 喜欢和播放模式的按钮被点了；桌面歌词要看悬浮窗权限，由平台处理 */
    fun run(id: String) {
        when (id) {
            LIKE -> Now.state.value.current?.let { t -> Store.toggleLike(t) { Engine.error.value = it } }
            MODE -> Ctl.cycleMode()
        }
    }
    fun liked(): Boolean = Now.state.value.current?.id?.let { it in Store.likedIds.value } == true
}
