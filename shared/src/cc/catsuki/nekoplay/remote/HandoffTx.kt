package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * 本地曲目的跨设备引用（#57）：只带歌名、歌手、专辑、时长和文件大小，不带路径；
 * 目标设备在自己的本地曲库里找同一副本（歌名歌手一致、时长差 2 秒内，大小一致的优先）。
 */
object LocalRefs {
    private fun fileOf(t: Track): java.io.File? = t.src?.takeIf { it.startsWith("file:") }?.let { runCatching { java.io.File(java.net.URI(it)) }.getOrNull() }

    fun ref(t: Track): JSONObject? {
        if (t.src?.startsWith("file:") != true || t.title.isEmpty()) return null
        return JSONObject().put("kind", "local").apply { fileOf(t)?.let { f -> runCatching { f.length() }.getOrNull()?.takeIf { it > 0 }?.let { put("size", it) } } }
    }

    fun resolve(ref: JSONObject, ok: (Track) -> JSONObject, fail: (String, String) -> JSONObject): JSONObject {
        val title = ref.optString("title"); val artist = ref.optString("artist"); val dur = ref.optLong("duration"); val size = ref.optLong("size")
        if (title.isEmpty()) return fail("invalid_ref", "本地引用缺少歌名")
        val cands = LocalMusic.list.value.filter { it.title.equals(title, true) && (artist.isEmpty() || it.artist.equals(artist, true)) && (dur <= 0 || kotlin.math.abs(it.durationMs - dur) <= 2000) }
        if (cands.isEmpty()) return fail("no_local_copy", "本机本地曲库里没有「$title」")
        val best = cands.firstOrNull { size > 0 && fileOf(it)?.let { f -> runCatching { f.length() }.getOrNull() } == size } ?: cands.first()
        if (fileOf(best)?.let { runCatching { it.exists() }.getOrDefault(false) } == false) return fail("unreadable", "本机的「$title」文件读不到了")
        return ok(best).put("exact", size > 0 && fileOf(best)?.let { runCatching { it.length() }.getOrNull() } == size)
    }
}

/**
 * 有确认、可取消、可查询的接力事务（#57）：
 * - 目标：prepare 只解析并检查当前曲目能不能放，不动自己的播放队列；commit 才按最终快照换队列（暂停的会话接力后仍暂停）；
 * - 原设备：freeze 核对期望后停止出声，返回实际停下时的曲目、进度、队列、模式和原来是否在放；
 * - 两边都能 abort、status；事务只存在内存里，App 重启后查询为 unknown（结果不明，交给用户决定）。
 */
object HandoffTx {
    @Volatile var ttlMs = 60_000L
    class Tx(val id: String, val role: String, var state: String, val at: Long = System.currentTimeMillis()) {
        var expires = at + ttlMs
        var list: List<Track> = emptyList(); var index = 0
        var wasPlaying = false
        var result: JSONObject? = null
        fun json() = JSONObject().put("txId", id).put("role", role).put("state", state).put("at", at).put("expiresAt", expires).apply { result?.let { put("result", it) } }
    }
    private val txs = LinkedHashMap<String, Tx>()
    private fun newId() = (1..8).joinToString("") { "%02x".format(Random.nextInt(256)) }
    private fun fail(reason: String, msg: String) = JSONObject().put("ok", false).put("reason", reason).put("message", msg)
    /** 按「角色:ID」存：同一个事务在目标和原设备各有一份（测试里两边在同一台机器上也不冲突） */
    private fun keep(t: Tx) = synchronized(txs) { txs["${t.role}:${t.id}"] = t; while (txs.size > 32) txs.remove(txs.keys.first()) }
    private fun get(id: String, role: String? = null): Tx? = synchronized(txs) {
        if (role != null) txs["$role:$id"] else txs["target:$id"] ?: txs["source:$id"]
    }?.also { if (it.state == "prepared" && System.currentTimeMillis() > it.expires) it.state = "expired" }

    /** 快照里的曲目：引用（有 kind）只构造不验证，播到时再解析；对象原样 */
    private suspend fun tracksOf(s: JsSource, a: JSONArray?): List<Track?> = (0 until (a?.length() ?: 0)).map { i ->
        val o = a!!.optJSONObject(i) ?: return@map null
        if (o.has("kind")) TrackRefs.lazyTrack(s, o) else PluginBridge.trackFrom(s, o).takeIf { it.id.isNotEmpty() }
    }

    /** 当前这首能不能在本机放：解析引用、取一次播放地址（音源插件）或检查文件 */
    private suspend fun verify(s: JsSource, o: JSONObject?): Pair<Track?, JSONObject?> {
        if (o == null) return null to fail("invalid", "缺少当前曲目")
        if (o.has("kind")) {
            val r = TrackRefs.resolve(o)
            if (!r.optBoolean("ok")) return null to r
            val t = PluginBridge.trackFrom(s, r.getJSONObject("track"))
            return check(t)
        }
        return check(PluginBridge.trackFrom(s, o).takeIf { it.id.isNotEmpty() } ?: return null to fail("invalid", "曲目缺少 id"))
    }
    private suspend fun check(t: Track): Pair<Track?, JSONObject?> {
        if (t.local) return t to null
        return try {
            val st = SourcePlayback.resolve(t.id, Engine.q, MediaPurpose.PLAYBACK).requireStream()
            t to st.trial?.let { JSONObject().put("ok", true).put("warning", "trial_only").put("message", it) }
        } catch (e: Throwable) { null to fail("unplayable", e.message ?: "这首歌在本机放不了") }
    }

    suspend fun prepare(s: JsSource, o: JSONObject): JSONObject {
        val items = o.optJSONArray("tracks") ?: return fail("invalid", "缺少 tracks")
        val index = o.optInt("index", 0)
        val (cur, err) = verify(s, items.optJSONObject(index))
        if (cur == null) return err ?: fail("unplayable", "这首歌在本机放不了")
        val tx = Tx(newId(), "target", "prepared")
        o.optLong("ttl").takeIf { it > 0 }?.let { tx.expires = tx.at + it.coerceIn(5_000L, 300_000L) }
        val list = tracksOf(s, items).toMutableList(); list[index] = cur
        tx.list = list.filterNotNull(); tx.index = list.take(index).count { it != null }
        keep(tx)
        return JSONObject().put("ok", true).put("txId", tx.id).put("expiresAt", tx.expires).put("track", PluginBridge.trackJson(cur))
            .apply { err?.optString("warning")?.takeIf { it.isNotEmpty() }?.let { put("warning", it).put("message", err.optString("message")) } }
    }

    /** 原设备：核对期望后停下，返回实际停下时的状态；队列里的曲目都转成引用（转不了的给出 null） */
    suspend fun freeze(o: JSONObject): JSONObject {
        val id = o.optString("txId").ifEmpty { return fail("invalid", "缺少 txId") }
        get(id, "source")?.let { return it.result ?: fail("duplicate", "这个事务已经冻结过") }
        val e = o.optJSONObject("expect")
        val pre = withContext(Dispatchers.Main) { Engine.state.value }
        PlayerSnapshot.json(queue = false)
        if (e != null) {
            if (e.has("queueRev") && e.optLong("queueRev") != PlayerSnapshot.queueRev) return fail("conflict", "队列已经变了")
            if (e.has("item") && e.optString("item") != QueueItems.of(pre.queue).getOrNull(pre.index)) return fail("conflict", "已经换歌了")
        }
        val wasPlaying = pre.playing || (pre.loading && pre.want)
        val rel = Handoff.release()
        val st = Engine.state.value
        val snap = PlayerSnapshot.json(queue = false)
        val res = JSONObject().put("ok", rel.optBoolean("ok")).put("txId", id).put("wasPlaying", wasPlaying).put("position", rel.optLong("position"))
            .put("index", st.index).put("mode", PlayerSnapshot.modeName(st.mode)).put("itemId", snap.opt("itemId"))
            .put("tracks", JSONArray(st.queue.map { TrackRefs.refOf(it) ?: JSONObject.NULL })).put("snapshot", snap)
        keep(Tx(id, "source", "frozen").also { it.wasPlaying = wasPlaying; it.result = res; it.expires = Long.MAX_VALUE })
        return res
    }

    /** 目标：按原设备冻结时的最终快照提交；重复提交返回同一个结果 */
    suspend fun commit(s: JsSource, o: JSONObject): JSONObject {
        val tx = get(o.optString("txId"), "target") ?: return fail("unknown", "没有这个事务（可能已过期或 App 重启过）")
        if (tx.role != "target") return fail("invalid", "这个事务不是本机准备的")
        tx.result?.let { return it }
        if (tx.state != "prepared") return fail(tx.state, "事务已经是 ${tx.state}")
        val f = o.optJSONObject("snapshot") ?: return fail("invalid", "缺少最终快照")
        tx.state = "committing"
        val idx = f.optInt("index", tx.index)
        val items = f.optJSONArray("tracks")
        var list = tx.list; var at = tx.index
        if (items != null) {
            val (cur, err) = verify(s, items.optJSONObject(idx))
            if (cur == null) { tx.state = "failed"; return (err ?: fail("unplayable", "最终曲目在本机放不了")).also { tx.result = it } }
            val l = tracksOf(s, items).toMutableList(); l[idx] = cur
            list = l.filterNotNull(); at = l.take(idx).count { it != null }
        }
        val mode = f.optString("mode").takeIf { it.isNotEmpty() }?.let { PlayerSnapshot.modeOf(it) }
        withContext(Dispatchers.Main) { Engine.prepare(list, at, f.optLong("position").coerceAtLeast(0L), mode) }
        val r = if (f.optBoolean("wasPlaying", true)) Handoff.start(JSONObject()) else waitReady()
        tx.state = if (r.optBoolean("ok")) "committed" else "failed"
        tx.result = r.put("txId", tx.id).put("state", tx.state)
        return tx.result!!
    }
    private suspend fun waitReady(): JSONObject {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < Handoff.READY_TIMEOUT_MS) {
            delay(100)
            if (Engine.ready) return JSONObject().put("ok", true).put("snapshot", PlayerSnapshot.json(queue = false))
            if (!Engine.state.value.loading && Engine.error.value != null) return fail("load_failed", Engine.error.value ?: "打不开这首歌")
        }
        return fail("timeout", "等了 ${Handoff.READY_TIMEOUT_MS / 1000} 秒还没准备好")
    }

    /** 取消：目标端什么都没动过，直接作废；原设备 resume=true 时接着放（只在能确认目标没开始时这样做） */
    suspend fun abort(o: JSONObject): JSONObject {
        val tx = get(o.optString("txId"), o.optString("role").takeIf { it == "source" || it == "target" }) ?: return fail("unknown", "没有这个事务")
        if (tx.state == "committed" || tx.state == "committing") return fail("too_late", "目标已经提交")
        tx.state = "aborted"
        if (tx.role == "source" && tx.wasPlaying && o.optBoolean("resume")) Handoff.start(JSONObject())
        return JSONObject().put("ok", true).put("txId", tx.id).put("state", "aborted")
    }

    fun status(id: String, role: String? = null): JSONObject = get(id, role)?.json()?.put("ok", true) ?: JSONObject().put("ok", true).put("txId", id).put("state", "unknown")

    /** 原设备失联时「从最后已知进度在这里播放」：先弹本体提醒，用户确认后才换队列开始放 */
    suspend fun takeover(s: JsSource, o: JSONObject): JSONObject {
        HostAsk.ask(s.id, tr("从最后已知进度在这里播放？"), tr("联系不上原来播放的设备，无法确认它已经停下，两台设备可能会同时出声。"), ok = "在这里播放")
            ?: return fail("cancelled", "用户取消")
        val items = o.optJSONArray("tracks") ?: return fail("invalid", "缺少 tracks")
        val idx = o.optInt("index", 0)
        val (cur, err) = verify(s, items.optJSONObject(idx))
        if (cur == null) return err ?: fail("unplayable", "这首歌在本机放不了")
        val l = tracksOf(s, items).toMutableList(); l[idx] = cur
        val mode = o.optString("mode").takeIf { it.isNotEmpty() }?.let { PlayerSnapshot.modeOf(it) }
        withContext(Dispatchers.Main) { Engine.prepare(l.filterNotNull(), l.take(idx).count { it != null }, o.optLong("position").coerceAtLeast(0L), mode) }
        return Handoff.start(JSONObject())
    }
}
