package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 应用内更新的下载线路：GitHub 直连下不动时换公共加速镜像。
 * - 镜像都是「前缀式」：在 https://github.com/... 前面加上镜像地址，只用来下 Release 安装包
 * - 检查更新（api.github.com）始终走官方：版本号、大小、SHA-256 都以官方为准，镜像下回来的包照样逐字节核对
 * - 官方没给 SHA-256 的资产不走镜像（只核对大小挡不住被改过的包），只走直连
 * 设置里的「下载线路」：自动 = 先直连再按顺序换镜像；仅直连；或指定某个镜像优先（失败再直连、再换别的镜像）。
 */
object UpdateMirror {
    class Mirror(val host: String) {
        val prefix: String get() = "https://$host/"
    }

    /** 候选镜像，按顺序回退。都是近期仍在维护、支持 Release 下载和断点续传的前缀式代理 */
    val all = listOf(Mirror("gh-proxy.com"), Mirror("ghfast.top"), Mirror("ghproxy.net"))

    const val AUTO = "auto"
    const val DIRECT = "direct"

    private val prefs by lazy { Plat.prefs("update") }

    /** auto / direct / 某个镜像的 host */
    var choice by mutableStateOf(AUTO); private set

    fun load() { choice = prefs.getString("mirror", AUTO) ?: AUTO }
    fun choose(v: String) { choice = v; prefs.edit().putString("mirror", v).apply() }

    /** 一条线路：label 为 null 表示 GitHub 直连 */
    class Route(val url: String, val label: String?)

    /** 按设置排好的下载线路；只有官方给了 SHA-256 时才加镜像 */
    fun routes(url: String, hasDigest: Boolean, pick: String = choice): List<Route> {
        val direct = Route(url, null)
        if (!hasDigest || pick == DIRECT || !url.startsWith("https://github.com/")) return listOf(direct)
        val mirrors = all.map { Route(it.prefix + url, it.host) }
        val first = mirrors.firstOrNull { it.label == pick }
        return if (first == null) listOf(direct) + mirrors else listOf(first, direct) + (mirrors - first)
    }
}
