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
        "errors.code", "async.cancel", "meta.i18n", "features.levels",
        // 播放设备面板（#107）
        "player.cast",
        // 编辑自建歌单：nk.http 的 bodyBase64 二进制请求体（传封面图），宿主会调 playlistInfo / updatePlaylist / playlistCover / reorderPlaylist
        "net.bodyBase64", "playlist.edit",
        // 编辑个人资料：宿主会调 profileInfo / updateProfile / avatarUpload（头像也走 bodyBase64）
        "profile.edit",
        // 设置 → 尝鲜功能（settings 的 labs 分区）；entries / actions 的 visibleWhen
        "settings.labs", "entries.when",
        // 尝鲜功能：账号最近播放（宿主会调 recentPlays）
        "account.recentPlays",
        // 尝鲜功能：云盘上传（宿主会调 cloudUpload）；nk.http 的 bodyFile：按宿主给的句柄流式发文件
        "cloud.upload", "net.bodyFile",
        // 尝鲜功能：副歌标记（宿主会调 songChorus）、动态封面（宿主会调 dynamicCover）
        "song.chorus", "song.dynamicCover",
        // 插件自己的播放队列：注册对象的 queues，execute / snapshot 的 slot
        "player.queues",
        // nk.player.matchTrack：在这台设备上找能放的同一首歌（本地、别的音源）
        "player.matchTrack",
        // 尝鲜功能：私信（宿主会调 messageThreads / messages / sendMessage / messageContacts）
        "account.messages",
        // 私信发图片（宿主会调 uploadImage / sendImage）
        "messages.image",
        // 会话列表里的文件夹（messageThreads 的 folder，宿主会调 messageFolder）
        "messages.folders",
        // 页面控件 status：状态灯加短字
        "nodes.status",
        // 整页布局 page（钉住的头尾、贴底的对话）、自己的播放队列 queue、一句话 bubble
        "nodes.page", "nodes.queue", "nodes.bubble",
        // nk.ui.float：应用内悬浮窗
        "ui.float",
        // nk.messages.compose：本体弹窗让用户挑一个人、点发送才发；注册对象的 opens：私信里的卡片交给插件打开
        "messages.compose", "opens",
        // 头注释 @replaces：旧插件停用或删掉后，用它存过的曲目改由新插件接手
        "plugins.replaces",
    )

    /** 平台支持了才有的：[platforms] 是目前会报出它的平台，[note] 写给插件作者看 */
    class Cond(val name: String, val platforms: List<String>, val note: String, val on: () -> Boolean)

    private val vault get() = Plat.impl.sourceSessionVault != null
    private val all = listOf("desktop", "android", "ios")
    val CONDITIONAL: List<Cond> = listOf(
        Cond("storage.secure", all, "有系统密钥库（Linux 要装 secret-tool）") { vault },
        Cond("source.sessions", all, "有系统密钥库") { vault },
        Cond("auth.slot", all, "有系统密钥库") { vault },
        // nk.auth.profile：独立会话是哪个账号（音源实现 sessionProfile，只交回名字和头像）
        Cond("auth.profile", all, "有系统密钥库") { vault },
        Cond("source.resolvePlayback", all, "有系统密钥库") { vault },
        Cond("auth.slot.web", all, "有系统密钥库，且有隔离的 WebView（安卓要 MULTI_PROFILE，桌面支持 macOS 与 Linux）") {
            vault && Plat.impl.hasIsolatedWebView
        },
        Cond("lan.serve", listOf("desktop", "android"), "桌面端与安卓端") { Plat.impl.lan != null },
        Cond("lan.discover", listOf("desktop", "android"), "桌面端与安卓端") { Plat.impl.lan != null },
        // #114：nk.lan.serve 也能投没下载的在线歌（本机代取音频）
        Cond("lan.serveOnline", listOf("desktop", "android"), "桌面端与安卓端") { Plat.impl.lan != null },
        // nk.lan.serve 的 accept：设备不收原格式时本机转码成 MP3 / WAV / L16（要有能用的播放内核）
        Cond("lan.transcode", listOf("desktop"), "桌面端，播放内核可用") { Plat.impl.lan?.canTranscode == true },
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

    /**
     * 能力等级（features.levels）：同一个能力后来加了新用法（新字段、新返回值、新选项）时 +1，
     * 插件用 nk.host.has('名字@2') / nk.host.level('名字') 探测，或在头注释 @requires 名字@2 里要求。
     * 没写的是 1；只增不减。改了这里记得重新生成 docs/plugin-features.json（UPDATE_FEATURES=1）。
     */
    val LEVELS: Map<String, Int> = mapOf(
        // 2：远端会话可以声明 ops 里的 volume，快照带 volume，设备面板能调那台设备的音量（#107）
        // 3：registerProvider 的 cast:true（投放会话，自动切过去、本机停下）、快照 positionKnown 和 track.served、unregister 的 message（#143）
        "player.remote" to 3,
        // 2：nk.lan.serve 认曲目引用（投放时远端命令里的 tracks）、选项 accept；nk.lan.stats 看设备来取过几次
        "lan.serve" to 2,
        // 2：命令 queueStatus（标签上的状态灯；live 时后台保持同步）
        // 3：openQueue 的 apart、advance；命令 swap；snapshot 的 slot: '@own'
        // 4：queues[].route 写成空的时列表上面不画插件那块
        "player.queues" to 4,
        // 2：want（用户想不想放）、ended（放完停在末尾）、failed（放到一半出错）
        "player.snapshot" to 2,
        // 2：自己的播放队列报了 live 时，应用在后台也不断开
        "net.session" to 2,
        // 2：stream 给出完整地址、但音质低于要的，可以写 restriction: 'quality'，播放时由独立会话再取一次
        "source.resolvePlayback" to 2,
    )
    /** 测试用：临时换一套等级 */
    @kotlin.concurrent.Volatile internal var levelsOverride: Map<String, Int>? = null
    fun levels(): Map<String, Int> = levelsOverride ?: LEVELS

    /** 某个能力在 have 里的等级，没有是 0 */
    fun level(name: String, have: Collection<String> = current()): Int = if (name in have) levels()[name] ?: 1 else 0
    /** 「名字」或「名字@等级」拆开；等级写错当 1 */
    fun parse(req: String): Pair<String, Int> = req.trim().let { r ->
        val at = r.lastIndexOf('@')
        if (at > 0) r.substring(0, at) to (r.substring(at + 1).toIntOrNull()?.coerceAtLeast(1) ?: 1) else r to 1
    }
    /** @requires 里这台设备满足不了的（按原写法返回） */
    fun missing(reqs: List<String>, have: Collection<String> = current()): List<String> =
        reqs.filter { val (n, l) = parse(it); level(n, have) < l }
    /** 所有平台都不认得、或要求的等级比本体高的：只能更新本体；其余是这台设备不支持 */
    fun needsNewerHost(req: String): Boolean = parse(req).let { (n, l) -> n !in all() || (levels()[n] ?: 1) < l }
    /** 给人看的原因：要更新本体的和这台设备不支持的分开说 */
    fun missingText(miss: List<String>): String {
        val (newer, device) = miss.partition { needsNewerHost(it) }
        return listOfNotNull(
            newer.takeIf { it.isNotEmpty() }?.let { "插件需要更新的 NEKOPLAY（缺少能力：${it.joinToString("、")}）" },
            device.takeIf { it.isNotEmpty() }?.let { "这台设备不支持插件需要的能力：${it.joinToString("、")}" },
        ).joinToString("；")
    }
    private fun all(): Set<String> = BASE.toSet() + CONDITIONAL.map { it.name }

    /** 这台设备现在报给插件的能力 */
    fun current(): List<String> = BASE + CONDITIONAL.filter { it.on() }.map { it.name }

    /** 导出成 docs/plugin-features.json 的内容：键的顺序固定，每个能力一行，方便看 diff */
    fun exportText(): String {
        fun q(v: String) = JSONObject.quote(v)
        fun list(v: List<String>, pad: String) = v.joinToString(",\n", "[\n", "\n$pad]") { "$pad  ${q(it)}" }
        val cond = CONDITIONAL.joinToString(",\n", "[\n", "\n  ]") {
            "    {\"name\": ${q(it.name)}, \"platforms\": ${JSONArray(it.platforms)}, \"note\": ${q(it.note)}}"
        }
        val snaps = SNAPSHOTS.entries.joinToString(",\n", "{\n", "\n  }") { (k, v) -> "    ${q(k)}: ${list(v, "    ")}" }
        val lv = LEVELS.entries.sortedBy { it.key }.joinToString(", ", "{", "}") { "${q(it.key)}: ${it.value}" }
        return "{\n  \"format\": 1,\n  \"base\": ${list(BASE, "  ")},\n  \"conditional\": $cond,\n  \"levels\": $lv,\n  \"snapshots\": $snaps\n}\n"
    }
}
