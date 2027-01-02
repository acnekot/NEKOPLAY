package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 曲目版权 / 播放权限预检缓存（内存 LRU，最多保留 [MAX] 条，随账号切换 [InfoCache.gen] 自动失效）。
 * 列表渲染通过 [peek] / [isUnplayable] 轻量读取，后台通过 [prefetch] 批量向音源请求 `songPrivileges`。
 */
object TrackPrivilegeCache {
    private const val MAX = 2000
    private const val BATCH = 100

    private val map = LinkedHashMap<String, SongPrivilege>()
    private val inflight = HashSet<String>()
    private var gen = -1

    /** 每次写入新权限后递增，供界面按需重绘不可播状态 */
    var version by mutableIntStateOf(0)
        private set

    private fun checkGenLocked() {
        val g = InfoCache.gen
        if (gen != g) {
            map.clear()
            inflight.clear()
            gen = g
        }
    }

    fun peek(id: String): SongPrivilege? = synchronized(this) {
        checkGenLocked()
        val hit = map.remove(id) ?: return null
        map[id] = hit
        hit
    }

    fun isUnplayable(id: String): Boolean = peek(id)?.playable == false

    fun putAll(items: Map<String, SongPrivilege>) {
        if (items.isEmpty()) return
        synchronized(this) {
            checkGenLocked()
            items.forEach { (k, v) ->
                map.remove(k)
                map[k] = v
            }
            while (map.size > MAX) {
                val first = map.keys.firstOrNull() ?: break
                map.remove(first)
            }
        }
        version++
    }

    fun clear() {
        synchronized(this) {
            map.clear()
            inflight.clear()
            gen = InfoCache.gen
        }
        version++
    }

    /** 后台批量预检曲目权限；自动跳过本地曲目、已缓存曲目以及不支持 `songPrivileges` 的音源 */
    suspend fun prefetch(ids: List<String>) {
        if (ids.isEmpty()) return
        val pending = synchronized(this) {
            checkGenLocked()
            ids.asSequence()
                .filter { Plugins.isPlugin(it) }
                .distinct()
                .filter { it !in map && it !in inflight }
                .filter { Plugins.ofOrNull(it)?.has("songPrivileges") == true }
                .toList()
                .also { inflight.addAll(it) }
        }
        if (pending.isEmpty()) return
        try {
            withContext(Dispatchers.IO) {
                for (chunk in pending.chunked(BATCH)) {
                    val fetched = runCatching { SourceApi.songPrivileges(chunk) }.getOrNull().orEmpty()
                    if (fetched.isNotEmpty()) putAll(fetched)
                }
            }
        } finally {
            synchronized(this) { inflight.removeAll(pending.toSet()) }
        }
    }
}
