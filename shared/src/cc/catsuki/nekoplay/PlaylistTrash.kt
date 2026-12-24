package cc.catsuki.nekoplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 从账号歌单删歌：界面上马上不见，等撤销时间过了才让音源真的删。
 * 每一笔先写进 playlist_trash.json 再等，所以关掉软件、切页面、断网都不会漏：下次启动或联网后接着删。
 * 第一次直接删；失败过的、重启后接着删的，先看歌单里还剩哪些，只删还在的，不会重复删。
 */
object PlaylistTrash {
    /** 一笔没删完的：[playlist] 歌单 id，[ids] 要删的歌，[account] 当时登录的是谁 */
    internal data class Entry(val key: Long, val playlist: String, val ids: List<String>, val account: String)

    /** 和音源打交道的几步，测试里换成假的 */
    internal interface Remote {
        /** 歌单所属音源现在登录的账号，没登录是 null */
        fun account(playlist: String): String?
        suspend fun tracks(playlist: String): List<String>
        suspend fun delete(playlist: String, ids: List<String>)
        /** 歌单内容变了：[synced] 为 true 是音源那边真的变了，要重新拉 */
        fun changed(playlist: String, synced: Boolean)
    }

    private object Source : Remote {
        override fun account(playlist: String) = PluginStore.accounts.value[Plugins.pidOf(playlist)]
        override suspend fun tracks(playlist: String) = SourceApi.playlistTracks(playlist).map { it.id }
        override suspend fun delete(playlist: String, ids: List<String>) = SourceApi.playlistTracks(playlist, "del", ids)
        override fun changed(playlist: String, synced: Boolean) {
            if (!synced) { Store.plVersion.value++; return }
            Store.refreshPlaylists(playlist)
            if (Plugins.pidOf(playlist) != Plugins.main()?.id) PluginStore.refresh()
        }
    }

    internal var remote: Remote = Source
    /** 测试里调短 */
    internal var retryMs = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 同一时间只删一笔，也让「加回歌单」等正在删的那笔结束 */
    private val sending = Mutex()
    private var retry: Job? = null
    private var loaded: List<Entry>? = null
    /** 还在撤销时间里的，自动续删时跳过 */
    private val held = HashSet<Long>()
    /** 从来没发给音源过的，可以直接删；其它的要先核对 */
    private val untried = HashSet<Long>()
    private val file get() = File(Plat.impl.filesDir, "playlist_trash.json")

    @Synchronized private fun entries(): List<Entry> = loaded ?: runCatching {
        if (!file.exists()) emptyList() else JSONArray(file.readText()).let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val ids = o.getJSONArray("ids")
                Entry(o.getLong("k"), o.getString("pl"), (0 until ids.length()).map { ids.getString(it) }, o.optString("acct"))
            }
        }
    }.logFailure("PlaylistTrash.load").getOrDefault(emptyList()).also { loaded = it }

    @Synchronized private fun update(f: (List<Entry>) -> List<Entry>) {
        val next = f(entries()).filter { it.ids.isNotEmpty() }
        if (next == loaded) return
        loaded = next
        val keys = next.mapTo(HashSet()) { it.key }
        held.retainAll(keys); untried.retainAll(keys)
        // 当场写盘：下一刻被关掉也记得还有这笔
        val v = nextWriteVersion()
        val text = JSONArray(next.map { JSONObject().put("k", it.key).put("pl", it.playlist).put("ids", JSONArray(it.ids)).put("acct", it.account) }).toString()
        runCatching { file.writeTextAtomicIfNewer(v, text) }.logFailure("PlaylistTrash.save")
    }

    /** 删了但音源那边还没删完的歌，显示歌单时去掉 */
    fun hidden(playlist: String): Set<String> = entries().filter { it.playlist == playlist }.flatMapTo(HashSet()) { it.ids }
    internal fun visible(playlist: String, tracks: List<Track>): List<Track> =
        hidden(playlist).let { h -> if (h.isEmpty()) tracks else tracks.filter { it.id !in h } }

    /** 从歌单里拿掉，先不告诉音源。返回这一笔的编号，之后 [undo] 或 [commit] */
    fun remove(playlist: String, ids: List<String>): Long {
        val key = synchronized(this) {
            val k = maxOf(System.currentTimeMillis(), (entries().maxOfOrNull { it.key } ?: 0L) + 1)
            held += k; untried += k
            update { it + Entry(k, playlist, ids.distinct() - hidden(playlist), remote.account(playlist).orEmpty()) }
            k
        }
        remote.changed(playlist, false)
        return key
    }

    fun undo(key: Long) {
        val e = entries().firstOrNull { it.key == key } ?: return
        update { l -> l.filter { it.key != key } }
        remote.changed(e.playlist, false)
    }

    /** 撤销时间过了，让音源真的删；[onError] 音源明确不让删时给原因（歌会回到歌单里） */
    fun commit(key: Long, onError: (String) -> Unit = {}) {
        synchronized(this) { held -= key }
        scope.launch { send(key, onError); scheduleRetry() }
    }

    /** 把没删完的接着删完；还能撤销的那笔不动 */
    suspend fun flush() {
        val keys = synchronized(this) { entries().map { it.key }.filter { it !in held } }
        keys.forEach { send(it) {} }
        scheduleRetry()
    }

    /** 要按完整曲目同步这张歌单之前调用：还能撤销的也不等了，先删完 */
    suspend fun settle(playlist: String) {
        val keys = synchronized(this) {
            entries().filter { it.playlist == playlist }.map { it.key }.also { held.removeAll(it.toSet()) }
        }
        keys.forEach { send(it) {} }
    }

    /** 又把歌加回这张歌单：不再删它。返回真正还需要让音源加的那些（没删过的本来就还在里面） */
    internal suspend fun beforeAdd(playlist: String, ids: List<String>): List<String> {
        if (hidden(playlist).none { it in ids }) return ids
        return sending.withLock {
            val hit = entries().filter { it.playlist == playlist && it.ids.any { id -> id in ids } }
            if (hit.isEmpty()) return@withLock ids
            val still = if (hit.all { synchronized(this) { it.key in untried } }) hit.flatMapTo(HashSet()) { it.ids } else remote.tracks(playlist).toSet()
            update { l -> l.map { if (it.playlist == playlist) it.copy(ids = it.ids - ids.toSet()) else it } }
            remote.changed(playlist, false)
            ids.filter { it !in still }
        }
    }

    /** 整张歌单都删了，不用再管里面的歌 */
    fun forget(playlist: String) = update { l -> l.filter { it.playlist != playlist } }

    private suspend fun send(key: Long, onError: (String) -> Unit) = sending.withLock {
        val e = entries().firstOrNull { it.key == key } ?: return@withLock
        val account = remote.account(e.playlist) ?: return@withLock // 没登录：留着，登录后再删
        // 换了账号：歌单 id 可能指到别人那里，不敢动
        if (e.account.isNotEmpty() && account != e.account) { drop(e, synced = false); return@withLock }
        val first = synchronized(this) { untried.remove(key) }
        try {
            val ids = if (first) e.ids else left(e)
            if (ids.isNotEmpty()) remote.delete(e.playlist, ids)
            drop(e, synced = true)
        } catch (x: CancellationException) { throw x } catch (x: Exception) {
            // 断网和「音源不让删」报的错分不开：再看一眼歌单，看不到就是没网，留着以后删
            val left = runCatching { left(e) }.getOrNull() ?: return@withLock
            drop(e, synced = true)
            if (left.isNotEmpty()) onError(x.message ?: x.toString())
        }
    }

    private suspend fun left(e: Entry): List<String> = remote.tracks(e.playlist).toSet().let { now -> e.ids.filter { it in now } }

    private fun drop(e: Entry, synced: Boolean) {
        update { l -> l.filter { it.key != e.key } }
        remote.changed(e.playlist, synced)
    }

    /** 还有没删完的就隔一会儿再试，间隔越来越长，最多 10 分钟一次 */
    @Synchronized private fun scheduleRetry() {
        if (retry?.isActive == true || entries().none { it.key !in held }) return
        retry = scope.launch {
            var wait = retryMs
            while (synchronized(this@PlaylistTrash) { entries().any { it.key !in held } }) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(600_000L)
                synchronized(this@PlaylistTrash) { entries().map { it.key }.filter { it !in held } }.forEach { send(it) {} }
            }
        }
    }

    /** 测试用：丢掉内存里的，当成重新启动过 */
    @Synchronized internal fun reload() { retry?.cancel(); retry = null; loaded = null; held.clear(); untried.clear() }
}
