package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 搜索页当前选的来源：开着且能搜索的插件 */
object SearchSource {
    /** 用户点过的来源；刚启动、还没点过时是空的，要用哪个来源一律看 [plugin] */
    var key by mutableStateOf("")
    /** 实际用的来源：没点过、或者点过的已经关掉时，用首页来源，再没有就用第一个；一个能搜的都没有时是 null */
    val plugin: String? get() {
        val o = options.map { it.second }
        return listOf(key, Plugins.preferredHomeId()).map(Plugins::heirOf).firstOrNull { it in o } ?: o.firstOrNull()
    }
    /** (名字, 插件 id) */
    val options: List<Pair<String, String>> get() = Plugins.enabledSources.filter { it.has("search") || it.caps.isEmpty() }.map { it.name to it.id }
    val labels get() = options.map { it.first }
}

/** 发现页（排行榜 / 歌单广场 / 新碟 / 新歌 / MV / 播客等）当前选中的音源；空串时沿用首页主音源优先顺序 */
object BrowseSource {
    var key by mutableStateOf("")

    /** 支持指定能力 [cap] 的已启用音源列表：(名字, 插件 id) */
    fun options(cap: String): List<Pair<String, String>> =
        Plugins.enabledSources.filter { it.has(cap) }.map { it.name to it.id }

    /** 当前实际使用的音源 id；用户切换过且该音源支持 [cap] 时优先用它，否则沿用首页来源 / 主音源 / 第一个支持者 */
    fun plugin(cap: String): String? {
        val o = options(cap).map { it.second }
        if (o.isEmpty()) return null
        return listOf(key, Plugins.preferredHomeId(), Plugins.main()?.id.orEmpty())
            .map(Plugins::heirOf)
            .firstOrNull { it in o } ?: o.first()
    }

    /** 解析执行 [cap] 的音源插件；未指定覆盖或该音源不支持时回退到 [Plugins.provider] */
    suspend fun resolve(cap: String): JsSource? {
        if (key.isNotEmpty()) {
            val pid = Plugins.heirOf(key)
            val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has(cap) }
            if (s != null) return s
        }
        return Plugins.provider(cap)
    }
}
