package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** 扫描到的一首本地歌 */
data class LocalSong(val path: String, val title: String, val artist: String, val album: String, val durationMs: Long)

/** 本地音乐：手机读系统媒体库，电脑扫「音乐」文件夹；结果存一份，下次打开直接显示 */
object LocalMusic {
    val list = MutableStateFlow<List<Track>>(emptyList())
    var scanning by mutableStateOf(false)
    private val kv by lazy { Plat.prefs("local") }

    fun load() {
        folder = kv.getString("folder", "").orEmpty()
        list.value = runCatching { JSONArray(kv.getString("list", "[]")).let { a -> (0 until a.length()).map { Track.fromJson(a.getJSONObject(it)) } } }
            .logFailure("LocalMusic.load").getOrDefault(emptyList())
        if (list.value.any { LocalIds.legacy(it.id) }) {
            val ids = LocalIds()
            val migrated = list.value.map(ids::track)
            ids.migrate()
            list.value = migrated
            save(migrated)
        }
    }
    private var indexed: List<Track>? = null
    private var bySong = emptyMap<String, Track>()
    @Synchronized fun byId(id: String): Track? {
        val current = list.value
        if (current !== indexed) {
            bySong = current.asReversed().associateBy { it.id }
            indexed = current
        }
        return bySong[id]
    }

    var folder by mutableStateOf("")
        private set

    suspend fun changeFolder(path: String) {
        if (scanning) return
        val previous = folder
        folder = path
        try {
            scan()
            kv.edit().putString("folder", path).apply()
        } catch (e: Exception) {
            folder = previous
            throw e
        }
    }

    /** 扫描时没读到时长的歌，播放时由解码器补上并存下来（#94） */
    fun fillDuration(id: String, ms: Long) {
        val cur = list.value
        if (ms <= 0 || cur.none { it.id == id && it.durationMs <= 0 }) return
        val next = cur.map { if (it.id == id && it.durationMs <= 0) it.copy(durationMs = ms) else it }
        list.value = next
        save(next)
    }
    private fun save(tracks: List<Track>) {
        val a = JSONArray(); tracks.forEach { a.put(it.toJson()) }
        kv.edit().putString("list", a.toString()).apply()
    }

    suspend fun scan() {
        if (scanning) return
        scanning = true
        try {
            val ids = LocalIds()
            val tracks = withContext(Dispatchers.IO) {
                Plat.impl.scanLocal().map { s ->
                    val uri = java.io.File(s.path).toURI().toString()
                    Track(ids.register(s.path), s.title, s.artist, s.album, s.durationMs, null, emptyList(), "", uri)
                }.sortedBy { it.title.lowercase() }
            }
            ids.migrate()
            withContext(Dispatchers.IO) { save(tracks) }
            list.value = tracks
        } finally { scanning = false }
    }
}
