package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 心动模式（播放模式的第四种）：以正在放的这首为起点，音源从它的「我喜欢」里挑歌，夹着相似推荐，换掉当前队列。
 * 快放完时以最后一首为起点再要一批接在后面。
 * 切回别的模式时恢复进入前的列表（当前这首在原列表里就停在它上面）；直接播了别的列表就不再恢复。
 * 只有当前这首的音源实现了 heartbeat，并且找得到这个音源的「我喜欢」歌单时才能开。
 */
object Heartbeat {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    /** 推荐进来的歌（队列里标「荐」） */
    val recommended = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    /** 进入前的列表；直接播了别的列表时作废 */
    private var saved: List<Track>? = null

    /** 这首歌所在音源的「我喜欢」歌单 id；音源不支持心动模式或没登录时为 null */
    fun likedFor(t: Track?): String? {
        if (t == null || Plugins.ofOrNull(t.id)?.has("heartbeat") != true) return null
        val pid = Plugins.pidOf(t.id)
        return Store.playlists.value.firstOrNull { it.liked && Plugins.pidOf(it.id) == pid }?.id
    }
    fun available(t: Track?) = likedFor(t) != null

    /** Engine.setMode(HEARTBEAT) 改完模式后调用 */
    internal fun start() {
        val s = Engine.state.value
        val cur = s.current ?: return
        val pl = likedFor(cur) ?: return
        job?.cancel()
        saved = s.queue
        job = scope.launch {
            val r = try { SourceApi.heartbeatWithRec(cur.id, pl) } catch (e: Exception) { null }
            val first = r?.first
            val now = Engine.state.value
            if (now.mode != Mode.HEARTBEAT) return@launch
            if (first.isNullOrEmpty()) { Engine.error.value = tr("心动模式没开成，换回列表循环"); Engine.setMode(Mode.LOOP_ALL); return@launch }
            // 等结果期间切了歌：以切到的那首为第一首
            val head = now.current ?: cur
            recommended.value = r.second
            Engine.replaceQueue((listOf(head) + first).distinctBy { it.id }, 0)
            Engine.state.collect { st ->
                if (st.mode != Mode.HEARTBEAT) { job?.cancel(); return@collect }
                if (st.index + 2 < st.queue.size) return@collect
                val last = st.queue.lastOrNull() ?: return@collect
                val (more, rec) = runCatching { SourceApi.heartbeatWithRec(last.id, pl) }.getOrNull() ?: (emptyList<Track>() to emptySet())
                val q = Engine.state.value
                if (q.mode != Mode.HEARTBEAT) return@collect
                val have = q.queue.mapTo(HashSet()) { it.id }
                val add = more.filter { it.id !in have }
                if (add.isNotEmpty()) { recommended.value = recommended.value + rec; Engine.replaceQueue(q.queue + add, q.index) }
            }
        }
    }

    /** 从心动模式切到别的模式：恢复进入前的列表 */
    internal fun stop(restore: Boolean) {
        job?.cancel(); job = null; recommended.value = emptySet()
        val back = saved; saved = null
        if (!restore || back.isNullOrEmpty()) return
        val s = Engine.state.value
        val i = s.current?.let { c -> back.indexOfFirst { it.id == c.id } } ?: -1
        if (i >= 0) Engine.replaceQueue(back, i)
    }
}

/** 播放模式的名字（提示、菜单共用） */
fun Mode.label(): String = when (this) {
    Mode.LOOP_ALL -> "列表循环"; Mode.LOOP_ONE -> "单曲循环"; Mode.SHUFFLE -> "随机播放"; Mode.HEARTBEAT -> "心动模式"
}

/** 播放模式的图标（底栏、播放页共用，皮肤没换图标时用） */
fun Mode.icon(): String = when (this) {
    Mode.LOOP_ALL -> NIcons.modeSeq; Mode.LOOP_ONE -> NIcons.modeOne; Mode.SHUFFLE -> NIcons.modeShuffle; Mode.HEARTBEAT -> NIcons.modeHeart
}

/** 下一个播放模式：列表循环 → 单曲循环 → 随机播放 → 心动模式；当前这首开不了心动模式（或在控制别的设备）就跳过 */
fun nextMode(cur: Mode, heartbeatOk: Boolean): Mode {
    var m = cur
    do { m = Mode.entries[(m.ordinal + 1) % Mode.entries.size] } while (m == Mode.HEARTBEAT && !heartbeatOk)
    return m
}
