package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/** 不可变日分页。首页读首项只加载一页，导出和搜索仍可遍历完整列表。 */
internal class RecentPages private constructor(private val pages: List<Page>) : AbstractList<RecentEntry>() {
    private class Page(val day: String, val count: Int, val duration: Long, var file: File?, loader: () -> List<RecentEntry>) {
        private val rows = lazy(loader)
        val data by rows
        val loaded get() = rows.isInitialized()
        constructor(rows: List<RecentEntry>) : this(rows.first().day, rows.size, rows.sumOf { it.track.durationMs }, null, { rows })
    }

    private val offsets = pages.runningFold(0) { n, page -> n + page.count }
    override val size = offsets.last()
    val duration = pages.sumOf { it.duration }
    override fun get(index: Int): RecentEntry {
        if (index !in indices) throw IndexOutOfBoundsException()
        val pos = offsets.binarySearch(index)
        val page = if (pos >= 0) pos else -pos - 2
        return pages[page].data[index - offsets[page]]
    }

    val tracks = object : AbstractList<Track>() {
        override val size get() = this@RecentPages.size
        override fun get(index: Int) = this@RecentPages[index].track
    }

    fun prepend(entry: RecentEntry): RecentPages {
        val next = pages.mapNotNull { page ->
            if (page.day != entry.day || page.data.none { it.track.id == entry.track.id }) page
            else page.data.filterNot { it.track.id == entry.track.id }.takeIf { it.isNotEmpty() }?.let(::Page)
        }.toMutableList()
        val first = next.firstOrNull()
        val rows = if (first != null && first.day == entry.day && first.count < PAGE_SIZE) next.removeAt(0).data else emptyList()
        next.add(0, Page(listOf(entry) + rows))
        return RecentPages(next)
    }

    /** 串行发布索引。先写新页再切换索引，旧任务不能覆盖新版本。 */
    class Archive(private val dir: File) {
        private var written = 0L
        private var persisted = emptyList<Page>()
        private val pageName = Regex("(?:[0-9]{6}|legacy)-[a-f0-9-]+[.]json")

        @Synchronized fun save(snapshot: RecentPages, version: Long) {
            val pages = snapshot.pages
            if (version <= written) return
            val index = JSONArray()
            for (page in pages) {
                val file = page.file ?: run {
                    val month = page.day.take(7).filter { it in '0'..'9' }.takeIf { it.length == 6 } ?: "legacy"
                    val f = File(dir, "$month-${Random.nextLong().toString(16)}.json")
                    check(f.writeTextAtomicIfNewer(version, JSONArray(page.data.map { it.toJson() }).toString()))
                    page.file = f
                    f
                }
                index.put(JSONObject().put("file", file.name).put("day", page.day).put("n", page.count).put("ms", page.duration))
            }
            check(File(dir, "index.json").writeTextAtomicIfNewer(version, index.toString()))
            written = version
            val keep = pages.mapTo(HashSet()) { it.file!!.name }
            // 被替换的页在变更前已读入内存，旧快照仍可读取。
            for (old in persisted) if (old.file?.name !in keep && (old.loaded || pages.isEmpty())) old.file?.delete()
            persisted = pages
            File(dir.parentFile, "recents.json").delete()
        }

        @Synchronized fun read(): RecentPages? {
            val index = File(dir, "index.json")
            if (!index.exists()) return null
            val a = JSONArray(index.readText())
            val pages = List(a.length()) { i ->
                val meta = a.getJSONObject(i)
                val name = meta.getString("file")
                require(pageName.matches(name))
                val file = File(dir, name)
                val n = meta.getInt("n")
                require(n in 1..PAGE_SIZE && file.isFile)
                Page(meta.getString("day"), n, meta.getLong("ms"), file) {
                    val rows = JSONArray(file.readText())
                    List(n) { RecentEntry.fromJson(rows.getJSONObject(it)) }
                }
            }
            val keep = pages.mapTo(HashSet()) { it.file!!.name }
            dir.listFiles()?.filter { it.name.matches(pageName) && it.name !in keep }?.forEach { it.delete() }
            persisted = pages
            return RecentPages(pages)
        }
    }

    companion object {
        const val PAGE_SIZE = 100
        fun of(entries: List<RecentEntry>): RecentPages {
            if (entries is RecentPages) return entries
            val pages = mutableListOf<Page>()
            var start = 0
            while (start < entries.size) {
                var end = start + 1
                while (end < entries.size && end - start < PAGE_SIZE && entries[end].day == entries[start].day) end++
                pages += Page(entries.subList(start, end).toList())
                start = end
            }
            return RecentPages(pages)
        }
    }
}
