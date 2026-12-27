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
