package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 单条播放历史记录（按本地日期分天归档，无条数上限） */
data class RecentEntry(
    val track: Track,
    val playedAt: Long = 0L,
    val day: String = "",
    /** 在哪台设备上听的；只有账号记录有，不存盘 */
    val device: String = "",
) {
    fun toJson(): JSONObject = track.toJson().apply {
        if (playedAt > 0L) put("at", playedAt)
        if (day.isNotEmpty()) put("day", day)
    }
    companion object {
        fun fromJson(o: JSONObject): RecentEntry {
            val t = Track.fromJson(o)
            val at = o.optLong("at", 0L)
            val d = o.optString("day").ifEmpty { if (at > 0L) Store.dayKey(at) else "" }
            return RecentEntry(t, at, d)
        }
    }
}

/** 按天分组后的历史记录区块（供 UI 懒加载渲染与按天播放） */
data class RecentDayGroup(
    val day: String,
    val entries: List<RecentEntry>,
    val startIndex: Int,
)

/** 列表数据：先读本地缓存立即显示，再联网刷新。 */
object Store {
    private lateinit var dir: File
    private lateinit var prefs: KV
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveRecentsJob: Job? = null

    val profile = MutableStateFlow<Profile?>(null)
    val playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val daily = MutableStateFlow<List<Track>>(emptyList())
    val likedIds = MutableStateFlow<Set<String>>(emptySet())
    private val likedBySource = LinkedHashMap<String, Set<String>>()
    val recentEntries = MutableStateFlow<List<RecentEntry>>(emptyList())
    val recents = MutableStateFlow<List<Track>>(emptyList())
    val loading = MutableStateFlow(false)
    /** 歌单内容变了（加歌 / 删歌）就 +1，详情页据此重新读取 */
    val plVersion = MutableStateFlow(0)
    /** 今天是否已签到（按本地日期记） */
    val signedToday = MutableStateFlow(false)
    private fun today() = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA).format(java.util.Date())
    private fun dayFmt() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    private fun timeFmt() = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
    fun dayKey(ms: Long): String = if (ms <= 0L) "" else dayFmt().format(java.util.Date(ms))
    fun timeLabel(ms: Long): String? = if (ms <= 0L) null else timeFmt().format(java.util.Date(ms))
    fun dayLabel(day: String, nowMs: Long = System.currentTimeMillis()): String {
        if (day.isEmpty()) return tr("更早记录")
        if (day == dayKey(nowMs)) return "${tr("今天")} · $day"
        val yest = java.util.Calendar.getInstance().apply { timeInMillis = nowMs; add(java.util.Calendar.DAY_OF_YEAR, -1) }
        if (day == dayKey(yest.timeInMillis)) return "${tr("昨天")} · $day"
        val parsed = runCatching { dayFmt().parse(day) }.getOrNull() ?: return day
        val c = java.util.Calendar.getInstance().apply { timeInMillis = parsed.time }
        val wd = when (c.get(java.util.Calendar.DAY_OF_WEEK)) {
            java.util.Calendar.SUNDAY -> tr("周日")
            java.util.Calendar.MONDAY -> tr("周一")
            java.util.Calendar.SATURDAY -> tr("周六")
            3 -> tr("周二")
            4 -> tr("周三")
            5 -> tr("周四")
            6 -> tr("周五")
            else -> ""
        }
        return if (wd.isNotEmpty()) "$day · $wd" else day
    }
    fun groupRecentByDay(entries: List<RecentEntry>): List<RecentDayGroup> {
        if (entries.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<RecentEntry>>()
        for (e in entries) buckets.getOrPut(e.day) { ArrayList() }.add(e)
        val sortedDays = buckets.keys.sortedWith(Comparator { a, b ->
            when {
                a == b -> 0
                a.isEmpty() -> 1
                b.isEmpty() -> -1
                else -> b.compareTo(a)
            }
        })
        var cursor = 0
        return sortedDays.map { d ->
            val list = buckets[d]!!
            val g = RecentDayGroup(d, list, cursor)
            cursor += list.size
            g
        }
    }
    fun markSigned() { signedToday.value = true; prefs.edit().putString("signDay", today()).apply() }
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** 在主线程跑一个联网操作（给菜单、按钮这类非 Compose 代码用） */
    fun run(block: suspend () -> Unit) = main.launch { block() }

    @Synchronized fun init() {
        if (::historyArchive.isInitialized) flushRecentsSync()
        lastQueue = null
        dir = File(Plat.impl.filesDir, "cache").apply { mkdirs() }
        prefs = Plat.prefs("store")
        prefs.getString("profile", null)?.let { val o = JSONObject(it); profile.value = Profile(o.getString("u"), o.getString("n"), o.getString("a")) }
        loadLikedBuckets(prefs.getStringSet("liked", emptySet()).orEmpty())
        historyArchive = RecentPages.Archive(File(dir, "recent-pages"))
        val pages = runCatching { historyArchive.read() }.logFailure("Store.history").getOrNull()
        val legacy = if (pages == null) readRecentEntries() else null
        setRecentEntries(pages ?: legacy.orEmpty(), save = legacy != null)
        signedToday.value = prefs.getString("signDay", "") == today()
    }

    private val unsafeName = Regex("""[\\/:*?"<>|]""")
    /**
     * 列表文件：名字里带插件歌单的 id（「@qqmusic:123」），冒号这些 Windows 不许出现在文件名里，换成「~」。
     * 以前没换，Windows 上这些歌单一直没存成；别的系统上按老名字存过的改名接着用
     */
    internal fun tracksFile(name: String): File {
        val safe = name.replace(unsafeName, "~")
        val f = File(dir, "$safe.json")
        if (safe != name && !f.exists()) File(dir, "$name.json").takeIf { it.exists() }?.renameTo(f)
        return f
    }
    private fun trackFiles() = dir.listFiles()?.filter { it.name.startsWith("pl_") && it.name.endsWith(".json") }.orEmpty()

    private fun readTracks(name: String): List<Track>? = try {
        val f = tracksFile(name)
        if (!f.exists()) null else JSONArray(f.readText()).let { a -> (0 until a.length()).map { Track.fromJson(a.getJSONObject(it)) } }
    } catch (_: Exception) { null }

    private fun readRecentEntries(): List<RecentEntry>? = try {
        val f = File(dir, "recents.json")
        if (!f.exists()) null else JSONArray(f.readText()).let { a -> (0 until a.length()).map { RecentEntry.fromJson(a.getJSONObject(it)) } }
    } catch (_: Exception) { null }

    private lateinit var historyArchive: RecentPages.Archive
    private var pendingHistory: RecentPages? = null

    @Synchronized private fun setRecentEntries(list: List<RecentEntry>, save: Boolean) {
        val snapshot = RecentPages.of(list)
        recentEntries.value = snapshot
        recents.value = snapshot.tracks
        saveRecentsJob?.cancel()
        pendingHistory = if (save) snapshot else null
        if (!save) return
        val version = nextWriteVersion()
        val archive = historyArchive
        saveRecentsJob = io.launch {
            delay(200L)
            runCatching { archive.save(snapshot, version) }.onSuccess {
                synchronized(this@Store) { if (pendingHistory === snapshot) pendingHistory = null }
            }.logFailure("Store.recents")
        }
    }

    @Synchronized internal fun flushRecentsSync() {
        val snapshot = pendingHistory ?: return
        saveRecentsJob?.cancel()
        runCatching { historyArchive.save(snapshot, nextWriteVersion()) }.onSuccess { pendingHistory = null }.logFailure("Store.recents")
    }

    internal fun migrateLocalIds(ids: LocalIds) {
        if (!::prefs.isInitialized) return
        val liked = prefs.getStringSet("liked", emptySet()).orEmpty()
        val next = liked.mapTo(mutableSetOf(), ids::id)
        if (next != liked) prefs.edit().putStringSet("liked", next).apply()
        reloadLiked()
        val history = recentEntries.value.map { it.copy(track = ids.track(it.track)) }
        if (history != recentEntries.value) { setRecentEntries(history, save = true); flushRecentsSync() }
    }

    internal fun migrateSavedQueue(ids: LocalIds) {
        if (!::prefs.isInitialized) return
        restoreQueue()?.let { (q, i, pos) ->
            val migrated = q.map(ids::track)
            if (migrated != q) saveQueue(migrated, i, pos)
        }
    }

    @Synchronized private fun loadLikedBuckets(saved: Set<String>) {
        likedBySource.clear()
        for (id in saved) {
            val pid = Plugins.pidOfOrNull(id) ?: continue
            likedBySource[pid] = likedBySource[pid].orEmpty() + id
        }
        publishLikedLocked(persist = false)
    }

    @Synchronized private fun publishLikedLocked(persist: Boolean) {
        val online = LinkedHashSet<String>()
        likedBySource.values.forEach { online.addAll(it) }
        val local = LocalLib.liked.value.map { it.id }
        val merged = online + local
        likedIds.value = merged
        if (persist && ::prefs.isInitialized) prefs.edit().putStringSet("liked", merged).apply()
    }

    /** 仅替换单个音源 [pid] 的喜欢集合，不抹掉其他音源和本机喜欢 */
    @Synchronized internal fun syncSourceLikes(pid: String, ids: Set<String>) {
        if (ids.isEmpty()) likedBySource.remove(pid) else likedBySource[pid] = ids
        publishLikedLocked(persist = true)
    }

    @Synchronized private fun setTrackLiked(id: String, like: Boolean) {
        val pid = Plugins.pidOfOrNull(id)
        if (pid != null) {
            val next = if (like) likedBySource[pid].orEmpty() + id else likedBySource[pid].orEmpty() - id
            if (next.isEmpty()) likedBySource.remove(pid) else likedBySource[pid] = next
            publishLikedLocked(persist = true)
        } else {
            likedIds.value = if (like) likedIds.value + id else likedIds.value - id
            if (::prefs.isInitialized) prefs.edit().putStringSet("liked", likedIds.value).apply()
        }
    }

    fun reloadLiked() {
        val saved = if (::prefs.isInitialized) prefs.getStringSet("liked", emptySet()).orEmpty() else emptySet()
        loadLikedBuckets(saved)
    }

    /** 批量补全缺失封面或时长的在线曲目元信息（跨端续播 / 旧缓存恢复用） */
    suspend fun refreshTracksMeta(tracks: List<Track>): List<Track> {
        val need = tracks.filter {
            !it.local && Plugins.isPlugin(it.id) && (it.cover.isNullOrEmpty() || it.durationMs <= 0L || it.title.isBlank())
        }.map { it.id }.distinct()
        if (need.isEmpty()) return tracks
        val fetched = HashMap<String, Track>()
        for (chunk in need.chunked(100)) {
            runCatching { SourceApi.details(chunk) }.getOrNull().orEmpty().forEach { fetched[it.id] = it }
        }
        if (fetched.isEmpty()) return tracks
        return tracks.map { old ->
            val fresh = fetched[old.id] ?: return@map old
            old.copy(
                title = fresh.title.ifBlank { old.title },
                artist = fresh.artist.ifBlank { old.artist },
                album = fresh.album.ifBlank { old.album },
                durationMs = if (fresh.durationMs > 0L) fresh.durationMs else old.durationMs,
                cover = fresh.cover ?: old.cover,
                artists = fresh.artists.ifEmpty { old.artists },
                albumId = fresh.albumId.ifEmpty { old.albumId },
                vip = fresh.vip,
            )
        }
    }
    fun restoreRecentEntries(l: List<RecentEntry>) = setRecentEntries(l, save = true)
    fun clearRecents() = setRecentEntries(emptyList(), save = true)
    /**
     * 列表文件保存：排队中的旧快照直接取消；已经在写的取消不了，靠版本号保证晚到的旧快照不会盖掉新的
     * （同一文件的写入在 writeTextAtomicIfNewer 里排队，不会并发写同一个临时文件）
     */
    private val writeJobs = HashMap<String, Job>()
    /** 测试用：等排队中的列表文件写完 */
    internal suspend fun awaitWrites() = synchronized(writeJobs) { writeJobs.values.toList() }.forEach { it.join() }
    private fun writeTracks(name: String, l: List<Track>) = synchronized(writeJobs) {
        writeJobs[name]?.cancel()
        val v = nextWriteVersion()
        io.launch {
            val saved = runCatching {
                tracksFile(name).writeTextAtomicIfNewer(v, JSONArray(l.map { it.toJson() }).toString())
            }.logFailure("Store.$name").getOrDefault(false)
            if (!saved && name == "queue") synchronized(this@Store) { if (lastQueue === l) lastQueue = null }
        }.also { writeJobs[name] = it }
    }

    /** 这个进程里有没有跑过 [refreshAll]：歌单、日推只放在内存里，新进程不跑一次就一直是空的 */
    @Volatile var refreshedThisProcess = false
        internal set

    /**
     * 界面创建时要不要刷新：新开的界面要；系统回收进程后从最近任务、通知或别的应用切回来，
     * 界面是带着保存的状态重建的（[restored]），这时内存里什么都没有，也要刷新（否则日推一直 LOADING、曲库没有在线歌单）
     */
    fun needsRefreshOnCreate(restored: Boolean) = !restored || !refreshedThisProcess

    /** 启动后调用：读缓存 → 联网刷新账号、歌单、每日推荐 */
    fun refreshAll(): Job {
        refreshedThisProcess = true
        synchronized(this) { if (netJob == null) netJob = io.launch { followNet() } }
        return refreshAllNow()
    }

    /** 上次刷新有没拿到的（断网、网差），显示的还是存下的 */
    @kotlin.concurrent.Volatile private var incomplete = false
    private var netJob: Job? = null

    /** 网络回来了，把上次没拿到的补上 */
    private suspend fun followNet() = PluginLife.network.drop(1).collect {
        if (!it.online || !incomplete) return@collect
        delay(1000L)
        if (incomplete && !loading.value) refreshAllNow().join()
    }

    private fun setProfile(p: Profile?) {
        profile.value = p
        if (p != null) prefs.edit().putString("profile", JSONObject().put("u", p.uid).put("n", p.name).put("a", p.avatar).toString()).apply()
        else prefs.edit().remove("profile").apply()
    }

    /** 改完资料后重新拿一次账号（头像、昵称），顶栏和设置里的账号跟着变 */
    suspend fun refreshProfile() { runCatching { SourceApi.profile() }.getOrNull()?.let { setProfile(it) } }

    private fun readPlaylists(): List<Playlist>? = File(dir, "playlists.json").takeIf { it.exists() }?.let { f ->
        runCatching {
            val a = JSONArray(f.readText())
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Playlist(o.getString("id"), o.getString("n"), o.getInt("c"), o.optString("cv").ifEmpty { null }, o.optBoolean("l"), o.optBoolean("m", true),
                    creator = o.optString("u"), creatorAvatar = o.optString("ua").ifEmpty { null })
            }
        }.logFailure("Store.loadPlaylists").getOrNull()
    }

    /**
     * 先把上次存下的账号、歌单、日推摆出来。这几份文件只记着最近一个首页来源的，
     * 换了来源就改看 [InfoCache] 里那个来源自己的；都没有就空着，不拿别的来源的顶替
     */
    private suspend fun showSaved() {
        val mid = Plugins.main()?.id
        fun of(id: String?, pid: String?) = pid == null || id == null || Plugins.pidOf(id) == pid
        if (!of(profile.value?.uid, mid)) profile.value = InfoCache.saved { SourceApi.profile()!! }
        val dailyPid = (Plugins.main()?.takeIf { it.has("daily") } ?: Plugins.enabledSources.firstOrNull { it.has("daily") })?.id
        val d = readTracks("daily")?.takeIf { of(it.firstOrNull()?.id, dailyPid) } ?: InfoCache.saved { SourceApi.daily() }
        if (d != null) daily.value = d else if (!of(daily.value.firstOrNull()?.id, dailyPid)) daily.value = emptyList()
        val l = readPlaylists()?.takeIf { of(it.firstOrNull()?.id, mid) } ?: InfoCache.saved { SourceApi.playlists() }
        if (l != null) playlists.value = l else if (!of(playlists.value.firstOrNull()?.id, mid)) playlists.value = emptyList()
    }

    private fun refreshAllNow() = io.launch {
        showSaved()
        if (Plugins.main() == null) { profile.value = null; return@launch }
        PluginStore.refresh().join()      // 先拿到各插件的登录状态
        io.launch { PlaylistTrash.flush() } // 上次关掉软件或断网时没删完的歌接着删
        loading.value = true
        var missed = false
        fun miss(e: Throwable) { if ((e as? SourceError)?.code !in setOf(ErrCode.NOT_FOUND, ErrCode.UNSUPPORTED)) missed = true }
        runCatching { SourceApi.profile() }.onSuccess { setProfile(it) }.onFailure {
            miss(it)
            if (profile.value == null) InfoCache.saved { SourceApi.profile()!! }?.let { p -> setProfile(p) }
        }
        runCatching { SourceApi.daily() }.onSuccess { daily.value = it; writeTracks("daily", it) }.onFailure { miss(it) }
        if (SourceApi.loggedIn) runCatching { SourceApi.playlists() }.onSuccess { l ->
            applyPlaylists(l).firstOrNull { it.liked }?.let { lp -> runCatching { tracksOf(lp.id, refresh = true) } }
        }.onFailure { miss(it) }
        incomplete = missed
        loading.value = false
        trimTracks()
    }

    /** 看过的别人的歌单也会存下曲目：只留最近的一批，自己账号里的不删 */
    private fun trimTracks() {
        val own = (playlists.value + PluginStore.playlists.value.values.flatten()).mapTo(HashSet()) { tracksFile("pl_${it.id}").name }
        InfoCache.trimOldest(trackFiles().filter { it.name !in own }, MAX_TRACK_BYTES, MAX_TRACK_FILES)
    }
    private const val MAX_TRACK_BYTES = 32L shl 20
    private const val MAX_TRACK_FILES = 200

    /**
     * 某个音源退出登录或换了账号：它的歌单曲目从本机删掉；是首页来源的话，
     * 正显示着的账号、歌单、日推和「我喜欢」的记号也清掉，不留给下一个账号看
     */
    internal fun forgetSource(pid: String) {
        if (!::dir.isInitialized) return
        trackFiles().filter { Plugins.pidOf(it.name.removePrefix("pl_").replaceFirst('~', ':')) == pid }.forEach { it.deleteAsLatest() }
        syncSourceLikes(pid, emptySet())
        if (Plugins.main()?.id != pid) return
        setProfile(null)
        playlists.value = emptyList(); File(dir, "playlists.json").deleteAsLatest()
        daily.value = emptyList(); tracksFile("daily").deleteAsLatest()
    }

    /** 刷新拿到的歌单列表：残缺的结果（#35）不覆盖已有的「我喜欢」，缓存里写合并后的 */
    internal fun applyPlaylists(fresh: List<Playlist>): List<Playlist> {
        val l = mergeRefreshedPlaylists(playlists.value, fresh, Plugins.main()?.id)
        playlists.value = l
        runCatching { File(dir, "playlists.json").writeTextAtomic(JSONArray(l.map {
            JSONObject().put("id", it.id).put("n", it.name).put("c", it.count).put("cv", it.cover ?: "").put("l", it.liked).put("m", it.mine).put("u", it.creator).put("ua",
                it.creatorAvatar ?: "") }).toString()) }.logFailure("Store.playlists")
        return l
    }

    /** 歌单曲目：内存里不常驻，读缓存或联网 */
    suspend fun tracksOf(id: String, refresh: Boolean = false): List<Track> = withContext(Dispatchers.IO) {
        if (!refresh) readTracks("pl_$id")?.let { return@withContext PlaylistTrash.visible(id, it) }
        val l = SourceApi.playlistTracks(id)
        writeTracks("pl_$id", l)
        val isLikedPl = playlists.value.firstOrNull { it.liked }?.id == id ||
            PluginStore.playlists.value.values.any { list -> list.any { it.liked && it.id == id } }
        if (isLikedPl) {
            syncSourceLikes(Plugins.pidOf(id), l.map { it.id }.toSet())
        }
        PlaylistTrash.visible(id, l)
    }

    /** 歌单增删改后：重新拉歌单列表，必要时刷新某个歌单的曲目缓存 */
    fun refreshPlaylists(changed: String? = null) = io.launch {
        runCatching { SourceApi.playlists() }.onSuccess { applyPlaylists(it) }
        if (changed != null) runCatching { tracksOf(changed, refresh = true) }
        plVersion.value++
    }

    fun cachedTracks(id: String) = readTracks("pl_$id")?.let { PlaylistTrash.visible(id, it) }

    /** 能同步到账号的歌：来源插件开着、实现了收藏、并且登录了；其它的记在本机「我喜欢」 */
    fun cloudLike(t: Track): Boolean {
        if (t.local || !Plugins.isPlugin(t.id)) return false
        val s = Plugins.ofOrNull(t.id) ?: return false
        return s.has("like") && PluginStore.accounts.value.containsKey(s.id)
    }
    fun toggleLike(t: Track, onError: (String) -> Unit) {
        val like = t.id !in likedIds.value
        setTrackLiked(t.id, like)
        Plugins.emitEvent("onLikeChange", PluginBridge.trackJson(t).put("liked", like))
        // 本机喜欢里有它（或者同步不了）就改本机的
        if (LocalLib.isLiked(t.id) != like && (LocalLib.isLiked(t.id) || !cloudLike(t))) { LocalLib.toggleLike(t); return }
        io.launch {
            runCatching { SourceApi.like(t.id, like) }.onFailure {
                // 云端同步失败时回滚红心状态，避免界面与实际不一致
                setTrackLiked(t.id, !like)
                Plugins.emitEvent("onLikeChange", PluginBridge.trackJson(t).put("liked", !like))
                onError("云端同步失败：${it.message}")
            }
        }
    }

    /** 写入一条播放历史：按本地日期分天保留、无条数上限；同日重复播放同一首歌置顶并刷新播放时间 */
    @Synchronized fun addRecent(t: Track, nowMs: Long = System.currentTimeMillis()) {
        val entry = RecentEntry(t, nowMs, dayKey(nowMs))
        setRecentEntries(RecentPages.of(recentEntries.value).prepend(entry), save = true)
    }

    private var lastQueue: List<Track>? = null
    @Synchronized fun saveQueue(q: List<Track>, i: Int, pos: Long) {
        // Engine 每次编辑队列都会换列表。切歌与拖进度只需保存游标。
        if (lastQueue !== q) {
            lastQueue = q
            writeTracks("queue", q)
        }
        prefs.edit().putInt("qi", i).putLong("qp", pos).apply()
    }

    fun restoreQueue(): Triple<List<Track>, Int, Long>? {
        val q = readTracks("queue") ?: return null
        if (q.isEmpty()) return null
        return Triple(q, prefs.getInt("qi", 0).coerceIn(0, q.lastIndex), prefs.getLong("qp", 0))
    }

    /** 退出首页来源的账号；存下的内容由 [InfoCache.wipe] → [forgetSource] 清掉 */
    fun logout() = io.launch {
        val pid = Plugins.main()?.id
        SourceApi.logout()
        if (pid != null) forgetSource(pid) else setProfile(null)
    }
}

/**
 * 歌单刷新结果合并（#35）。同一个音源的账号不会没有「我喜欢」，所以新结果里少了它就是这次没拉全
 * （插件临时读不到 cookie、接口没返回歌单字段等）：
 * - 新结果是空的：保留原来的整份列表
 * - 新结果有别的歌单但没有「我喜欢」：原来的「我喜欢」放回最前面
 * 原来的「我喜欢」不属于当前主音源（换了主音源）时直接用新结果。
 */
internal fun mergeRefreshedPlaylists(old: List<Playlist>, fresh: List<Playlist>, mainPid: String?): List<Playlist> {
    if (fresh.any { it.liked }) return fresh
    val oldLiked = old.firstOrNull { it.liked } ?: return fresh
    if (mainPid == null || Plugins.pidOf(oldLiked.id) != mainPid) return fresh
    if (fresh.isEmpty()) return old
    return listOf(oldLiked) + fresh.filter { it.id != oldLiked.id }
}
