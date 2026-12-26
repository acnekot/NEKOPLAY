package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 本机的「我喜欢」和歌单：不需要任何账号。
 * 本地音乐、WebDAV 的歌，以及来源插件没登录 / 不支持收藏的歌，点喜欢都记在这里。
 * 本地歌单的 id 是「lpl:编号」。
 */
object LocalLib {
    /** cover：自己选的封面（本机图片文件地址），null 时用第一首歌的封面；desc：简介 */
    data class LocalList(val id: String, val name: String, val tracks: List<Track>, val created: Long, val cover: String? = null, val desc: String = "") {
        /** 歌单卡片和详情页显示的封面；备份恢复到别的设备时自选封面的文件可能不在，退回第一首歌的封面 */
        val shownCover get() = cover?.takeIf { runCatching { File(java.net.URI(it)).exists() }.getOrDefault(false) } ?: tracks.firstOrNull { it.cover != null }?.cover
    }

    val liked = MutableStateFlow<List<Track>>(emptyList())
    val lists = MutableStateFlow<List<LocalList>>(emptyList())
    private val file by lazy { File(Plat.impl.filesDir, "locallib.json") }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun load() {
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            liked.value = tracks(o.optJSONArray("liked"))
            lists.value = o.optJSONArray("lists")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
                LocalList(it.getString("id"), it.optString("name"), tracks(it.optJSONArray("tracks")), it.optLong("at"), it.optString("cover").ifEmpty { null }, it.optString("desc"))
            } } ?: emptyList()
        }.logFailure("LocalLib.load")
    }
    private fun tracks(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> Track.fromJson(it.getJSONObject(i)) } } ?: emptyList()
    internal fun migrateLocalIds(ids: LocalIds) {
        val favorites = liked.value.map(ids::track)
        val next = lists.value.map { l ->
            val tracks = l.tracks.map(ids::track)
            if (tracks == l.tracks) l else l.copy(tracks = tracks)
        }
        if (favorites == liked.value && next == lists.value) return
        liked.value = favorites; lists.value = next; save(immediate = true)
    }

    private fun save(immediate: Boolean = false) {
        val o = JSONObject().put("liked", JSONArray(liked.value.map { it.toJson() }))
            .put("lists", JSONArray(lists.value.map { JSONObject().put("id", it.id).put("name", it.name).put("at", it.created).put("cover", it.cover ?: "").put("desc", it.desc)
                .put("tracks", JSONArray(it.tracks.map { t -> t.toJson() })) }))
        // 每次保存不取消上一次，几个协程的完成顺序不定：按版本号只落盘最新的那份
        val v = nextWriteVersion()
        val write = { runCatching { file.writeTextAtomicIfNewer(v, o.toString()) }.logFailure("LocalLib.save") }
        if (immediate) write() else io.launch { write() }
    }
    /** 备份 / 恢复用 */
    fun dump(): String = if (file.exists()) file.readText() else "{}"
    fun restore(text: String) { runCatching { JSONObject(text); file.writeTextAtomic(text); load() }.logFailure("LocalLib.restore") }

    fun isLiked(id: String) = liked.value.any { it.id == id }
    /** 返回切换后是否喜欢 */
    fun toggleLike(t: Track): Boolean {
        val on = !isLiked(t.id)
        liked.value = if (on) listOf(t) + liked.value else liked.value.filter { it.id != t.id }
        save(); return on
    }

    fun get(id: String) = lists.value.firstOrNull { it.id == id }
    fun create(name: String): LocalList {
        val l = LocalList("lpl:" + System.currentTimeMillis().toString(36), name, emptyList(), System.currentTimeMillis())
        lists.value = lists.value + l; save(); return l
    }
    fun rename(id: String, name: String) = edit(id) { it.copy(name = name) }
    /** 编辑歌单：名称和简介 */
    fun update(id: String, name: String, desc: String) = edit(id) { it.copy(name = name, desc = desc) }
    /** 换封面：bytes 为 null 时恢复成第一首歌的封面。图片缩到长边 800 存成 jpg，每次换一个文件名，免得图片缓存还显示旧图 */
    fun setCover(id: String, bytes: ByteArray?) {
        val old = get(id)?.cover ?: if (bytes == null) return else null
        val uri = bytes?.let {
            val img = Plat.impl.decodeImage(it, 800) ?: throw IllegalArgumentException("读不了这张图片")
            val f = File(coverDir(), "${id.substringAfter(':')}_${System.currentTimeMillis().toString(36)}.jpg")
            Plat.impl.saveJpeg(img, f)
            f.toURI().toString()
        }
        edit(id) { it.copy(cover = uri) }
        old?.let { dropCover(it) }
    }
    private fun coverDir() = File(Plat.impl.filesDir, "playlist_covers").apply { mkdirs() }
    private fun dropCover(uri: String) { runCatching { val f = File(java.net.URI(uri)); if (f.parentFile == coverDir()) f.delete() } }
    fun delete(id: String) { get(id)?.cover?.let { dropCover(it) }; lists.value = lists.value.filter { it.id != id }; save() }
    private inline fun edit(id: String, f: (LocalList) -> LocalList) { lists.value = lists.value.map { if (it.id == id) f(it) else it }; save() }
    /** 加歌：已经在里面的跳过；返回加进去几首 */
    fun add(id: String, ts: List<Track>): Int {
        var n = 0
        lists.value = lists.value.map { l ->
            if (l.id != id) l else { val have = l.tracks.map { it.id }.toSet(); val add = ts.filter { it.id !in have }; n = add.size; l.copy(tracks = l.tracks + add) }
        }
        save(); return n
    }
    fun remove(id: String, trackId: String) { lists.value = lists.value.map { l -> if (l.id != id) l else l.copy(tracks = l.tracks.filter { it.id != trackId }) }; save() }
    fun removeMany(id: String, trackIds: Set<String>) {
        if (trackIds.isEmpty()) return
        if (id == "llike") {
            liked.value = liked.value.filter { it.id !in trackIds }
        } else {
            lists.value = lists.value.map { l -> if (l.id != id) l else l.copy(tracks = l.tracks.filter { it.id !in trackIds }) }
        }
        save()
    }
    /** 撤销删歌：把 [trackIds] 放回 [before]（删之前的曲目）里原来的位置；期间加的歌、排的序都留着 */
    fun putBack(id: String, before: List<Track>, trackIds: Set<String>) {
        fun merge(cur: List<Track>): List<Track> {
            val have = cur.mapTo(HashSet()) { it.id }
            val out = cur.toMutableList()
            before.forEachIndexed { i, t -> if (t.id in trackIds && have.add(t.id)) out.add(i.coerceAtMost(out.size), t) }
            return out
        }
        if (id == "llike") liked.value = merge(liked.value)
        else lists.value = lists.value.map { l -> if (l.id != id) l else l.copy(tracks = merge(l.tracks)) }
        save()
    }
    fun reorder(id: String, trackIds: List<String>) {
        fun arrange(src: List<Track>): List<Track> {
            val byId = src.associateBy { it.id }
            val set = trackIds.toHashSet()
            return src.filter { it.id !in set } + trackIds.mapNotNull { byId[it] }
        }
        if (id == "llike") liked.value = arrange(liked.value)
        else lists.value = lists.value.map { l -> if (l.id != id) l else l.copy(tracks = arrange(l.tracks)) }
        save()
    }
    fun pinTop(id: String, trackId: String) {
        val cur = if (id == "llike") liked.value else get(id)?.tracks ?: return
        if (cur.none { it.id == trackId }) return
        reorder(id, listOf(trackId) + cur.map { it.id }.filter { it != trackId })
    }

    /** 给界面用的歌单卡片 */
    fun asPlaylists() = lists.value.map { Playlist(it.id, it.name, it.tracks.size, it.shownCover, false, true, it.desc) }
}
