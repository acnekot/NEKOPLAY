package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * 队列项 ID（#57）：同一首歌在队列里出现多次时也能分清是哪一项。
 * 队列每次变化后按「最长公共子序列 + 同曲目就近配对」把旧 ID 挪到新队列上，留下来的项 ID 不变，移动的项也尽量保留 ID。
 */
object QueueItems {
    /** 每次启动 App 换一个，插件据此知道对方重启过（修订号从头算） */
    val sessionId: String = (1..8).joinToString("") { "%02x".format(Random.nextInt(256)) }
    private var ref: List<Track>? = null
    private var ids: List<String> = emptyList()
    private var seq = 0L

    @Synchronized fun of(queue: List<Track>): List<String> {
        if (queue === ref) return ids
        val old = ref?.map { it.id } ?: emptyList()
        val new = queue.map { it.id }
        ids = remap(old, ids, new) { "q" + (++seq).toString(36) }
        ref = queue
        return ids
    }

    internal fun remap(old: List<String>, oldIds: List<String>, new: List<String>, fresh: () -> String): List<String> {
        val out = arrayOfNulls<String>(new.size)
        val used = BooleanArray(old.size)
        if (old.size.toLong() * new.size <= 4_000_000L) {
            // 最长公共子序列：保持相对顺序的项沿用原来的 ID
            val dp = Array(old.size + 1) { IntArray(new.size + 1) }
            for (i in old.indices.reversed()) for (j in new.indices.reversed())
                dp[i][j] = if (old[i] == new[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            var i = 0; var j = 0
            while (i < old.size && j < new.size) when {
                old[i] == new[j] -> { out[j] = oldIds.getOrNull(i); used[i] = true; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        } else {
            // 大队列先固定不变的两端，避免插删时同曲目的不同项互换。
            var start = 0
            while (start < minOf(old.size, new.size) && old[start] == new[start]) {
                out[start] = oldIds[start]; used[start] = true; start++
            }
            var i = old.lastIndex; var j = new.lastIndex
            while (i >= start && j >= start && old[i] == new[j]) {
                out[j] = oldIds[i]; used[i] = true; i--; j--
            }
        }
        // 同曲目旧项有富余时跳过较远的项，同时为后续重复项留足 ID。
        val left = HashMap<String, ArrayDeque<Int>>()
        for (i in old.indices) if (!used[i]) left.getOrPut(old[i]) { ArrayDeque() }.addLast(i)
        val remaining = HashMap<String, Int>()
        for (k in new.indices) if (out[k] == null) remaining[new[k]] = (remaining[new[k]] ?: 0) + 1
        for (k in new.indices) {
            if (out[k] != null) continue
            val candidates = left[new[k]] ?: continue
            val count = remaining.getValue(new[k])
            while (candidates.size > count && kotlin.math.abs(candidates[1] - k) < kotlin.math.abs(candidates[0] - k)) candidates.removeFirst()
            candidates.removeFirstOrNull()?.let { out[k] = oldIds[it] }
            remaining[new[k]] = count - 1
        }
        return out.map { it ?: fresh() }
    }

    fun indexOf(itemId: String): Int = synchronized(this) { of(Engine.state.value.queue).indexOf(itemId) }
}

/**
 * 带回执的播放命令（#57 player.session.execute）：命令在主线程上对照「期望」检查后执行，
 * 返回执行后的修订号和快照；涉及加载的命令可以 wait 到真正开始（或失败）再返回。
 */
object PlayerCommands {
    private fun fail(reason: String, msg: String) = JSONObject().put("ok", false).put("reason", reason).put("message", msg)
    private fun tracks(s: JsSource, a: JSONArray?): List<Track> =
        (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let { o ->
            // 远端会话转来的命令带的是跨设备引用（有 kind），在这台设备上按引用构造曲目
            if (o.has("kind")) TrackRefs.lazyTrack(s, o) else PluginBridge.trackFrom(s, o).takeIf { t -> t.id.isNotEmpty() } } }

    suspend fun execute(s: JsSource, c: JSONObject): JSONObject {
        val op = c.optString("op")
        // slot：只对插件自己开的那份队列（PluginQueues）；正用着就照常执行，停着只改停着的数据
        val slot = c.optString("slot").let { if (it.isEmpty()) null else QueueSlots.keyOf(s.id, it) }
        fun snapshot() = if (slot == null) PlayerSnapshot.json(queue = false) else PluginQueues.snapshot(slot, queue = false)
        var live = true
        // 看用没用着和执行在主线程上一气做完，中间插不进用户的切换
        val r = withContext(Dispatchers.Main) {
            if (slot == null) return@withContext apply(s, op, c)
            if (PluginQueues.of(s).none { it.key == slot }) return@withContext fail("invalid", "注册对象的 queues 里没有这份队列")
            live = false
            PluginQueues.manage(slot, op, c)?.let { return@withContext it }
            if (QueueSlots.active != slot) return@withContext PluginQueues.command(slot, op, c, tracks(s, c.optJSONArray("tracks")))
            live = true
            QueueSlots.inside { apply(s, op, c) }
        }
        if (!r.optBoolean("ok")) return r.put("snapshot", snapshot())
        val loads = live && op in setOf("next", "prev", "playItem", "replace") && Engine.state.value.let { it.loading || it.want }
        if (loads && c.optBoolean("wait")) {
            val t0 = System.currentTimeMillis(); val target = Engine.state.value.current?.id
            while (System.currentTimeMillis() - t0 < Handoff.READY_TIMEOUT_MS) {
                delay(100)
                val st = Engine.state.value
                if (st.current?.id != target || (slot != null && QueueSlots.active != slot)) return fail("superseded", "执行期间又换了歌").put("snapshot", snapshot())
                if (!st.loading) {
                    if (Engine.error.value != null && !Engine.ready) return fail("load_failed", Engine.error.value ?: "打不开这首歌").put("snapshot", snapshot())
                    break
                }
            }
        }
        val snap = snapshot()
        return JSONObject().put("ok", true).put("settled", !loads || c.optBoolean("wait")).put("rev", snap.optLong("rev"))
            .put("queueRev", snap.optLong("queueRev")).put("snapshot", snap)
    }

    /** 在主线程里：先核对期望（队列修订号、当前项），再执行 */
    private fun apply(s: JsSource, op: String, c: JSONObject): JSONObject {
        val st = Engine.state.value
        val ids = QueueItems.of(st.queue)
        PlayerSnapshot.json(queue = false) // 让修订号追上当前状态
        c.optJSONObject("expect")?.let { e ->
            if (e.has("queueRev") && e.optLong("queueRev") != PlayerSnapshot.queueRev) return fail("conflict", "队列已经变了（期望修订号 ${e.optLong("queueRev")}，现在 ${PlayerSnapshot.queueRev}）")
            if (e.has("item") && e.optString("item") != ids.getOrNull(st.index)) return fail("conflict", "当前播放的已经不是期望的那一项")
        }
        fun idx(key: String): Int? = c.optString(key).takeIf { it.isNotEmpty() }?.let { ids.indexOf(it) }?.takeIf { it >= 0 }
        when (op) {
            "play" -> if (!st.playing && !(st.loading && st.want)) { if (st.current == null) return fail("empty", "没有要放的歌"); Engine.toggle() }
            "pause" -> if (st.loading && st.want) Engine.toggle() else if (st.playing) Engine.pause()
            "toggle" -> Engine.toggle()
            "next" -> { if (st.queue.isEmpty()) return fail("empty", "队列是空的"); Engine.next() }
            "prev" -> { if (st.queue.isEmpty()) return fail("empty", "队列是空的"); Engine.prev() }
            "seek" -> { if (st.current == null) return fail("empty", "没有在放的歌"); Engine.seek(c.optLong("position").coerceAtLeast(0L)) }
            "playItem" -> {
                val i = idx("item") ?: return fail("not_found", "队列里没有这一项")
                if (c.has("position")) Engine.prepare(st.queue, i, c.optLong("position").coerceAtLeast(0L)).also { Engine.toggle() } else Engine.playAt(i)
            }
            "add" -> {
                val add = tracks(s, c.optJSONArray("tracks")).ifEmpty { return fail("invalid", "缺少 tracks") }
                if (st.queue.isEmpty()) { Engine.prepare(add, 0, 0L); return JSONObject().put("ok", true) }
                val at = when (val a = c.optString("after", "end")) {
                    "end" -> st.queue.size
                    "current" -> st.index + 1
                    else -> (ids.indexOf(a).takeIf { it >= 0 } ?: return fail("not_found", "队列里没有这一项")) + 1
                }
                Engine.editQueue(st.queue.toMutableList().apply { addAll(at, add) }, if (at <= st.index) st.index + add.size else st.index)
            }
            "remove" -> {
                val i = idx("item") ?: return fail("not_found", "队列里没有这一项")
                if (i == st.index) return fail("invalid", "不能移除正在放的这一项，先切到别的歌")
                Engine.editQueue(st.queue.toMutableList().apply { removeAt(i) }, if (i < st.index) st.index - 1 else st.index)
            }
            "move" -> {
                val i = idx("item") ?: return fail("not_found", "队列里没有这一项")
                val to = c.optInt("to", -1).takeIf { it in st.queue.indices } ?: return fail("invalid", "to 要是 0 到 ${st.queue.size - 1}")
                val q = st.queue.toMutableList(); val t = q.removeAt(i); q.add(to, t)
                val cur = when { i == st.index -> to; i < st.index && to >= st.index -> st.index - 1; i > st.index && to <= st.index -> st.index + 1; else -> st.index }
                Engine.editQueue(q, cur)
            }
            "clearUpcoming" -> Engine.clearUpcoming()
            "swap" -> {
                val list = tracks(s, c.optJSONArray("tracks"))
                val i = c.optInt("index", 0).takeIf { it in list.indices } ?: return fail("invalid", "index 超出范围")
                if (st.current?.id != list[i].id) return fail("conflict", "正在放的已经不是这首")
                Engine.editQueue(list, i)
            }
            "replace" -> {
                val list = tracks(s, c.optJSONArray("tracks")).ifEmpty { return fail("invalid", "缺少 tracks") }
                val i = c.optInt("index", 0).takeIf { it in list.indices } ?: return fail("invalid", "index 超出范围")
                val mode = c.optString("mode").takeIf { it.isNotEmpty() }?.let { PlayerSnapshot.modeOf(it) ?: return fail("invalid", "不认识的播放模式：$it") }
                Engine.prepare(list, i, c.optLong("position").coerceAtLeast(0L), mode)
                if (c.optBoolean("play", true)) Engine.toggle()
            }
            "mode" -> Engine.setMode(PlayerSnapshot.modeOf(c.optString("mode")) ?: return fail("invalid", "播放模式只能是 loop_all / loop_one / shuffle / heartbeat"))
            else -> return fail("invalid", "不支持的命令：$op")
        }
        return JSONObject().put("ok", true)
    }
}
