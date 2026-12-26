package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.MixPlanner
import java.io.File
import java.net.URI

/** 旧版只保存了 32 位路径散列。保留 src 的记录按文件区分，只有旧 ID 时固定选字典序最小的新 ID。 */
internal class LocalIds {
    private val bySource = mutableMapOf<String, String>()
    private val fallback = mutableMapOf<String, String>()

    fun register(path: String): String {
        val file = File(path)
        val uri = file.toURI().toString()
        val id = bySource.getOrPut(uri) { fromFile(file) }
        remember("local:" + Integer.toHexString(path.hashCode()), id)
        return id
    }

    private fun remember(old: String, new: String) {
        fallback[old] = minOf(fallback[old] ?: new, new)
    }

    fun id(old: String) = fallback[old] ?: old

    fun track(t: Track): Track {
        if (!legacy(t.id)) return t
        val src = t.src
        val new = if (src != null && src.startsWith("file:")) {
            bySource[src] ?: runCatching { fromFile(File(URI(src))) }.getOrNull()?.also { bySource[src] = it } ?: return t
        } else id(t.id)
        if (new == t.id) return t
        remember(t.id, new)
        return t.copy(id = new)
    }

    fun migrate() {
        LocalLib.migrateLocalIds(this)
        Stats.migrateLocalIds(this)
        Downloads.migrateLocalIds(this)
        QueueHistory.migrateLocalIds(this)
        Engine.migrateLocalIds(this)
        Store.migrateLocalIds(this)
        if (Engine.state.value.queue.isEmpty()) Store.migrateSavedQueue(this)
        RecognizeHistory.migrateLocalIds(this)
        PlaylistOrder.migrateLocalIds(this)
        MixPlanner.migrateLocalIds(this)
        MixAnalysis.migrateLocalIds(fallback.toMap())
        for (old in Plat.prefs("lyricOffset").all().keys) {
            val new = fallback[old] ?: continue
            val offset = LyricOffset.song(old)
            if (offset != 0L) {
                if (LyricOffset.song(new) == 0L) LyricOffset.set(new, offset)
                LyricOffset.set(old, 0L)
            }
        }
        LyricPick.migrateLocalIds(this)
        LyricCache.migrateLocalIds(this)
        VolumeNorm.migrateLocalIds(this)
    }

    companion object {
        private val oldId = Regex("local:[0-9a-f]{1,8}")
        fun legacy(id: String) = oldId.matches(id)
        private fun fromFile(file: File): String {
            val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            return "local:" + Sha.hex(Sha.sha256(path.encodeToByteArray()))
        }
    }
}
