package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件能力表的唯一来源：插件用 nk.host.has(名字) 探测。只增不减。
 * 改了这里要重新生成 docs/plugin-features.json（跑 desktop 的 PluginFeaturesTest，带 UPDATE_FEATURES=1），
 * 插件仓的冒烟测试读那份文件，不用再手抄。
 */
object PluginFeatures {
    /** 各平台都有的 */
    val BASE: List<String> = listOf(
        // v3 / v4
        "player.read", "player.control", "library.read", "ui.toast", "ui.open", "ui.openUrl", "ui.refresh",
        "timer", "entries.nav", "entries.home", "actions.track", "events.track", "events.play", "events.like",
        "nodes.switch", "nodes.slider", "nodes.select", "nodes.input", "nodes.image", "nodes.item", "nodes.progress", "nodes.tracks",
        "lyric.transform", "page.route", "crypto.sha", "crypto.hmac", "ui.copy", "net.hosts", "perms.query", "menu.track", "meters.bar",
        "overlay.window", "overlay.surface", "overlay.layoutFn", "settings.section", "tray.menu", "commands", "layout.tokens", "lyric.binding",
        "view.box", "view.style", "view.fit", "view.sweep", "view.live", "view.transition", "view.toolbarColor",
        "settings.when", "settings.color", "settings.text", "settings.desklyric", "settings.button",
        // 底座（#55）
        "player.snapshot", "events.player", "player.resolveTrack", "player.handoff", "player.mode", "events.on",
        "ui.confirm", "ui.prompt", "ui.choose", "net.session", "net.pair", "backup.transport", "credentials.sync", "bus",
        // 多设备（#57）
        "player.execute", "player.items", "player.handoffTx", "player.localRefs", "backup.snapshot",
        "events.lifecycle", "device.identity", "ui.qr", "accounts.migrate", "player.remote",
        // 插件接口整理
        "errors.code", "async.cancel", "meta.i18n",
    )

    /** 平台支持了才有的：[platforms] 是目前会报出它的平台，[note] 写给插件作者看 */
    class Cond(val name: String, val platforms: List<String>, val note: String, val on: () -> Boolean)

    private val vault get() = Plat.impl.sourceSessionVault != null
    private val all = listOf("desktop", "android", "ios")
    val CONDITIONAL: List<Cond> = listOf(
        Cond("storage.secure", all, "有系统密钥库（Linux 要装 secret-tool）") { vault },
        Cond("source.sessions", all, "有系统密钥库") { vault },
        Cond("auth.slot", all, "有系统密钥库") { vault },
        Cond("source.resolvePlayback", all, "有系统密钥库") { vault },
        Cond("auth.slot.web", listOf("android", "ios"), "有系统密钥库，且有隔离的 WebView（安卓要 MULTI_PROFILE）") { vault && Plat.impl.hasIsolatedWebView },
        Cond("lan.serve", listOf("desktop"), "桌面端") { Plat.impl.lan != null },
        Cond("lan.discover", listOf("desktop"), "桌面端") { Plat.impl.lan != null },
    )

    /** 历史版本本体的能力，插件仓用来检查「老本体上能退回或提示更新」 */
    val SNAPSHOTS: Map<String, List<String>> = mapOf(
        "v4-first" to listOf(
            "player.read", "player.control", "library.read", "ui.toast", "ui.open", "ui.openUrl", "ui.refresh",
            "timer", "entries.nav", "entries.home", "actions.track", "events.track", "events.play", "events.like",
            "nodes.switch", "nodes.slider", "nodes.select", "nodes.input", "nodes.image", "nodes.item", "nodes.progress", "nodes.tracks",
            "lyric.transform", "page.route", "crypto.sha", "crypto.hmac", "ui.copy", "perms.query", "menu.track", "meters.bar",
            "overlay.window", "settings.section", "tray.menu", "commands", "layout.tokens", "lyric.binding",
        ),
    )

    /** 这台设备现在报给插件的能力 */
    fun current(): List<String> = BASE + CONDITIONAL.filter { it.on() }.map { it.name }

    /** 某个平台最多会报出的能力（插件仓冒烟测试按桌面端跑） */
    fun forPlatform(platform: String): List<String> = BASE + CONDITIONAL.filter { platform in it.platforms }.map { it.name }

    /** 导出成 docs/plugin-features.json 的内容：键的顺序固定，每个能力一行，方便看 diff */
    fun exportText(): String {
        fun q(v: String) = JSONObject.quote(v)
        fun list(v: List<String>, pad: String) = v.joinToString(",\n", "[\n", "\n$pad]") { "$pad  ${q(it)}" }
        val cond = CONDITIONAL.joinToString(",\n", "[\n", "\n  ]") {
            "    {\"name\": ${q(it.name)}, \"platforms\": ${JSONArray(it.platforms)}, \"note\": ${q(it.note)}}"
        }
        val snaps = SNAPSHOTS.entries.joinToString(",\n", "{\n", "\n  }") { (k, v) -> "    ${q(k)}: ${list(v, "    ")}" }
        return "{\n  \"format\": 1,\n  \"base\": ${list(BASE, "  ")},\n  \"conditional\": $cond,\n  \"snapshots\": $snaps\n}\n"
    }
}
