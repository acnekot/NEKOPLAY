package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 远端会话（#57 player.session.registerProvider）：插件把另一台设备的播放状态发布进来，用户可以选它当「当前会话」。
 * 本机实际播放的永远是 [Engine]；界面、系统媒体控件、快捷键读 [Now]、发命令走 [Ctl]，由当前目标决定去本机还是转给插件。
 * 远端掉线时保留目标、显示断开，命令不发、也不落到本机；重连后插件推最新快照，断线期间的操作不重放。
 */
object Remote {
    const val CMD_TIMEOUT_MS = 8_000L
    const val MAX_PER_PLUGIN = 8
    val OPS = listOf("play", "pause", "toggle", "next", "prev", "seek", "playItem", "add", "remove", "move", "clearUpcoming", "replace", "mode")
    /** 要在 ops 里写明才算支持的操作（省略 ops 时不包括）：volume = 调那台设备的音量（#107） */
    val OPT_OPS = listOf("volume", "replacePage")
    private fun opsOf(a: JSONArray) = (0 until a.length()).map { a.optString(it) }.filter { it in OPS || it in OPT_OPS }.toSet()

    class Session(
        val key: String, val pid: String, val sid: String, val name: String, val platform: String,
        val connected: Boolean, val ops: Set<String>, val error: String, val actions: List<Pair<String, String>>,
        val state: PlayState, val items: List<String>, val position: Long, val posAt: Long, val duration: Long,
        /** 那台设备的音量 0~1；-1 = 不知道 */
        val volume: Float = -1f,
        /** 投放会话（#143，cast:true）：本机把歌投给了那台设备，界面跟着设备走 */
        val cast: Boolean = false,
        /** 设备报的进度可不可信（快照 positionKnown:false 时为 false）：不可信时不显示进度、不推算 */
        val posKnown: Boolean = true,
    ) {
        fun posNow(now: Long = System.currentTimeMillis()): Long {
            if (!posKnown) return 0L
            val p = if (state.playing && connected) position + (now - posAt) else position
            return if (duration > 0) p.coerceIn(0, duration) else p.coerceAtLeast(0)
        }
        internal fun with(connected: Boolean = this.connected, error: String = this.error, ops: Set<String> = this.ops, name: String = this.name,
                          actions: List<Pair<String, String>> = this.actions, state: PlayState = this.state, items: List<String> = this.items,
                          position: Long = this.position, posAt: Long = this.posAt, duration: Long = this.duration, volume: Float = this.volume,
                          posKnown: Boolean = this.posKnown) =
            Session(key, pid, sid, name, platform, connected, ops, error, actions, state, items, position, posAt, duration, volume, cast, posKnown)
    }

    val sessions = MutableStateFlow<List<Session>>(emptyList())
    /** 当前展示和控制的远端会话；null = 本机 */
    val active = MutableStateFlow<Session?>(null)
    /** 远端会话的进度（按快照采样点推算） */
    val pos = MutableStateFlow(0L)
    /** 给用户看的提示（断开没发出、远端拒绝、切回本机） */
    val notice = MutableStateFlow<String?>(null)
    private var target: String? = null
    private var seq = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ticker: Job? = null

    private fun refresh() {
        val a = sessions.value.firstOrNull { it.key == target }
        if (a == null && target != null) target = null
        active.value = a
        if (a != null) { pos.value = a.posNow(); if (ticker?.isActive != true) ticker = scope.launch { tick() } }
    }
    private suspend fun tick() { while (kotlinx.coroutines.currentCoroutineContext().isActive) { val a = active.value ?: break; pos.value = a.posNow(); delay(250) } }

    private fun src(pid: String) = Plugins.get(pid)

    // ---------- 插件这一侧 ----------
    fun register(s: JsSource, o: JSONObject): String = synchronized(this) {
        if (sessions.value.count { it.pid == s.id } >= MAX_PER_PLUGIN) throw SourceError("远端会话最多 $MAX_PER_PLUGIN 个", ErrCode.LIMIT)
        val name = o.optString("name").trim().take(40).ifEmpty { throw SourceError("缺少设备名 name", ErrCode.INVALID) }
        val sid = "r" + (++seq).toString(36)
        val ops = o.optJSONArray("ops")?.let(::opsOf) ?: OPS.toSet()
        val cast = o.optBoolean("cast")
        val empty = Session("${s.id}/$sid", s.id, sid, name, o.optString("platform").take(16), o.optBoolean("connected", true), ops, "", emptyList(),
            PlayState(), emptyList(), 0L, System.currentTimeMillis(), 0L, cast = cast)
        sessions.value = sessions.value + merge(s, empty, o)
        // 投放：用户刚点了投放，界面直接切过去跟着设备走；本机停下不出声
        if (cast) { target = empty.key; castStarted() }
        refresh()
        sid
    }

    /** 投放开始时把本机停下（播放器要在主线程操作）；测试里换掉 */
    internal var castStarted: () -> Unit = { main.launch { if (Engine.state.value.playing) Engine.pause() } }
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun update(s: JsSource, sid: String, o: JSONObject): Unit = synchronized(this) {
        val cur = sessions.value.firstOrNull { it.pid == s.id && it.sid == sid } ?: throw SourceError("没有这个远端会话：$sid", ErrCode.NOT_FOUND)
        sessions.value = sessions.value.map { if (it === cur) merge(s, cur, o) else it }
        refresh()
    }

    fun unregister(pid: String, sid: String?, message: String? = null) {
        val (gone, all) = synchronized(this) {
            val g = sessions.value.filter { it.pid == pid && (sid == null || it.sid == sid) }
            sessions.value = sessions.value - g.toSet()
            (g.firstOrNull { it.key == target } to g).also { refresh() }
        }
        val msg = message?.trim()?.take(120)?.ifEmpty { null }
        when {
            // 投放结束（停止、设备断开、设备换放别的）：说清楚，正在看的话顺带说切回了本机
            all.any { it.cast } -> {
                val c = gone ?: all.first { it.cast }
                notice.value = (msg ?: tr("投放已结束")) + "：${c.name}"
            }
            gone != null -> notice.value = (msg ?: tr("远端会话已关闭，已切回本机")) + "：${gone.name}"
        }
    }
    /** 插件关掉、被删或收回权限：它发布的会话全部撤掉 */
    fun dropPlugin(pid: String) = unregister(pid, null)

    private fun merge(s: JsSource, cur: Session, o: JSONObject): Session {
        var n = cur
        if (o.has("name")) n = n.with(name = o.optString("name").trim().take(40).ifEmpty { cur.name })
        if (o.has("connected")) n = n.with(connected = o.optBoolean("connected"))
        if (o.has("error")) n = n.with(error = o.optString("error").take(200))
        if (o.has("ops")) n = n.with(ops = o.optJSONArray("ops")?.let(::opsOf) ?: cur.ops)
        o.optJSONArray("actions")?.let { a ->
            n = n.with(actions = (0 until minOf(a.length(), 6)).mapNotNull { a.optJSONObject(it) }
                .mapNotNull { x -> x.optString("id").takeIf { it.isNotEmpty() }?.let { it to x.optString("label").take(24).ifEmpty { it } } })
        }
        o.optJSONObject("snapshot")?.let { n = snapshot(s, n, it) }
        return n
    }

    /** 和 nk.player.snapshot({ queue:true }) 同样的格式；不带 queue 时沿用上次的队列 */
    internal fun snapshot(s: JsSource, cur: Session, o: JSONObject): Session {
        val qa = o.optJSONArray("queue")
        var items = cur.items
        val queue: List<Track> = if (qa != null) {
            val ia = o.optJSONArray("items")
            val n = qa.length()
            items = (0 until n).map { ia?.optString(it)?.takeIf { x -> x.isNotEmpty() } ?: "i$it" }
            // 完整保留序号与队列项 ID，只有访问某一页时才解析该页曲目。
            val keys = items
            RemoteTracks(n) { i -> trackOf(s, qa.optJSONObject(i) ?: JSONObject(), keys[i]) }
        } else cur.state.queue
        val item = o.optString("itemId").takeIf { it.isNotEmpty() && it != "null" }
        var index = item?.let { items.indexOf(it) }?.takeIf { it >= 0 } ?: o.optInt("index", cur.state.index)
        var q = queue
        // 只有当前曲目、没有队列（比如事件里的快照）：先把它当成一首的队列
        if (q.isEmpty()) o.optJSONObject("track")?.let { q = listOf(trackOf(s, it, item ?: "i0")); items = listOf(item ?: "i0"); index = 0 }
        val playing = o.optBoolean("playing", cur.state.playing)
        val st = PlayState(queue = q, index = index.takeIf { it in q.indices } ?: -1, playing = playing, loading = o.optBoolean("loading", false),
            mode = PlayerSnapshot.modeOf(o.optString("mode")) ?: cur.state.mode, want = playing)
        val dur = o.optLong("duration", st.current?.durationMs ?: 0L)
        val vol = o.optDouble("volume", Double.NaN).takeIf { !it.isNaN() }?.toFloat()?.coerceIn(0f, 1f) ?: cur.volume
        // positionKnown:false = 设备这次没给出可靠进度（#143）：不显示、不推算；不写时沿用上次
        val known = if (o.has("positionKnown")) o.optBoolean("positionKnown", true) else cur.posKnown
        return cur.with(state = st, items = items, position = o.optLong("position", cur.posNow()), posAt = System.currentTimeMillis(), duration = dur, volume = vol, posKnown = known)
    }

    /** 远端曲目只用来显示：带引用的尽量换成本机能认的曲目（歌词、喜欢能用），否则只留显示信息 */
    private fun trackOf(s: JsSource, o: JSONObject, item: String): Track {
        // 投放（#143）：插件用 nk.lan.serve 开出去的地址指回本机那首歌，歌词、喜欢照常能用
        o.optString("served").takeIf { it.isNotEmpty() }?.let { u -> LanCast.servedTrack(s.id, u)?.let { return it } }
        val ref = o.optJSONObject("ref") ?: o.takeIf { it.has("kind") }
        ref?.let { r -> runCatching { TrackRefs.lazyTrack(s, r) }.getOrNull()?.let { return it } }
        val m = ref ?: o
        val id = o.optString("id").takeIf { it.startsWith("@") } ?: "remote:$item"
        return Track(id, m.optString("title"), m.optString("artist").ifEmpty { "未知艺人" }, m.optString("album"), m.optLong("duration"),
            m.optString("cover").takeIf { it.startsWith("https://") || it.startsWith("http://") })
    }

    // ---------- 用户这一侧 ----------
    /** 选当前会话：null = 本机。通知双方插件（可选导出 onSessionTarget） */
    fun select(key: String?) {
        val (old, new) = synchronized(this) {
            val o = active.value; target = key?.takeIf { k -> sessions.value.any { it.key == k } }; refresh(); o to active.value
        }
        if (old?.key == new?.key) return
        replacing?.cancel()
        old?.let { hook(it, "onSessionTarget", JSONObject().put("session", it.sid).put("selected", false)) }
        new?.let { hook(it, "onSessionTarget", JSONObject().put("session", it.sid).put("selected", true)) }
    }
    private fun hook(a: Session, fn: String, payload: JSONObject) {
        scope.launch { runCatching { src(a.pid)?.takeIf { it.isRunning && it.has(fn) }?.call(fn, payload) } }
    }

    /** 把命令转给发布这个会话的插件；断开时不发（也不落到本机），只提示 */
    private var replacing: Job? = null

    fun replace(a: Session, tracks: List<Track>, start: Int, shuffle: Boolean) {
        replacing?.cancel()
        replacing = scope.launch {
            val queue = if (shuffle) tracks.shuffled() else tracks
            val index = if (shuffle) 0 else start.coerceIn(0, queue.lastIndex)
            val paged = "replacePage" in a.ops && queue.size > REMOTE_PAGE
            for (cmd in remotePages(queue, index, shuffle, paged)) {
                val target = active.value?.takeIf { it.key == a.key } ?: break
                if (!isActive || !target.connected) {
                    if (isActive) notice.value = tr("设备已断开，这次操作没有发出") + "：${a.name}"
                    break
                }
                if (!deliver(target, cmd)) break
            }
        }
    }

    fun send(a: Session, c: JSONObject) {
        val op = c.optString("op")
        if (!a.connected && op != "action") { notice.value = tr("设备已断开，这次操作没有发出") + "：${a.name}"; return }
        if (op != "action" && op !in a.ops) { notice.value = tr("这台设备不支持这个操作") + "：${a.name}"; return }
        if (op == "volume") synchronized(this) {
            sessions.value = sessions.value.map { if (it.key == a.key) it.with(volume = c.optDouble("volume").toFloat()) else it }
            refresh()
        }
        if (op == "seek") synchronized(this) {
            // 先在本机把进度挪过去，不用等对方回快照
            sessions.value = sessions.value.map { if (it.key == a.key) it.with(position = c.optLong("position"), posAt = System.currentTimeMillis()) else it }
            refresh()
        }
        if (op == "volume") sendVolume(a, c) else scope.launch { deliver(a, c) }
    }

    /** 每台设备的音量命令排一条队：连按快捷键、连着滚滚轮时几条命令挨得很近，各发各的会乱序，设备最后停在旧的音量上 */
    private class VolumeLane { val lock = Mutex(); var newest = 0 }
    private val lanes = HashMap<String, VolumeLane>()

    /** 前一条还没送到时，中间的几条跳过，只送最新的 */
    private fun sendVolume(a: Session, c: JSONObject) {
        val (lane, n) = synchronized(this) { lanes.getOrPut(a.key) { VolumeLane() }.let { it to ++it.newest } }
        scope.launch { lane.lock.withLock { if (synchronized(this@Remote) { lane.newest } == n) deliver(a, c) } }
    }

    private suspend fun deliver(a: Session, c: JSONObject): Boolean {
        if (c.optString("op") !in a.ops && c.optString("op") != "action") {
            notice.value = tr("这台设备不支持这个操作") + "：${a.name}"
            return false
        }
        val p = src(a.pid)
        val r = if (p == null || !p.start() || !p.has("onRemoteCommand")) null
            else withTimeoutOrNull(CMD_TIMEOUT_MS) {
                runCatching { p.call("onRemoteCommand", c.put("session", a.sid)) }.getOrElse { JSONObject().put("ok", false).put("message", it.message) }
            }
        val o = r as? JSONObject
        when {
            r == null -> notice.value = tr("设备没有回应") + "：${a.name}"
            o?.optBoolean("ok", true) == false -> notice.value = o.optString("message").ifEmpty { tr("设备没有执行这个操作") + "：${a.name}" }
        }
        o?.optJSONObject("snapshot")?.let { snap -> p?.let { runCatching { update(it, a.sid, JSONObject().put("snapshot", snap)) } } }
        return r != null && o?.optBoolean("ok", true) != false
    }

    fun json(a: Session) = JSONObject().put("session", a.sid).put("name", a.name).put("connected", a.connected)
    fun targetJson(pid: String): JSONObject = active.value?.let { if (it.pid == pid) json(it).put("kind", "remote") else JSONObject().put("kind", "other") }
        ?: JSONObject().put("kind", "local")
    fun reset() = synchronized(this) { sessions.value = emptyList(); target = null; refresh() }
}

/** 一个随时能读、能订阅的「二选一」状态：值直接读源头，订阅时合并两路 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class Pick<T>(private val get: () -> T, private val flow: Flow<T>) : StateFlow<T> {
    override val value: T get() = get()
    override val replayCache: List<T> get() = listOf(value)
    override suspend fun collect(collector: FlowCollector<T>): Nothing { flow.distinctUntilChanged().collect(collector); awaitCancellation() }
}

/** 界面和系统媒体控件读的「当前会话」：选了远端就是远端，否则是本机 */
object Now {
    val state: StateFlow<PlayState> = Pick({ Remote.active.value?.state ?: Engine.state.value }, combine(Engine.state, Remote.active) { e, r -> r?.state ?: e })
    val position: StateFlow<Long> = Pick({ Remote.active.value?.posNow() ?: Engine.position.value },
        combine(Engine.position, Remote.pos, Remote.active) { e, r, a -> if (a != null) r else e })
    val remote: Boolean get() = Remote.active.value != null
    /** 进度可不可信：远端设备报不出可靠进度时为 false，界面显示 --:--、歌词不高亮（#143） */
    val posKnown: StateFlow<Boolean> = Pick({ Remote.active.value?.posKnown ?: true }, Remote.active.map { it?.posKnown ?: true })
    val isPlaying: Boolean get() = Remote.active.value?.state?.playing ?: Engine.isPlaying
}

/**
 * 界面、系统媒体控件、快捷键、托盘发的播放命令：当前会话是本机就交给 [Engine]，是远端就转成 player.execute 同样格式的命令发给插件。
 * 插件在播放设备上执行收到的命令时调 nk.player.execute，走的是本机入口，不会再被转走。
 */
object Ctl {
    private fun cur() = Remote.active.value
    private inline fun route(local: () -> Unit, cmd: (Remote.Session) -> JSONObject?) {
        val a = cur() ?: return local()
        cmd(a)?.let { Remote.send(a, it) } ?: run { Remote.notice.value = tr("正在控制别的设备，切回本机后再用这个功能") + "：${a.name}" }
    }
    private fun op(name: String) = JSONObject().put("op", name)
    private fun enc(t: Track): JSONObject = TrackRefs.refOf(t) ?: PluginBridge.trackJson(t)

    fun toggle() = route({ Engine.toggle() }) { op("toggle") }
    fun pause() = route({ Engine.pause() }) { op("pause") }
    fun next() = route({ Engine.next() }) { op("next") }
    fun prev() = route({ Engine.prev() }) { op("prev") }
    fun seek(ms: Long) = route({ Engine.seek(ms) }) { op("seek").put("position", ms.coerceAtLeast(0)) }
    fun playAt(i: Int) = route({ Engine.playAt(i) }) { a -> a.items.getOrNull(i)?.let { op("playItem").put("item", it) } }
    fun setMode(m: Mode) = route({ Engine.setMode(m) }) { op("mode").put("mode", PlayerSnapshot.modeName(m)) }
    fun cycleMode() = setMode(nextMode(Now.state.value.mode, cur() == null && Heartbeat.available(Now.state.value.current)))
    fun removeAt(i: Int) = route({ Engine.removeAt(i) }) { a -> a.items.getOrNull(i)?.let { op("remove").put("item", it) } }
    /** 把队列里第 [from] 首挪到第 [to] 首的位置；[queue] 是界面上看到的那份。没挪成返回 false */
    fun moveAt(queue: List<Track>, from: Int, to: Int): Boolean {
        val a = cur() ?: return Engine.moveInQueue(queue, from, to)
        val item = a.items.getOrNull(from) ?: return false
        Remote.send(a, op("move").put("item", item).put("to", to))
        return true
    }
    fun enqueue(t: Track) = route({ Engine.enqueue(t) }) { op("add").put("tracks", JSONArray().put(enc(t))).put("after", "end") }
    /** 整张歌单 / 专辑加到队列末尾 */
    fun enqueueAll(l: List<Track>) = route({ Engine.enqueueAll(l) }) { op("add").put("tracks", JSONArray(l.map { enc(it) })).put("after", "end") }
    fun enqueueNext(t: Track) = route({ Engine.enqueueNext(t) }) { op("add").put("tracks", JSONArray().put(enc(t))).put("after", "current") }
    fun clearUpcoming() = route({ Engine.clearUpcoming() }) { op("clearUpcoming") }
    /** 整队替换；src 不给时按当前页面猜来源，记进「历史播放」（#106，远程控制时不记） */
    fun playList(list: List<Track>, start: Int, shuffle: Boolean = false, src: QueueSrc? = null) {
        if (list.isEmpty()) return
        cur()?.let { Remote.replace(it, list, start, shuffle); return }
        QueueSlots.claim()
        val prev = Engine.state.value.index
        Engine.playList(list, start, shuffle)
        // 换的是插件开的那份队列：不记进历史播放，自己的来源也不动
        if (!QueueSlots.own) return
        val st = Engine.state.value
        QueueHistory.record(src ?: QueueSrc.fromPage(QueueHistory.nav?.stack?.lastOrNull()), st.queue, st.index, prev, gen = st.queueGen)
    }
    /** 点了队列里的第 [i] 首：正在放的就是它时暂停 / 继续，不从头放 */
    fun tapAt(i: Int) { val s = Now.state.value; if (i == s.index && s.current != null) toggle() else playAt(i) }
    /** 点了列表里的一首：正在放的就是它时暂停 / 继续，队列不换；别的歌照常整队替换 */
    fun tapList(list: List<Track>, i: Int, src: QueueSrc? = null) {
        val cur = Now.state.value.current
        if (cur != null && list.getOrNull(i)?.id == cur.id) toggle() else playList(list, i, src = src)
    }
    fun startFm(onError: (String) -> Unit = {}) = route({ Engine.startFm(onError) }) { null }
    fun fmTrash() = route({ Engine.fmTrash() }) { null }
    /** 换了电台模式：当前这首接着放，后面排着的换成新模式的歌（控制别的设备时那边自己的 FM 不动） */
    fun fmRefill() { if (cur() == null) Engine.fmRefill() }
}
