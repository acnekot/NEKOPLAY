package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 一份没在用的播放队列：歌、放到第几首、进度和模式。
 * [playing] 是「它自己还在往下走」：没有声音，进度按时间算，到头进下一首（和朋友同步的列表靠它，切回来接得上）。
 */
data class ParkedQueue(
    val tracks: List<Track> = emptyList(), val index: Int = -1, val position: Long = 0L, val at: Long = 0L,
    val playing: Boolean = false, val mode: Mode = Mode.LOOP_ALL, val fm: Boolean = false, val gen: Int = 0,
) {
    val current: Track? get() = tracks.getOrNull(index)
    fun posAt(now: Long): Long = if (playing) position + (now - at).coerceAtLeast(0L) else position
    fun state(): PlayState = PlayState(tracks, index, playing, mode = mode, fm = fm, queueGen = gen)

    /** 走到 [now] 时的样子：放完的歌跳过去。不知道时长的歌停在那首，不往下猜 */
    fun advanced(now: Long, shuffle: (Int, Int) -> Int = { size, i -> (i + 1 + kotlin.random.Random.nextInt(size - 1)) % size }): ParkedQueue {
        if (!playing || current == null) return copy(at = now)
        var i = index
        var pos = posAt(now)
        var left = MAX_HOPS
        while (left-- > 0) {
            val dur = tracks[i].durationMs
            if (dur <= 0 || pos < dur) break
            pos -= dur
            if (mode != Mode.LOOP_ONE && tracks.size > 1) i = if (mode == Mode.SHUFFLE) shuffle(tracks.size, i) else (i + 1) % tracks.size
        }
        return copy(index = i, position = pos, at = now)
    }

    /** 跳到第 [i] 首的 [pos] 处 */
    fun jump(i: Int, pos: Long, now: Long, play: Boolean = playing) = copy(index = i, position = pos.coerceAtLeast(0L), at = now, playing = play)

    /** 换掉列表，正在放的那首在新列表的 [i] 处 */
    fun edit(q: List<Track>, i: Int) = copy(tracks = q, index = i)

    private companion object { const val MAX_HOPS = 10_000 }
}

/**
 * 几份播放队列并排放着：自己的那份（[OWN]）和插件开的（键是「插件 id/队列 id」）。
 * 播放器里只有一份（[Slots.active]），别的停在 [Slots.parked]；切换时把现在这份存好，换上另一份。
 * 本体不关心插件的队列是干什么的：插件的命令带着队列 id，那份没在用时只改停着的数据，不碰正在放的声音。
 * 改动都在主线程做。
 */
object QueueSlots {
    const val OWN = ""

    /**
     * [locked]：里面放什么由插件定，用户不能改；用户点了别的歌就回到自己的队列。[seeded]：开的时候是照着自己的队列来的。
     * [apart]：里面照样能改、能切，但在别处点了一张列表时回到自己的队列，不把这份整个换掉。
     * [stepped]：放完、放不了时停住，下一首什么时候放由插件定
     */
    data class Info(val locked: Boolean, val seeded: Boolean, val status: Status? = null, val apart: Boolean = false, val stepped: Boolean = false)

    /**
     * 插件报的状态：[tone] 是灯的颜色（ok 绿、busy 黄、bad 红），[text] 是灯旁边的短字。
     * [live]：这份队列要一直和别处保持同步，应用在后台时也别断（[SyncHold]）
     */
    data class Status(val tone: String, val text: String, val live: Boolean) {
        companion object { val TONES = setOf("ok", "busy", "bad") }
    }
    data class Slots(val active: String = OWN, val parked: Map<String, ParkedQueue> = emptyMap(), val info: Map<String, Info> = emptyMap()) {
        fun has(key: String) = key == active || key in parked
        fun locked(key: String) = info[key]?.locked == true
        fun apart(key: String) = locked(key) || info[key]?.apart == true
    }

    val state = MutableStateFlow(Slots())
    val active: String get() = state.value.active
    val own: Boolean get() = active == OWN
    /** 正用着的这份，下一首由插件定 */
    val stepped: Boolean get() = state.value.let { it.info[it.active]?.stepped == true }
    /** [stepped] 的队列里这首自己放完了，停在末尾等插件（和用户按暂停分开） */
    @kotlin.concurrent.Volatile internal var ended = false
    /** [stepped] 的队列里这首放到一半出错停了（和用户按暂停分开） */
    @kotlin.concurrent.Volatile internal var failed = false
    fun keyOf(pid: String, id: String) = "$pid/$id"

    private const val GEN_STEP = 1_000_000
    private var gens = 0
    /** 插件队列的代号和自己的（从 0 往上数）错开：历史播放靠代号认自己的队列 */
    private fun newGen(): Int = Int.MIN_VALUE + (++gens % 1_000) * GEN_STEP

    private var inside = false
    /** 插件在改它自己的队列：里面换歌不算「用户点了别的歌」 */
    internal fun <T> inside(block: () -> T): T { val was = inside; inside = true; try { return block() } finally { inside = was } }

    private fun now() = System.currentTimeMillis()

    /** 停着的那份走到现在的样子；没有这份时是 null */
    fun parked(key: String): ParkedQueue? = synchronized(this) {
        val s = state.value
        val q = s.parked[key] ?: return null
        val moved = q.advanced(now())
        if (moved.index != q.index) state.value = s.copy(parked = s.parked + (key to moved))
        moved
    }

    internal fun edit(key: String, f: (ParkedQueue) -> ParkedQueue): Boolean = synchronized(this) {
        val q = parked(key) ?: return false
        val s = state.value
        state.value = s.copy(parked = s.parked + (key to f(q)))
        true
    }

    /** 开一份插件队列并停着（空的）；已经开着就只改 [locked]、[apart]、[stepped] */
    internal fun open(key: String, locked: Boolean, apart: Boolean = false, stepped: Boolean = false) = synchronized(this) {
        val s = state.value
        val info = s.info + (key to (s.info[key] ?: Info(locked, seeded = false)).copy(locked = locked, apart = apart, stepped = stepped))
        state.value = if (s.has(key)) s.copy(info = info) else s.copy(info = info, parked = s.parked + (key to ParkedQueue(gen = newGen())))
    }

    /** 换掉这份的状态；没开着时返回 false */
    internal fun status(key: String, st: Status?): Boolean = synchronized(this) {
        val s = state.value
        val i = s.info[key] ?: return false
        if (i.status != st) state.value = s.copy(info = s.info + (key to i.copy(status = st)))
        true
    }

    /** 照着现在放的开一份，马上用它：声音不断，自己的那份原样存好 */
    internal fun openFromCurrent(key: String, locked: Boolean, apart: Boolean = false, stepped: Boolean = false) {
        open(key, locked, apart, stepped)
        if (active == key || Engine.state.value.current == null) return
        settle()
        val from = active
        val before = capture(playing = false)
        val st = Engine.state.value
        val gen = parked(key)?.gen ?: newGen()
        synchronized(this) {
            val s = state.value
            state.value = s.copy(active = key, parked = s.parked - key + (from to before), info = s.info + (key to s.info.getValue(key).copy(seeded = from == OWN)))
        }
        Engine.state.value = st.copy(queueGen = gen, fm = false)
        if (stepped) Engine.editQueue(st.queue, st.index) // 已经排好的下一首撤掉，不然会自己接上
    }

    /** 换成 [key] 那份：停着时还在走的（或者 [play] 为 true）接着出声，停着的只换上来。[index] 从第几首开始 */
    fun use(key: String, play: Boolean = false, index: Int = -1) {
        if (key == active) { if (index >= 0) Engine.playAt(index); return }
        val to = parked(key) ?: return
        settle()
        val from = active
        val st = Engine.state.value
        val before = capture(playing = from != OWN && st.want && (st.playing || st.loading))
        synchronized(this) { val s = state.value; state.value = s.copy(active = key, parked = s.parked - key + (from to before)) }
        val target = if (index in to.tracks.indices) to.jump(index, 0L, now()) else to
        Engine.adopt(target, play || index >= 0 || to.playing)
    }

    /** 关掉一份插件队列。正用着时回到自己的：这首在自己的列表里（照着开的那种）就接着放，不在就停在上次的位置 */
    fun close(key: String) {
        val s = state.value
        if (key == OWN || !s.has(key)) return
        if (s.active == key) {
            val mine = s.parked[OWN] ?: ParkedQueue()
            settle()
            val i = if (s.info[key]?.seeded == true) mine.tracks.indexOfFirst { it.id == Engine.state.value.current?.id } else -1
            synchronized(this) { state.value = state.value.let { it.copy(active = OWN, parked = it.parked - OWN) } }
            if (i >= 0) Engine.swapQueue(mine.edit(mine.tracks, i)) else Engine.adopt(mine, play = false)
        }
        synchronized(this) { state.value = state.value.let { it.copy(parked = it.parked - key, info = it.info - key) } }
    }

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** 插件停了：它开的队列一起关 */
    internal fun dropPlugin(pid: String) {
        if (state.value.info.keys.none { it.startsWith("$pid/") }) return
        main.launch { state.value.info.keys.filter { it.startsWith("$pid/") }.forEach(::close) }
    }

    /** 用户点了别的歌：正用着锁住的队列时先回到自己的（接下来整队会被换掉，不用加载原来那首） */
    internal fun claim(always: Boolean = false) {
        val s = state.value
        if (inside || s.active == OWN || !(always || s.apart(s.active))) return
        val st = Engine.state.value
        val mine = s.parked[OWN] ?: ParkedQueue()
        val before = capture(playing = st.want && (st.playing || st.loading))
        synchronized(this) { state.value = s.copy(active = OWN, parked = s.parked - OWN + (s.active to before)) }
        Engine.state.value = st.copy(queue = mine.tracks, index = mine.index, mode = mine.mode, fm = mine.fm, queueGen = mine.gen)
    }

    /** 正用着锁住的队列时，「下一首播放」「加到队列」加进自己的那份。返回 false 表示不归这里管 */
    internal fun addToOwn(f: (PlayState) -> PlayState): Boolean {
        val s = state.value
        if (inside || s.active == OWN || !s.locked(s.active)) return false
        edit(OWN) { q -> f(q.state()).let { n -> q.edit(n.queue, n.index) } }
        parked(OWN)?.let { Store.saveQueue(it.tracks, it.index, it.position) }
        return true
    }

    internal fun migrateLocalIds(ids: LocalIds) = synchronized(this) {
        val s = state.value
        if (s.parked.isNotEmpty()) state.value = s.copy(parked = s.parked.mapValues { (_, q) -> q.copy(tracks = q.tracks.map(ids::track)) })
    }

    /** 离开现在这份之前：心动模式换进来的歌先还原，自己的那份落盘（下次启动恢复的是它） */
    private fun settle() {
        if (Engine.state.value.mode == Mode.HEARTBEAT) Engine.setMode(Mode.LOOP_ALL)
        if (own) Engine.savePosition()
    }

    private fun capture(playing: Boolean): ParkedQueue = Engine.state.value.let {
        ParkedQueue(it.queue, it.index, Engine.livePosition() ?: Engine.position.value, now(), playing, it.mode, it.fm, it.queueGen)
    }

    /** 测试用 */
    internal fun reset() { state.value = Slots(); ended = false; failed = false }
}
