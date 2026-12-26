package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** 插件报上来的一个投放设备（DLNA 音箱、电视……）；[active] = 正在往它投 */
data class CastDevice(val pid: String, val id: String, val name: String, val sub: String = "", val active: Boolean = false) {
    val key get() = "$pid/$id"
}

/**
 * 投放设备（#107 player.cast）：插件导出 `castDevices()` 报设备列表、`onCast({ id })` 处理用户点选。
 * 宿主只负责在「播放设备」面板里列出来和转发点击，怎么搜、怎么投都在插件里，不认任何具体协议。
 */
object CastTargets {
    /** 一个插件一次搜索最多等多久 */
    const val SEARCH_MS = 8_000L
    /** 每个插件最多列几台 */
    const val MAX_PER_PLUGIN = 16

    val devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val searching = MutableStateFlow(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** 启用中、导出了 castDevices 的插件 */
    fun providers(): List<JsSource> = runCatching { Plugins.enabled.filter { it.has("castDevices") } }.getOrDefault(emptyList())
    val available: Boolean get() = providers().isNotEmpty()

    /** 把插件的返回值（数组，或 { devices: [...] }）整理成设备列表；名字为空的丢掉 */
    fun parse(pid: String, r: Any?): List<CastDevice> {
        val a = (r as? JSONArray) ?: (r as? JSONObject)?.optJSONArray("devices") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val id = o.optString("id").take(200).ifEmpty { return@mapNotNull null }
            val name = o.optString("name").trim().take(40).ifEmpty { return@mapNotNull null }
            CastDevice(pid, id, name, o.optString("sub").take(60), o.optBoolean("active"))
        }.distinctBy { it.id }.take(MAX_PER_PLUGIN)
    }

    /** 重新问一遍所有插件；正在搜时不重复发起 */
    fun refresh() {
        if (job?.isActive == true) return
        val ps = providers()
        if (ps.isEmpty()) { devices.value = emptyList(); return }
        searching.value = true
        job = scope.launch {
            try {
                val got = ps.map { p ->
                    async {
                        withTimeoutOrNull(SEARCH_MS) { runCatching { if (p.start()) parse(p.id, p.call("castDevices")) else null }.getOrNull() }
                            // 这次没搜到（超时、出错）就先留着上次的
                            ?: devices.value.filter { it.pid == p.id }
                    }
                }.awaitAll().flatten()
                devices.value = got
            } finally { searching.value = false }
        }
    }

    /** 用户点了一台设备：交给报它的插件；插件返回 { ok:false, message } 或 { toast } 时提示 */
    fun select(d: CastDevice) {
        scope.launch {
            val r = runCatching { Plugins.get(d.pid)?.takeIf { Plugins.on(it.id) && it.start() && it.has("onCast") }?.call("onCast", JSONObject().put("id", d.id)) }
                .getOrElse { JSONObject().put("ok", false).put("message", it.message) } as? JSONObject
            if (r != null && !r.optBoolean("ok", true)) Remote.notice.value = r.optString("message").ifEmpty { tr("投放失败") }
            else r?.optString("toast")?.takeIf { it.isNotEmpty() }?.let { Remote.notice.value = it.take(200) }
            // 插件改了 active 之后再刷一次
            if (r?.optBoolean("refresh", true) != false) { job?.cancel(); refresh() }
        }
    }

    /** 插件停用、删除时把它报的设备撤掉 */
    fun dropPlugin(pid: String) {
        // 正在等它回话的那次搜索也停掉，不然下次打开面板会被这次卡住
        if (job?.isActive == true) job?.cancel()
        devices.value = devices.value.filter { it.pid != pid }
    }
}
