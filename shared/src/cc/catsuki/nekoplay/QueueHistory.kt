package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 队列从哪来（#106）：歌单、专辑、歌手、日推、搜索……
 * kind + sub + id 决定是不是「同一个来源」；[page] 是点「来源」时要回到的页面（没有就不能跳）。
 */
data class QueueSrc(val kind: String, val id: String, val name: String, val cover: String? = null, val sub: String = "") {
    val key get() = "$kind:$sub:$id"
    /** 「歌单：我喜欢的音乐」这样的显示名 */
    fun label(): String = when {
        kind == "d" && sub in PLAYLIST_KINDS -> "歌单：$name"
        kind == "album" -> "专辑：$name"; kind == "artist" -> "歌手：$name"; kind == "search" -> "搜索：$name"
        else -> name
    }
    fun page(): Page? = when (kind) {
        "d" -> Page.Detail(sub, id, name, cover); "album" -> Page.Album(id, name, cover); "artist" -> Page.Artist(id, name)
        "search" -> Page.Search; "style" -> Page.DailyStyle; "local" -> Page.Local; "dav" -> Page.Dav; "dl" -> Page.DlList
        "stats" -> Page.Stats; "history" -> Page.History; "plugin" -> Page.PluginPage(id, sub)
        else -> null
    }
    /** 给插件看的样子（nk.player 快照里的 queueSource）：kind 用完整的词，label 是界面上显示的名字 */
    fun pluginJson(): JSONObject = JSONObject().put("kind", if (kind == "d") (if (sub == "daily") "daily" else "playlist") else kind)
        .put("id", id).put("name", name).put("label", label()).put("cover", cover ?: JSONObject.NULL)
        .apply { if (kind == "d" && sub != "daily") put("listKind", sub); if (kind == "plugin") put("route", sub) }
    fun toJson() = JSONObject().put("k", kind).put("i", id).put("n", name).put("c", cover ?: "").put("s", sub)
    companion object {
        private val PLAYLIST_KINDS = setOf("pl", "liked", "lpl", "llike")
        fun fromJson(o: JSONObject) = QueueSrc(o.optString("k"), o.optString("i"), o.optString("n"), o.optString("c").ifEmpty { null }, o.optString("s"))
        val HOME = QueueSrc("home", "", "首页")
        val DAILY = QueueSrc("d", "", "每日推荐", sub = "daily")
        /** 按当前打开的页面猜队列来源；页面上直接点播放时用 */
        fun fromPage(p: Page?, searchQuery: String = ""): QueueSrc = when (p) {
            null -> HOME
            is Page.Detail -> if (p.kind == "daily") DAILY else QueueSrc("d", p.id, p.title, p.cover, p.kind)
            is Page.Album -> QueueSrc("album", p.id, p.name, p.cover)
            is Page.Artist -> QueueSrc("artist", p.id, p.name)
            Page.Search -> QueueSrc("search", searchQuery, searchQuery)
            Page.DailyStyle -> QueueSrc("style", "", "风格推荐")
            Page.Local -> QueueSrc("local", "", "本地音乐"); Page.Dav -> QueueSrc("dav", "", "WebDAV")
            Page.DlList -> QueueSrc("dl", "", "下载"); Page.Stats -> QueueSrc("stats", "", "听歌统计"); Page.History -> QueueSrc("history", "", "最近播放")
            is Page.PluginPage -> QueueSrc("plugin", p.id, Plugins.get(p.id)?.name ?: p.id, sub = p.route)
            else -> QueueSrc("other", "", "播放列表")
        }
    }
}

/** 一条历史队列：来源、整张列表、上次播到第几首 */
data class QueueEntry(val src: QueueSrc, val tracks: List<Track>, val index: Int, val at: Long)

/**
 * 历史播放（#106）：每次整队替换时记一条，最多 [MAX] 条，同一来源只留最新一条；
 * 换走之前把旧队列播到第几首也记下来，恢复时从那首开始。远程控制别的设备时不记。
 */
object QueueHistory {
    const val MAX = 20
    /** 每条最多存多少首，防止几千首的歌单把文件撑太大 */
    const val MAX_TRACKS = 1000

    val entries = MutableStateFlow<List<QueueEntry>>(emptyList())
    /** 当前队列的来源 */
    val current = MutableStateFlow<QueueSrc?>(null)
    /**
     * [current] 对应的是哪一次整队替换（[PlayState.queueGen]）。识曲、插件这类不经过 [Ctl.playList] 换的队列
     * 不记历史，代号也对不上，这时不能把它们的歌同步进最前面那条，也不能再显示旧的来源。
     */
    @Volatile private var gen = 0
    /** 播放器现在放的是不是 [current] 那张列表 */
    fun owns(st: PlayState) = current.value != null && st.queueGen == gen

    /** 主界面的导航（Root 里设），用来按当前页面猜队列来源 */
    @Volatile var nav: Nav? = null

    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file by lazy { File(Plat.impl.filesDir, "queue_history.json") }
    private var loaded = false

    @Synchronized fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            current.value = o.optJSONObject("cur")?.let { QueueSrc.fromJson(it) }
            entries.value = o.optJSONArray("list")?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map { e ->
                    val ts = e.optJSONArray("t")?.let { t -> (0 until t.length()).map { Track.fromJson(t.getJSONObject(it)) } } ?: emptyList()
                    QueueEntry(QueueSrc.fromJson(e.getJSONObject("s")), ts, e.optInt("i"), e.optLong("at"))
                }
            } ?: emptyList()
        }
    }

    /**
     * 整队替换时调用：先把旧队列现在播到哪首写回它那条，再把新队列放到最前面。
     * 返回更新后的列表（测试用）。
     */
    @Synchronized fun record(src: QueueSrc, q: List<Track>, index: Int, prevIndex: Int = -1, now: Long = System.currentTimeMillis(),
               gen: Int = Engine.state.value.queueGen): List<QueueEntry> {
        ensureLoaded()
        if (q.isEmpty()) return entries.value
        val prev = current.value
        var list = entries.value
        if (prev != null && prevIndex >= 0) list = list.map { if (it.src.key == prev.key) it.copy(index = prevIndex) else it }
        val e = QueueEntry(src, q.take(MAX_TRACKS), index.coerceIn(0, minOf(q.size, MAX_TRACKS) - 1), now)
        list = (listOf(e) + list.filter { it.src.key != src.key }).take(MAX)
        entries.value = list
        current.value = src
        this.gen = gen
        save()
        return list
    }

    private var syncing = false
    private var pendingWrite = 0L
    /** 跟着播放同步当前那条（播到第几首、队列里加删的歌），停 3 秒后才落盘 */
    fun startSync() {
        if (syncing) return
        syncing = true
        ensureLoaded()
        io.launch { watch(Engine.state) { save() } }
    }

    internal suspend fun watch(states: Flow<PlayState>, persist: () -> Unit) {
        states.filter { sync(it) }.collectLatest { delay(3000); persist() }
    }

    @Synchronized internal fun flushSync() {
        if (!loaded) return
        sync(Engine.state.value)
        if (pendingWrite != 0L) save(immediate = true)
    }

    @Synchronized internal fun migrateLocalIds(ids: LocalIds) {
        ensureLoaded()
        val next = entries.value.map { it.copy(tracks = it.tracks.map(ids::track)) }
        if (next != entries.value) { entries.value = next; save(immediate = true) }
    }

    /**
     * 把播放器的队列写回最前面那条；只认同一次整队替换里的加删和换歌。
     * 换新列表时播放器的新队列可能比 [record] 先到这里，那时代号还对不上，不会把新歌写进上一张列表。
     */
    @Synchronized internal fun sync(st: PlayState): Boolean {
        val cur = current.value ?: return false
        if (!owns(st) || st.fm || st.mode == Mode.HEARTBEAT || st.queue.isEmpty()) return false
        val list = entries.value
        val head = list.firstOrNull()?.takeIf { it.src.key == cur.key } ?: return false
        val q = st.queue.take(MAX_TRACKS)
        if (head.index == st.index.coerceIn(0, q.lastIndex) && head.tracks == q) return false
        pendingWrite = nextWriteVersion()
        entries.value = listOf(head.copy(tracks = q, index = st.index.coerceIn(0, q.lastIndex))) + list.drop(1)
        return true
    }

    @Synchronized fun remove(key: String) {
        ensureLoaded()
        entries.value = entries.value.filter { it.src.key != key }
        if (current.value?.key == key) current.value = null
        save()
    }

    @Synchronized fun clear() { entries.value = emptyList(); current.value = null; save() }

    @Synchronized private fun save(immediate: Boolean = false) {
        val o = JSONObject().put("cur", current.value?.toJson())
            .put("list", JSONArray(entries.value.map { e -> JSONObject().put("s", e.src.toJson()).put("i", e.index).put("at", e.at).put("t", JSONArray(e.tracks.map { it.toJson() })) }))
        val v = nextWriteVersion()
        pendingWrite = v
        val write = {
            runCatching {
                if (file.writeTextAtomicIfNewer(v, o.toString())) synchronized(this) {
                    if (pendingWrite == v) pendingWrite = 0L
                }
            }.logFailure("QueueHistory.save")
        }
        if (immediate) write() else io.launch { write() }
    }
}
