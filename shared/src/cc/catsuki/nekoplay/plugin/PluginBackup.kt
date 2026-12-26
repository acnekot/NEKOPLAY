package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件绑定备份（#55 backup.transport）：「配对一次，备份也连上」。
 * 插件把配对过的服务器设成「设置 → 备份」的目标（用户确认），之后可以替用户触发上传；
 * 上传的内容、加密口令、是否带账号登录都按用户在备份页的设置，插件拿不到口令；恢复只能用户在设置里点。
 */
object PluginBackup {
    @Volatile var minGapMs = 60_000L
    @Volatile private var lastUpload = 0L

    private fun mine(s: JsSource) = Backup.boundBy == s.id

    fun state(s: JsSource): JSONObject = JSONObject().put("bound", mine(s)).put("available", Backup.boundBy.isEmpty() || mine(s)).apply {
        if (mine(s)) put("host", PluginNet.hostOf(Backup.url)).put("last", Backup.last).put("encrypted", Backup.cryptPass.isNotBlank()).put("withLogin", Backup.withLogin)
    }

    suspend fun bind(s: JsSource, o: JSONObject): JSONObject {
        val url = o.optString("url").trim()
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) throw SourceError("备份地址要是 http:// 或 https:// 开头", ErrCode.INVALID)
        PluginNet.check(s, url)
        val origin = PluginSessions.originOf(url) ?: throw SourceError("备份地址无法识别：$url", ErrCode.INVALID)
        if (origin !in PluginSessions.paired(s.id)) throw SourceError("先用 nk.net.pair 配对 ${origin.substringAfter("://")}，再绑定备份", ErrCode.NOT_PAIRED)
        val token = o.optString("token")
        if (token.length > 4096 || token.any { it < ' ' || it.code > 126 }) throw SourceError("令牌只能是 4096 字以内的可见 ASCII 字符", ErrCode.INVALID)
        if (mine(s) && Backup.url == url && Backup.token == token) return state(s).put("ok", true)
        val replacing = Backup.boundBy.isNotEmpty() && !mine(s)
        val text = PluginNet.hostOf(url) + "\n\n" + tr("「设置 → 备份」会改用这个服务器上传和恢复，原来的 WebDAV 设置先保留，解除绑定后还原。") + "\n" +
            tr("是否包含账号登录、加密口令仍按备份页的设置；插件拿不到加密口令，也不能替你恢复。") +
            (if (url.startsWith("http://", true) && !PluginNet.isPrivateHost(PluginNet.hostOf(url))) "\n" + tr("这个地址没有加密，传输内容可能被人看到。") else "") +
            (if (replacing) "\n" + tr("现在的备份绑定会被替换。") else "")
        HostAsk.ask(s.id, tr("用这个服务器做配置备份？"), text, ok = "绑定") ?: return state(s).put("ok", false).put("reason", "cancelled")
        withContext(Dispatchers.Main) { Backup.bind(s.id, url, token) }
        return state(s).put("ok", true)
    }

    /** 插件替用户上传一次（只有绑定它的插件可以；最多一分钟一次） */
    suspend fun upload(s: JsSource): JSONObject {
        if (!mine(s)) throw SourceError("备份没有绑定到插件「${s.name}」，先调用 nk.backup.bind", ErrCode.NOT_PAIRED)
        PluginNet.check(s, Backup.url)
        val now = System.currentTimeMillis()
        if (now - lastUpload < minGapMs) return JSONObject().put("ok", false).put("reason", "too_soon").put("retryAfter", minGapMs - (now - lastUpload))
        lastUpload = now
        return runCatching { Backup.upload() }.fold({ JSONObject().put("ok", true).put("at", Backup.last) },
            { JSONObject().put("ok", false).put("reason", "failed").put("message", it.message ?: it.toString()) })
    }

    fun unbind(s: JsSource) { if (mine(s)) Backup.unbind() }
    /** 收回 backup / network / lan 权限、删除插件、解除对应服务器的配对时自动解除绑定 */
    fun revoke(pid: String, origin: String? = null) {
        if (Backup.boundBy != pid) return
        if (origin == null || PluginSessions.originOf(Backup.url) == origin) Backup.unbind()
    }
}

/**
 * 登录数据同步（#55 credentials.sync）：本体选账号、加密、导入，插件只触发、搬运密文、显示结果。
 * 插件拿不到任何明文 Cookie / 令牌；导入只写进本机已安装的音源插件和 WebDAV 曲库。
 */
object CredSync {
    const val KIND = "nekoplay-credentials"
    const val MAX_ENVELOPE = 2 shl 20
    class Acct(val key: String, val name: String)

    /** 能导出的账号：有登录能力且存过东西的音源插件，以及配好的 WebDAV 曲库 */
    fun accounts(): List<Acct> = Plugins.list.value.filter { it.kind == PluginKind.SOURCE && it.canLogin && Plat.prefs("plugin_${it.id}").all().isNotEmpty() }
        .map { Acct("plugin_${it.id}", it.name) } + (if (DavMusic.ready) listOf(Acct("davmusic", tr("WebDAV 曲库"))) else emptyList())

    private fun importable(key: String): Acct? = when {
        key == "davmusic" -> Acct(key, tr("WebDAV 曲库"))
        key.startsWith("plugin_") -> Plugins.get(key.removePrefix("plugin_"))?.takeIf { it.kind == PluginKind.SOURCE }?.let { Acct(key, it.name) }
        else -> null
    }

    suspend fun export(s: JsSource): JSONObject {
        val acc = accounts()
        if (acc.isEmpty()) return JSONObject().put("ok", false).put("reason", "nothing")
        val fields = acc.map { HostAsk.Field(it.key, "check", it.name, on = true) } +
            HostAsk.Field("pw", "password", tr("加密密码"), tr("至少 8 位；在另一台设备导入时输入同一个密码"))
        val r = HostAsk.ask(s.id, tr("导出登录数据"), tr("选中账号的登录状态会用你设的密码加密后交给插件转交；插件和它的服务器看不到内容。"), fields, ok = "导出") { v ->
            when { acc.none { v.optBoolean(it.key) } -> tr("至少选一个账号"); v.optString("pw").length < 8 -> tr("密码至少 8 位"); else -> null }
        } ?: return JSONObject().put("ok", false).put("reason", "cancelled")
        val chosen = acc.filter { r.optBoolean(it.key) }
        val root = JSONObject().put("v", 1).put("kind", KIND).put("at", System.currentTimeMillis())
        chosen.forEach { root.put(it.key, Backup.prefsJson(it.key)) }
        val env = withContext(Dispatchers.Default) { Backup.seal(root, r.getString("pw")) }.put("kind", KIND)
        return JSONObject().put("ok", true).put("envelope", env).put("accounts", JSONArray(chosen.map { it.name }))
    }

    suspend fun import(s: JsSource, env: JSONObject): JSONObject {
        if (env.optString("kind") != KIND || !Backup.isEncrypted(env)) throw SourceError("这不是 NEKOPLAY 的登录数据包", ErrCode.INVALID)
        if (env.toString().length > MAX_ENVELOPE) throw SourceError("登录数据包太大", ErrCode.LIMIT)
        var plain: JSONObject? = null
        HostAsk.ask(s.id, tr("导入登录数据"), tr("插件带来了另一台设备导出的登录数据。输入导出时设的密码："),
            listOf(HostAsk.Field("pw", "password", tr("加密密码"))), ok = "下一步") { v ->
            runCatching { withContext(Dispatchers.Default) { Backup.unseal(env, v.optString("pw")) } }.fold({ plain = it; null }, { tr("密码不正确或数据已损坏") })
        } ?: return JSONObject().put("ok", false).put("reason", "cancelled")
        val p = plain?.takeIf { it.optString("kind") == KIND } ?: throw SourceError("这不是 NEKOPLAY 的登录数据包", ErrCode.INVALID)
        val keys = p.keys().asSequence().filter { it == "davmusic" || it.startsWith("plugin_") }.filter { p.optJSONObject(it) != null }.toList()
        val ok = keys.mapNotNull { importable(it) }
        val skipped = keys.filter { importable(it) == null }.map { it.removePrefix("plugin_") }
        if (ok.isEmpty()) return JSONObject().put("ok", false).put("reason", "nothing").put("skipped", JSONArray(skipped))
        val r = HostAsk.ask(s.id, tr("导入哪些账号？"), tr("导入后这些账号在本机的登录状态会被替换。") +
            (if (skipped.isNotEmpty()) "\n" + tr("本机没装对应插件，跳过：") + skipped.joinToString("、") else ""),
            ok.map { HostAsk.Field(it.key, "check", it.name, on = true) }, ok = "导入") ?: return JSONObject().put("ok", false).put("reason", "cancelled")
        val chosen = ok.filter { r.optBoolean(it.key) }
        withContext(Dispatchers.IO) { chosen.forEach { Backup.writePrefs(it.key, p.getJSONObject(it.key), replace = true) } }
        withContext(Dispatchers.Main) {
            if (chosen.any { it.key == "davmusic" }) DavMusic.load()
            // 重启这些音源插件让新登录状态生效（发起导入的插件自己除外，它的存储已经是新的）
            chosen.mapNotNull { Plugins.get(it.key.removePrefix("plugin_")) }.filter { it.id != s.id }.forEach { it.close() }
            Store.refreshAll()
        }
        return JSONObject().put("ok", true).put("imported", JSONArray(chosen.map { it.name })).put("skipped", JSONArray(skipped))
    }
}
