package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.io.encoding.Base64

/**
 * 无账号的配置快照（#57 backup.create / inspect / restore）：
 * - 按范围生成带版本、时间、来源的快照；不含账号凭据、设备配对密钥、插件授权记录，也不带本机文件路径；
 * - 恢复前本体弹窗给用户看快照来源和内容、勾选要恢复的部分；逐项报告成功、跳过、失败；
 * - 插件只拿到快照 JSON 和结果，弹窗和写入都由本体做。现有 WebDAV 备份不受影响。
 */
object ConfigSnapshot {
    const val KIND = "nekoplay-snapshot"
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_IMAGE = 4 * 1024 * 1024
    private const val MAX_PLUGINS = 30

    /** 范围 → 显示名；顺序即弹窗里的顺序 */
    val SCOPES = linkedMapOf(
        "settings" to "设置", "skins" to "皮肤与背景", "plugins" to "插件",
        "library" to "本机喜欢与歌单", "recents" to "最近播放", "stats" to "听歌统计",
    )
    /** 设置里这些组会进快照；账号（ncm / qq / plugin_*）、授权（plugin_perms）、备份地址（webdav）一律不进 */
    private val SETTING_SETS = listOf("ui", "fx", "lyricOffset")
    /** 只对本机有意义的设置：目录、渲染方式、低内存模式 */
    private val DEVICE_KEYS = setOf("dlDir", "pickDir", "pickPins", "render", "lowMem", "desktopPhoneLayout")
    private fun deviceOnly(k: String, v: Any?) = k in DEVICE_KEYS ||
        (v as? String)?.let { it.startsWith("/") || it.startsWith("file:") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(it) } == true

    private val bgFile get() = File(Plat.impl.filesDir, "bg.jpg")

    class Result(val snapshot: JSONObject, val omitted: List<String>)

    /** 生成快照（不弹窗；插件入口见 [create]） */
    fun build(scopes: Set<String>, skinImage: Boolean = false): Result {
        val data = JSONObject(); val omitted = mutableListOf<String>()
        if ("settings" in scopes) data.put("settings", JSONObject().apply {
            SETTING_SETS.forEach { n ->
                val o = Backup.prefsJson(n)
                o.keys().asSequence().toList().filter { deviceOnly(it, o.opt(it)) }.forEach { k -> o.remove(k); omitted += "settings.$n.$k" }
                put(n, o)
            }
        })
        if ("skins" in scopes) data.put("skins", JSONObject().put("bg", Backup.prefsJson("bg")).apply {
            val f = bgFile
            if (skinImage && f.isFile && f.length() in 1..MAX_IMAGE) put("image", Base64.encode(f.readBytes()))
            else if (f.isFile) omitted += "skins.image"
        })
        if ("plugins" in scopes) data.put("plugins", JSONArray().apply {
            Plugins.list.value.take(MAX_PLUGINS).forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("version", it.version).put("script", it.file.readText())) }
        })
        if ("library" in scopes) data.put("library", JSONObject(LocalLib.dump()).let { o ->
            fun strip(a: JSONArray?, where: String) = JSONArray().also { out ->
                for (i in 0 until (a?.length() ?: 0)) a!!.optJSONObject(i)?.let { t -> if (Track.fromJson(t).local) omitted += where else out.put(t) }
            }
            JSONObject().put("liked", strip(o.optJSONArray("liked"), "library.liked.local"))
                .put("lists", JSONArray().apply {
                    val a = o.optJSONArray("lists") ?: JSONArray()
                    for (i in 0 until a.length()) a.optJSONObject(i)?.let { l -> put(JSONObject(l.toString()).put("tracks", strip(l.optJSONArray("tracks"), "library.lists.local"))) }
                })
        })
        if ("recents" in scopes) data.put("recents", JSONArray(Store.recentEntries.value.filter { !it.track.local }.map { it.toJson() }))
        if ("stats" in scopes) data.put("stats", Stats.dump())
        val snap = JSONObject().put("kind", KIND).put("v", 1).put("at", System.currentTimeMillis())
            .put("from", Plat.impl.name).put("app", APP_VERSION).put("scopes", JSONArray(SCOPES.keys.filter { data.has(it) })).put("data", data)
        return Result(snap, omitted.distinct())
    }

    /** 看一眼快照：来源、时间、每个范围的大致内容；不写任何东西 */
    fun inspect(snap: JSONObject): JSONObject {
        if (snap.optString("kind") != KIND) throw SourceError("这不是 NEKOPLAY 的配置快照", ErrCode.INVALID)
        if (snap.optInt("v") > 1) throw SourceError("快照来自更新的 NEKOPLAY（格式 v${snap.optInt("v")}），请先更新", ErrCode.UNSUPPORTED)
        val d = snap.optJSONObject("data") ?: JSONObject()
        val items = JSONArray()
        SCOPES.forEach { (k, label) ->
            if (!d.has(k)) return@forEach
            val o = JSONObject().put("scope", k).put("label", tr(label))
            when (k) {
                "settings" -> o.put("count", SETTING_SETS.sumOf { d.getJSONObject(k).optJSONObject(it)?.length() ?: 0 })
                "skins" -> o.put("image", d.getJSONObject(k).has("image"))
                "plugins" -> o.put("count", d.getJSONArray(k).length()).put("items", JSONArray().apply {
                    val a = d.getJSONArray(k)
                    for (i in 0 until a.length()) a.optJSONObject(i)?.let { put(JSONObject().put("id", it.optString("id")).put("name", it.optString("name")).put("version", it.optString("version"))) }
                })
                "library" -> d.getJSONObject(k).let { o.put("liked", it.optJSONArray("liked")?.length() ?: 0).put("lists", it.optJSONArray("lists")?.length() ?: 0) }
                "recents" -> o.put("count", d.getJSONArray(k).length())
                "stats" -> o.put("bytes", d.optString(k).length)
            }
            items.put(o)
        }
        return JSONObject().put("ok", true).put("v", snap.optInt("v")).put("at", snap.optLong("at")).put("from", snap.optString("from"))
            .put("app", snap.optString("app")).put("scopes", items)
    }

    private fun scopesOf(o: JSONObject): Set<String> = o.optJSONArray("scopes")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in SCOPES }.toSet() } ?: SCOPES.keys

    /** 插件入口：本体弹窗让用户勾选范围，确认后交给插件 */
    suspend fun create(s: JsSource, o: JSONObject): JSONObject {
        val want = scopesOf(o)
        val fields = SCOPES.map { (k, label) -> HostAsk.Field(k, "check", tr(label), on = k in want) } +
            (if (bgFile.isFile) listOf(HostAsk.Field("skinImage", "check", tr("打包背景图片"), tr("图片会随快照一起交给插件"), on = o.optBoolean("skinImage")))
            else emptyList())
        val r = HostAsk.ask(s.id, tr("生成配置快照"), tr("选中的内容会交给插件。快照不含账号登录状态、配对密钥和插件授权，也不带本机文件路径。"), fields, ok = "生成") { v ->
            if (SCOPES.keys.none { v.optBoolean(it) }) tr("至少选一项") else null
        } ?: return JSONObject().put("ok", false).put("reason", "cancelled")
        val res = withContext(Dispatchers.IO) { build(SCOPES.keys.filter { r.optBoolean(it) }.toSet(), r.optBoolean("skinImage")) }
        if (res.snapshot.toString().length > MAX_BYTES) return JSONObject().put("ok", false).put("reason", "too_large").put("message", tr("快照太大，少选几项再试"))
        return JSONObject().put("ok", true).put("snapshot", res.snapshot).put("omitted", JSONArray(res.omitted))
    }

    /** 插件入口：先给用户看快照内容并勾选，再逐项恢复；返回每项的结果 */
    suspend fun restore(s: JsSource, o: JSONObject): JSONObject {
        val snap = o.optJSONObject("snapshot") ?: throw SourceError("缺少快照", ErrCode.INVALID)
        if (snap.toString().length > MAX_BYTES) throw SourceError("快照太大", ErrCode.LIMIT)
        val info = inspect(snap)
        val d = snap.getJSONObject("data")
        val want = scopesOf(o)
        val have = SCOPES.keys.filter { d.has(it) }
        if (have.isEmpty()) return JSONObject().put("ok", false).put("reason", "nothing")
        val plugins = d.optJSONArray("plugins")?.let { a -> (0 until minOf(a.length(), MAX_PLUGINS)).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        val fields = have.filter { it != "plugins" }.map { k -> HostAsk.Field(k, "check", tr(SCOPES.getValue(k)), sub = summary(info, k), on = k in want) } +
            plugins.mapIndexed { i, p ->
                val perms = runCatching { PluginPerms.inspect(p.optString("script")).declared }.getOrDefault(emptySet())
                HostAsk.Field("p$i", "check", tr("插件") + "：" + p.optString("name").ifEmpty { p.optString("id") } + " " + p.optString("version"),
                    sub = if (perms.isEmpty()) tr("不需要权限") else tr("会授予：") + perms.joinToString("、") { tr(PluginPerms.label(it)) }, on = "plugins" in want)
            }
        val text = tr("来自") + " ${info.optString("from")} · NEKOPLAY ${info.optString("app")} · ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(java.util.Date(info.optLong("at")))}\n" +
            tr("选中的部分会覆盖本机现有内容；账号登录状态不会恢复。")
        val r = HostAsk.ask(s.id, tr("恢复配置快照"), text, fields, ok = "恢复", danger = true) { v ->
            if (fields.none { v.optBoolean(it.key) }) tr("至少选一项") else null
        } ?: return JSONObject().put("ok", false).put("reason", "cancelled")
        val results = JSONArray()
        fun report(scope: String, state: String, msg: String = "") = results.put(JSONObject().put("scope", scope).put("state", state).apply { if (msg.isNotEmpty()) put("message", msg) })
        for (k in have) {
            if (k == "plugins") {
                plugins.forEachIndexed { i, p -> if (r.optBoolean("p$i")) restorePlugin(s, p, ::report) else report("plugins:" + p.optString("id"), "skipped", tr("没选")) }
                continue
            }
            if (!r.optBoolean(k)) { report(k, "skipped", tr("没选")); continue }
            runCatching { apply(k, d) }.fold({ report(k, "ok", it) }, { report(k, "failed", it.message ?: "出错了") })
        }
        withContext(Dispatchers.Main) { Store.reloadLiked() }
        return JSONObject().put("ok", true).put("results", results)
    }

    private fun summary(info: JSONObject, k: String): String {
        val a = info.optJSONArray("scopes") ?: return ""
        val o = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("scope") == k } ?: return ""
        return when (k) {
            "library" -> tr("我喜欢") + " ${o.optInt("liked")} · " + tr("歌单") + " ${o.optInt("lists")}"
            "skins" -> if (o.optBoolean("image")) tr("含背景图片") else tr("不含背景图片")
            "settings", "recents" -> "${o.optInt("count")} " + tr("项")
            else -> ""
        }
    }

    private suspend fun restorePlugin(s: JsSource, p: JSONObject, report: (String, String, String) -> Unit) {
        val id = p.optString("id"); val key = "plugins:$id"; val text = p.optString("script")
        when {
            id == s.id -> report(key, "skipped", tr("正在使用的插件不覆盖"))
            Plugins.get(id)?.file?.let { runCatching { it.readText() }.getOrNull() } == text -> report(key, "skipped", tr("已是同一版本"))
            else -> runCatching { Plugins.import(text, PluginPerms.inspect(text).declared, "snapshot") }
                .fold({ report(key, "ok", "") }, { report(key, "failed", it.message ?: "安装失败") })
        }
    }

    /** 写入一个范围；返回给用户看的补充说明 */
    private suspend fun apply(k: String, d: JSONObject): String = withContext(Dispatchers.IO) {
        when (k) {
            "settings" -> {
                val o = d.getJSONObject(k)
                SETTING_SETS.forEach { n -> o.optJSONObject(n)?.let { src ->
                    val clean = JSONObject(); src.keys().forEach { key -> if (!deviceOnly(key, src.opt(key))) clean.put(key, src.get(key)) }
                    Backup.writePrefs(n, clean)
                } }
                tr("部分设置重启后生效")
            }
            "skins" -> {
                val o = d.getJSONObject(k)
                o.optString("image").takeIf { it.isNotEmpty() }?.let { Bg.set(Base64.decode(it)) }
                o.optJSONObject("bg")?.let { Backup.writePrefs("bg", it) }
                ""
            }
            "library" -> {
                val o = d.getJSONObject(k)
                val mine = JSONObject(LocalLib.dump())
                // 本机自己的本地文件歌保留（快照里本来就不带），其余按快照替换；歌单整体替换，不跨设备合并
                val liked = JSONArray().apply {
                    o.optJSONArray("liked")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (!Track.fromJson(it).local) put(it) } }
                    mine.optJSONArray("liked")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (Track.fromJson(it).local) put(it) } }
                }
                LocalLib.restore(JSONObject(mine.toString()).put("liked", liked).put("lists", o.optJSONArray("lists") ?: JSONArray()).toString())
                ""
            }
            "recents" -> {
                val a = d.getJSONArray(k)
                val l = (0 until a.length()).mapNotNull { runCatching { RecentEntry.fromJson(a.getJSONObject(it)) }.getOrNull() }
                withContext(Dispatchers.Main) { Store.restoreRecentEntries(l) }
                ""
            }
            "stats" -> { d.optString(k).takeIf { it.isNotEmpty() }?.let { Stats.restore(it) }; "" }
            else -> throw SourceError("未知范围：$k", ErrCode.INVALID)
        }
    }
}
