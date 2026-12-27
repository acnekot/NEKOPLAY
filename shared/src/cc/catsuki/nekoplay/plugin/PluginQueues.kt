package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件开的播放队列（player.queues）：注册对象里写 queues: [{ id, title, route, visibleWhen }]，播放列表顶上就多一个切换；
 * 切过去是插件画的一小块（render，ctx.route 是这里的 route）和那份列表。命令和快照带 queue: id 时只管那一份：
 * 用户切回自己的列表后，命令只改停着的数据，不出声也不动用户在听的。
 * queueStatus 报这份队列的状态（标签上的小灯），live 为 true 时后台也保持同步（[SyncHold]）。
 */
object PluginQueues {
    class Decl(val pid: String, val id: String, val title: String, val route: String, val visibleWhen: String) { val key get() = QueueSlots.keyOf(pid, id) }

    fun of(s: JsSource): List<Decl> = (s.contrib.optJSONArray("queues") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.mapNotNull { o ->
        val id = o.optString("id").ifEmpty { return@mapNotNull null }
        Decl(s.id, id, o.optString("title").ifEmpty { s.name }.take(20), o.optString("route", id), o.optString("visibleWhen"))
    }
    /** 播放列表里要露出来的；开着的队列即使开关关了也留着，不然切不回去 */
    fun shown(): List<Decl> = Plugins.enabled.filter { it.isFeature }.flatMap { of(it) }
        .filter { PluginBridge.shown(it.pid, it.visibleWhen) || QueueSlots.state.value.has(it.key) }

    private fun fail(reason: String, msg: String) = JSONObject().put("ok", false).put("reason", reason).put("message", msg)
    private val ok get() = JSONObject().put("ok", true)

    /** 停着的列表没有真正的队列项 ID，用修订号加序号顶替：列表一变旧的就认不出来 */
    private fun rev(q: ParkedQueue): Long = -(q.tracks.fold(q.tracks.size.toLong()) { a, t -> (a * 31 + t.id.hashCode()) and 0xFFFFFFFFFFFL } + 1)
    private fun itemId(rev: Long, i: Int) = "p${-rev}-$i"

    /** 某一份队列的快照（[QueueSlots.OWN] 是用户自己的）：正用着就是播放器的快照；停着时进度按时间算。open 是开没开，active 是不是正用着 */
    fun snapshot(key: String, queue: Boolean): JSONObject {
        if (QueueSlots.active == key) return PlayerSnapshot.json(queue).put("open", true).put("active", true)
        val q = QueueSlots.parked(key) ?: return JSONObject().put("open", false).put("active", false).put("queueSize", 0).put("track", JSONObject.NULL)
            .apply { if (queue) put("queue", JSONArray()).put("items", JSONArray()) }
        val t = q.current
        val r = rev(q)
        return JSONObject().put("open", true).put("active", false).put("queueRev", r).put("at", q.at)
            .put("itemId", if (t == null) JSONObject.NULL else itemId(r, q.index))
            .put("playing", q.playing).put("loading", false).put("ready", t != null).put("index", q.index).put("mode", PlayerSnapshot.modeName(q.mode)).put("fm", false)
            .put("position", q.position).put("duration", t?.durationMs ?: 0L)
            .put("track", t?.let { PluginBridge.trackJson(it) } ?: JSONObject.NULL).put("queueSize", q.tracks.size)
            .apply { if (queue) put("queue", PluginBridge.tracksJson(q.tracks)).put("items", JSONArray(q.tracks.indices.map { itemId(r, it) })) }
    }

    /** 队列本身的开、换、关；别的命令返回 null */
    fun manage(key: String, op: String, c: JSONObject): JSONObject? {
        val locked = c.optBoolean("locked"); val apart = c.optBoolean("apart"); val stepped = c.optString("advance") == "plugin"
        when (op) {
            "openQueue" -> if (c.optString("from") == "current") QueueSlots.openFromCurrent(key, locked, apart, stepped)
                else { QueueSlots.open(key, locked, apart, stepped); if (c.optBoolean("use", true)) QueueSlots.use(key) }
            "useQueue" -> { if (!QueueSlots.state.value.has(key)) return closed(); QueueSlots.use(key, c.optBoolean("play")) }
            "leaveQueue" -> if (QueueSlots.active == key) QueueSlots.use(QueueSlots.OWN, c.optBoolean("play"))
            "closeQueue" -> QueueSlots.close(key)
            "queueStatus" -> {
                val tone = c.optString("tone")
                if (tone.isNotEmpty() && tone !in QueueSlots.Status.TONES) return fail("invalid", "tone 只能是 ok / busy / bad")
                val st = QueueSlots.Status(tone, c.optString("text").take(8), c.optBoolean("live"))
                if (!QueueSlots.status(key, st.takeIf { tone.isNotEmpty() || it.live })) return closed()
            }
            else -> return null
        }
        return ok
    }

    private fun closed() = fail("closed", "这份队列没有打开")

    /** 停着的那份队列上执行 player.execute 的命令，含义和正在用时一样，只是没有声音 */
    fun command(key: String, op: String, c: JSONObject, tracks: List<Track>): JSONObject {
        val q = QueueSlots.parked(key) ?: return closed()
        val now = System.currentTimeMillis()
        val r = rev(q)
        fun item() = c.optString("item").let { id -> q.tracks.indices.firstOrNull { itemId(r, it) == id } }
        fun put(n: ParkedQueue): JSONObject { QueueSlots.edit(key) { n }; return ok }
        val pos = c.optLong("position").coerceAtLeast(0L)
        when (op) {
            "openQueue", "useQueue", "leaveQueue", "closeQueue" -> return fail("invalid", "不支持的命令：$op")
            "add" -> {
                if (tracks.isEmpty()) return fail("invalid", "缺少 tracks")
                if (q.tracks.isEmpty()) return put(q.copy(tracks = tracks, index = 0, position = 0L, at = now, playing = false))
                val at = when (val a = c.optString("after", "end")) {
                    "end" -> q.tracks.size
                    "current" -> q.index + 1
                    else -> (q.tracks.indices.firstOrNull { itemId(r, it) == a } ?: return fail("not_found", "队列里没有这一项")) + 1
                }
                return put(q.edit(q.tracks.toMutableList().apply { addAll(at, tracks) }, if (at <= q.index) q.index + tracks.size else q.index))
            }
            "replace" -> {
                if (tracks.isEmpty()) return fail("invalid", "缺少 tracks")
                val i = c.optInt("index", 0).takeIf { it in tracks.indices } ?: return fail("invalid", "index 超出范围")
                val mode = c.optString("mode").takeIf { it.isNotEmpty() }?.let { PlayerSnapshot.modeOf(it) ?: return fail("invalid", "不认识的播放模式：$it") }
                return put(q.copy(tracks = tracks, mode = mode ?: q.mode).jump(i, pos, now, c.optBoolean("play", true)))
            }
        }
        if (op == "swap") {
            val i = c.optInt("index", 0).takeIf { it in tracks.indices } ?: return fail("invalid", "index 超出范围")
            return if (q.current?.id == tracks[i].id) put(q.edit(tracks, i)) else fail("conflict", "正在放的已经不是这首")
        }
        if (q.current == null) return fail("empty", "队列是空的")
        return when (op) {
            "play" -> put(q.copy(playing = true, at = now))
            "pause" -> put(q.copy(playing = false, at = now))
            "toggle" -> put(q.copy(playing = !q.playing, at = now))
            "next" -> put(q.jump((q.index + 1) % q.tracks.size, 0L, now, true))
            "prev" -> put(q.jump((q.index - 1 + q.tracks.size) % q.tracks.size, 0L, now, true))
            "seek" -> put(q.jump(q.index, pos, now))
            "playItem" -> put(q.jump(item() ?: return fail("not_found", "队列里没有这一项"), pos, now, true))
            "remove" -> {
                val i = item() ?: return fail("not_found", "队列里没有这一项")
                if (i == q.index) return fail("invalid", "不能移除正在放的这一项，先切到别的歌")
                put(q.edit(q.tracks.toMutableList().apply { removeAt(i) }, if (i < q.index) q.index - 1 else q.index))
            }
            "move" -> {
                val i = item() ?: return fail("not_found", "队列里没有这一项")
                val to = c.optInt("to", -1).takeIf { it in q.tracks.indices } ?: return fail("invalid", "to 要是 0 到 ${q.tracks.size - 1}")
                put(q.edit(PlaylistOrder.move(q.tracks, i, to), EngineQueueOps.indexAfterMove(q.index, i, to)))
            }
            "clearUpcoming" -> put(q.edit(listOf(q.tracks[q.index]), 0))
            "mode" -> put(q.copy(mode = PlayerSnapshot.modeOf(c.optString("mode"))?.takeIf { it != Mode.HEARTBEAT } ?: return fail("invalid", "停着的队列只能用 loop_all / loop_one / shuffle")))
            else -> fail("invalid", "不支持的命令：$op")
        }
    }
}
