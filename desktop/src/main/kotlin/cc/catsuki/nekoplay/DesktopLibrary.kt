package cc.catsuki.nekoplay

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** 每次遍历目录，只有新增或变动的音频需要重读文件头。 */
internal object DesktopLibrary {
    private val extensions = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "wma", "alac")

    fun scan(root: File, cache: File, probe: (File) -> Long = LocalDuration::probe): List<LocalSong> {
        require(root.isDirectory && root.canRead()) { "无法读取音乐目录" }
        val previous = runCatching { JSONObject(cache.readText()) }.getOrNull()
        val next = JSONObject()
        val songs = mutableListOf<LocalSong>()
        // 迭代遍历，不跟随符号链接或 Windows 目录联接。
        val dirs = ArrayDeque<File>()
        val seen = HashSet<java.nio.file.Path>()
        dirs.add(root)
        while (dirs.isNotEmpty()) {
            val dir = dirs.removeLast()
            val real = runCatching { dir.toPath().toRealPath() }.getOrNull() ?: continue
            if (!seen.add(real)) continue
            for (f in dir.listFiles().orEmpty()) {
                val path = f.toPath()
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) { dirs.add(f); continue }
                if (f.extension.lowercase() !in extensions || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue
                val size = f.length()
                if (size <= 0) continue
                val modified = f.lastModified()
                val old = previous?.optJSONObject(f.absolutePath)
                val ms = if (old != null && old.optLong("m") == modified && old.optLong("s") == size) old.optLong("d") else probe(f)
                next.put(f.absolutePath, JSONObject().put("s", size).put("m", modified).put("d", ms))
                val name = f.nameWithoutExtension
                songs += LocalSong(f.absolutePath, name.substringAfter(" - "), name.substringBefore(" - ", "未知歌手"), dir.name, ms)
            }
        }
        runCatching { cache.writeTextAtomic(next.toString()) }.logFailure("DesktopLibrary.cache")
        return songs
    }
}
