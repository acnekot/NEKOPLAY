package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.io.encoding.Base64

/**
 * 逐账号凭据迁移（#57 accounts.migrate）：
 * - 接收设备先给出自己的公钥（nk.accounts.recipient()），同步插件把它带到原设备；
 * - 原设备本体弹窗让用户逐个勾选账号，并显示接收设备的名字和指纹，用那台设备的公钥加密（[DeviceBox]）；
 * - 接收设备本体解密、让用户再勾一次，逐个导入并验证，返回 restored / relogin_required / unverified / unsupported。
 * 同步插件和服务器只搬运密文；音源插件可选导出 exportCredentials / importCredentials / verifyCredentials 自己定格式。
 */
object AccountMigrate {
    const val KIND = "nekoplay-accounts"
    const val RECIPIENT = "nekoplay-recipient"
    const val MAX_ENVELOPE = 2 shl 20
    private const val HOOK_MS = 15_000L
    private val kv by lazy { Plat.prefs("device") }

    /** 本机接收密钥：存在 prefs "device"，不进备份和配置快照 */
    private fun priv(): ByteArray = synchronized(this) {
        kv.getString("xkey", null)?.takeIf { it.length == 64 }?.let { h -> ByteArray(32) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
            ?: X25519.newPrivate().also { kv.edit().putString("xkey", Sha.hex(it)).apply() }
    }
    fun recipient(): JSONObject {
        val pub = X25519.publicKey(priv())
        return JSONObject().put("kind", RECIPIENT).put("v", 1).put("key", Base64.encode(pub)).put("fp", DeviceBox.fingerprint(pub))
            .put("name", DeviceIdentity.name).put("platform", Plat.impl.name)
    }

    class Acct(val id: String, val name: String, val kind: String, val src: JsSource?) {
        /** native：音源插件自己导出；storage：本体整份搬插件存储；host：本体搬 WebDAV 设置 */
        val mode get() = when { kind == "webdav" -> "host"; src?.has("exportCredentials") == true -> "native"; else -> "storage" }
    }

    fun accounts(): List<Acct> = Plugins.list.value.filter { it.kind == PluginKind.SOURCE && it.canLogin && Plat.prefs("plugin_${it.id}").all().isNotEmpty() }
        .map { Acct("plugin:${it.id}", it.name, "plugin", it) } + (if (DavMusic.ready) listOf(Acct("webdav", tr("WebDAV 曲库"), "webdav", null)) else emptyList())

    /** 只给展示信息：账号是谁（插件 profile 能给就给）、怎么迁移；不含任何凭据 */
    suspend fun list(): JSONArray = JSONArray().apply {
        accounts().forEach { a ->
            val user = a.src?.takeIf { it.has("profile") }?.let { s ->
                withTimeoutOrNull(3000) { runCatching { (s.call("profile") as? JSONObject)?.optString("name") }.getOrNull() }
            } ?: if (a.kind == "webdav") NetAddr.host(DavMusic.url) else null
            put(JSONObject().put("id", a.id).put("name", a.name).put("kind", a.kind).put("migrate", a.mode).apply { user?.takeIf { it.isNotBlank() }?.let { put("user", it) } })
        }
    }

    private fun fail(reason: String, msg: String = "") = JSONObject().put("ok", false).put("reason", reason).apply { if (msg.isNotEmpty()) put("message", msg) }

    suspend fun export(s: JsSource, o: JSONObject): JSONObject {
        val r = o.optJSONObject("recipient") ?: throw SourceError("缺少接收设备（对方 nk.accounts.recipient() 的结果）", ErrCode.INVALID)
        if (r.optString("kind") != RECIPIENT) throw SourceError("接收设备信息格式不对", ErrCode.INVALID)
        val pub = runCatching { Base64.decode(r.getString("key")) }.getOrNull()?.takeIf { it.size == 32 } ?: throw SourceError("接收设备的公钥不对", ErrCode.INVALID)
        val acc = accounts()
        if (acc.isEmpty()) return fail("nothing")
        val want = o.optJSONArray("selected")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
        val fp = DeviceBox.fingerprint(pub)
        val text = tr("选中的账号会加密后交给插件转交，只有下面这台设备能解开；插件和它的服务器看不到内容。") + "\n" +
            tr("接收设备") + "：${r.optString("name").take(40)}（${r.optString("platform").take(12)}）· " + tr("指纹") + " $fp"
        val ans = HostAsk.ask(s.id, tr("把账号交给另一台设备"), text, acc.map { HostAsk.Field(it.id, "check", it.name, on = want == null || it.id in want) }, ok = "导出") { v ->
            if (acc.none { v.optBoolean(it.id) }) tr("至少选一个账号") else null
        } ?: return fail("cancelled")
        val chosen = acc.filter { ans.optBoolean(it.id) }
        val items = JSONObject(); val failed = JSONArray()
        for (a in chosen) {
            val item = JSONObject().put("name", a.name).put("mode", a.mode)
            when (a.mode) {
                "host" -> item.put("prefs", Backup.prefsJson("davmusic"))
                "storage" -> item.put("prefs", Backup.prefsJson("plugin_${a.src!!.id}")).put("plugin", a.src.id).put("version", a.src.version)
                else -> {
                    val p = withTimeoutOrNull(HOOK_MS) { runCatching { a.src!!.call("exportCredentials") as? JSONObject }.getOrNull() }
                    if (p == null) { failed.put(JSONObject().put("id", a.id).put("name", a.name)); continue }
                    item.put("payload", p).put("plugin", a.src!!.id).put("version", a.src.version)
                }
            }
            items.put(a.id, item)
        }
        if (items.length() == 0) return fail("export_failed").put("failed", failed)
        val plain = JSONObject().put("kind", KIND).put("v", 1).put("at", System.currentTimeMillis()).put("from", DeviceIdentity.name).put("accounts", items)
        val box = withContext(Dispatchers.Default) { DeviceBox.seal(plain.toString().encodeToByteArray(), pub) }.put("kind", KIND).put("v", 1)
        return JSONObject().put("ok", true).put("envelope", box).put("accounts", JSONArray(chosen.filter { items.has(it.id) }.map { it.name })).put("failed", failed)
    }

    suspend fun import(s: JsSource, env: JSONObject): JSONObject {
        if (env.optString("kind") != KIND) throw SourceError("这不是 NEKOPLAY 的账号迁移数据", ErrCode.INVALID)
        if (env.toString().length > MAX_ENVELOPE) throw SourceError("账号迁移数据太大", ErrCode.LIMIT)
        val plain = withContext(Dispatchers.Default) { JSONObject(DeviceBox.open(env, priv()).decodeToString()) }
        if (plain.optString("kind") != KIND) throw SourceError("这不是 NEKOPLAY 的账号迁移数据", ErrCode.INVALID)
        val items = plain.optJSONObject("accounts") ?: JSONObject()
        val results = JSONArray()
        fun report(id: String, name: String, state: String, msg: String = "") =
            results.put(JSONObject().put("id", id).put("name", name).put("state", state).apply { if (msg.isNotEmpty()) put("message", msg) })
        // 先挑出本机能接的：本机没装对应音源插件就是 unsupported
        val ok = mutableListOf<Pair<String, JSONObject>>()
        items.keys().forEach { id ->
            val it = items.getJSONObject(id)
            val target = it.optString("plugin").takeIf { p -> p.isNotEmpty() }?.let { p -> Plugins.get(p)?.takeIf { s2 -> s2.kind == PluginKind.SOURCE } }
            when {
                id == "webdav" -> ok += id to it
                target == null -> report(id, it.optString("name"), "unsupported", tr("本机没装这个音源插件"))
                it.optString("mode") == "native" && !target.has("importCredentials") -> report(id, it.optString("name"), "unsupported", tr("本机的插件版本不支持导入"))
                else -> ok += id to it
            }
        }
        if (ok.isEmpty()) return JSONObject().put("ok", false).put("reason", "nothing").put("results", results)
        val ans = HostAsk.ask(s.id, tr("导入哪些账号？"), tr("来自") + " ${plain.optString("from").take(40)}。" + tr("导入后这些账号在本机的登录状态会被替换。"),
            ok.map { (id, it) -> HostAsk.Field(id, "check", it.optString("name"), on = true) }, ok = "导入")
            ?: return JSONObject().put("ok", false).put("reason", "cancelled").put("results", results)
        for ((id, it) in ok) {
            val name = it.optString("name")
            if (!ans.optBoolean(id)) { report(id, name, "skipped", tr("没选")); continue }
            runCatching { apply(s, id, it) }.fold({ (st, msg) -> report(id, name, st, msg) }, { e -> report(id, name, "failed", e.message ?: tr("出错了")) })
        }
        withContext(Dispatchers.Main) { Store.refreshAll() }
        return JSONObject().put("ok", true).put("results", results)
    }

    /** 导入一个账号并验证；返回 (状态, 说明) */
    private suspend fun apply(caller: JsSource, id: String, it: JSONObject): Pair<String, String> {
        if (id == "webdav") {
            withContext(Dispatchers.IO) { Backup.writePrefs("davmusic", it.getJSONObject("prefs"), replace = true) }
            DavMusic.load()
            return when (DavMusic.exists("")) { true -> "restored" to ""; false -> "unverified" to ""; null -> "unverified" to tr("暂时连不上服务器，稍后再试") }
        }
        val pid = it.getString("plugin")
        if (it.optString("mode") == "native") {
            val t = Plugins.get(pid)!!
            val r = withTimeoutOrNull(HOOK_MS) { t.call("importCredentials", it.getJSONObject("payload")) as? JSONObject }
            if (r?.optBoolean("ok", true) == false) return "relogin_required" to r.optString("message")
        } else {
            withContext(Dispatchers.IO) { Backup.writePrefs("plugin_$pid", it.getJSONObject("prefs"), replace = true) }
            // 重启它让新登录状态生效（发起导入的插件自己除外）
            if (pid != caller.id) Plugins.get(pid)?.close()?.join()
        }
        val t = Plugins.get(pid) ?: return "unverified" to ""
        if (!t.start() || !t.has("verifyCredentials")) return "unverified" to ""
        val v = withTimeoutOrNull(HOOK_MS) { runCatching { t.call("verifyCredentials") as? JSONObject }.getOrNull() } ?: return "unverified" to tr("暂时没法验证")
        return when {
            v.optBoolean("ok") -> "restored" to ""
            v.optString("reason") == "network" -> "unverified" to v.optString("message").ifEmpty { tr("暂时没法验证") }
            else -> "relogin_required" to v.optString("message").ifEmpty { tr("需要重新登录") }
        }
    }
}
