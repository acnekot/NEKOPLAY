package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 系统音频输出（#145）：iOS 播放内核报当前声音从哪儿出（本机扬声器、耳机、蓝牙、AirPlay），设备面板照着显示。
 *
 * 歌词对齐：AVPlayer 的进度本身就是音箱正在出声的位置（AirPlay 的缓冲系统已经补偿过，和视频音画同步是同一套），
 * 所以默认不额外偏移。个别设备听着还差一点时，可以在设备面板里按设备微调，每台 AirPlay 设备单独记；
 * 切回本机或换到别的设备时不沿用上一台的微调。
 */
object AudioOut {
    const val LOCAL = "local"
    const val AIRPLAY = "airplay"
    const val BLUETOOTH = "bluetooth"
    const val WIRED = "wired"
    const val CAR = "car"
    /** 一次微调的步长（毫秒） */
    const val STEP = 100L
    /** 微调上限（毫秒）：再大多半是歌词本身不准，用每首歌的歌词偏移 */
    const val MAX = 5000L

    /** name 是系统给的设备名（多台 AirPlay 同时出声时用「、」连起来），id 是系统的端口 UID */
    data class Route(val kind: String = LOCAL, val name: String = "", val id: String = "") {
        val airplay get() = kind == AIRPLAY
    }

    /** 当前输出：播放内核在系统报输出变了时更新 */
    var route by mutableStateOf(Route())
        private set
    private val tunes = mutableStateMapOf<String, Long>()
    private val k get() = Plat.prefs("ui")
    private fun key(r: Route) = "airplayLyric:" + r.id.ifEmpty { r.name }

    /** 能不能在设备面板里打开系统的 AirPlay 选择器（iOS） */
    val pickable: Boolean get() = AIRPLAY in Plat.impl.systemPanels

    fun update(r: Route) { if (r != route) route = r }

    /** 能直接切换的系统输出（安卓：本机扬声器、已连的蓝牙、有线 / USB 耳机）；iOS 走 AirPlay 选择器，这里一直为空 */
    var outputs by mutableStateOf<List<Route>>(emptyList())
        private set
    fun reportOutputs(list: List<Route>) { if (list != outputs) outputs = list }
    /** 平台接上：把本应用的声音切到这一路 */
    var chooser: ((Route) -> Unit)? = null
    /** 平台接上：重新读一遍输出（打开设备面板时） */
    var refresher: (() -> Unit)? = null
    fun choose(r: Route) { chooser?.invoke(r) }
    fun refresh() { refresher?.invoke() }
    /** 声音没从本机扬声器出（蓝牙、耳机、车载、AirPlay） */
    val external: Boolean get() = route.kind != LOCAL

    /** 这台 AirPlay 设备记住的歌词微调（毫秒，正数 = 歌词提前）；不是 AirPlay 时 0 */
    fun tuneOf(r: Route): Long {
        if (!r.airplay) return 0L
        val key = key(r)
        return tunes[key] ?: k.getLong(key, 0L).also { if (it != 0L) tunes[key] = it }
    }

    fun setTune(r: Route, ms: Long) {
        if (!r.airplay) return
        val v = ms.coerceIn(-MAX, MAX)
        val key = key(r)
        tunes[key] = v
        k.edit().apply { if (v == 0L) remove(key) else putLong(key, v) }.apply()
    }

    /** 当前输出要加到歌词时间上的微调 */
    val lyricMs: Long get() = tuneOf(route)
}
