package cc.catsuki.nekoplay

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 一段副歌的起止（毫秒）；只知道起点时 [end] 等于 [start] */
data class ChorusSpan(val start: Long, val end: Long)

/** 副歌标记（设置 → 尝鲜功能 → 副歌标记）：起止从音源插件的 songChorus 来，记在内存里，同一首歌只问一次 */
object Chorus {
    const val LAB = "chorus"
    /** 只显示起点：终点和中间那段都不画，拖动也只吸附起点 */
    const val START_ONLY = "chorus.start"
    private const val KEEP = 60
    private val lock = Mutex()
    private val cache = LinkedHashMap<String, List<ChorusSpan>>()

    fun peek(id: String): List<ChorusSpan> = synchronized(cache) { cache[id] }.orEmpty()

    /** 没有副歌资料、音源不支持都是空的；网络出错不记，下次播到再问 */
    suspend fun of(id: String): List<ChorusSpan> = lock.withLock {
        synchronized(cache) { cache[id] }?.let { return@withLock it }
        val l = SourceApi.songChorus(id)
        synchronized(cache) {
            cache[id] = l
            while (cache.size > KEEP) cache.remove(cache.keys.first())
        }
        l
    }

    internal fun clear() = synchronized(cache) { cache.clear() }

    /** 副歌在进度条上的位置（0..1）；超出歌长的不画，[startOnly] 时终点等于起点 */
    fun marks(spans: List<ChorusSpan>, durMs: Long, startOnly: Boolean = false): List<Pair<Float, Float>> =
        if (durMs <= 1) emptyList() else spans.filter { it.start in 0 until durMs }.map { s ->
            s.start.toFloat() / durMs to (if (startOnly) s.start else maxOf(s.start, s.end)).coerceAtMost(durMs).toFloat() / durMs
        }
}
