package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/** 一张历史队列一份文件。游标变化只替换小索引，旧内嵌格式在首次写入时迁移。 */
internal class QueueArchive(dir: File) {
    private val index = File(dir, "queue_history.json")
    private val data = File(dir, "queue_history")
    private var written = 0L
    private var stored = emptyMap<String, Pair<List<Track>, String>>()

    private class SavedTracks(file: File, override val size: Int) : AbstractList<Track>() {
        private val rows = lazy {
            val a = JSONArray(file.readText())
            List(a.length()) { Track.fromJson(a.getJSONObject(it)) }
        }
        override fun get(index: Int) = rows.value[index]
        val loaded get() = rows.isInitialized()
    }

    private fun tracks(a: JSONArray) = List(a.length()) { Track.fromJson(a.getJSONObject(it)) }

    @Synchronized fun read(): Pair<QueueSrc?, List<QueueEntry>> {
        if (!index.isFile) return null to emptyList()
        val root = JSONObject(index.readText())
        val list = root.optJSONArray("list") ?: JSONArray()
        val files = mutableMapOf<String, Pair<List<Track>, String>>()
        val entries = List(list.length()) { i ->
            val e = list.getJSONObject(i)
            val src = QueueSrc.fromJson(e.getJSONObject("s"))
            val rows = e.optJSONArray("t")?.let(::tracks) ?: run {
                val name = e.getString("file")
                require(name.matches(Regex("[a-f0-9-]+[.]json")))
                val f = File(data, name)
                require(f.isFile)
                val count = e.getInt("n")
                val lazyTracks = SavedTracks(f, count)
                files[src.key] = lazyTracks to name
                lazyTracks
            }
            QueueEntry(src, rows, e.optInt("i"), e.optLong("at"))
        }
        stored = files
        // 上次退出前仍可能被界面引用的旧文件，在冷启动读完索引后统一回收。
        val keep = files.values.mapTo(HashSet()) { it.second }
        data.listFiles()?.filter { it.name.matches(Regex("[a-f0-9-]+[.]json")) && it.name !in keep }?.forEach { it.delete() }
        return root.optJSONObject("cur")?.let(QueueSrc::fromJson) to entries
    }

    @Synchronized fun write(version: Long, current: QueueSrc?, entries: List<QueueEntry>) {
        if (version <= written) return
        val files = mutableMapOf<String, Pair<List<Track>, String>>()
        val list = JSONArray()
        for (e in entries) {
            val name = stored[e.src.key]?.takeIf { it.first === e.tracks }?.second ?: run {
                val f = File(data, Random.nextLong().toString(16) + ".json")
                check(f.writeTextAtomicIfNewer(version, JSONArray(e.tracks.map { it.toJson() }).toString()))
                f.name
            }
            files[e.src.key] = e.tracks to name
            list.put(JSONObject().put("s", e.src.toJson()).put("i", e.index).put("at", e.at).put("n", e.tracks.size).put("file", name))
        }
        check(index.writeTextAtomicIfNewer(version, JSONObject().put("cur", current?.toJson()).put("list", list).toString()))
        written = version
        val keep = files.values.mapTo(HashSet()) { it.second }
        for ((rows, name) in stored.values) {
            if (name !in keep && (rows !is SavedTracks || rows.loaded)) File(data, name).delete()
        }
        stored = files
    }
}
