package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * 歌手头像地址缓存：「选择歌手」弹窗这种只要一张小头像的地方用，不用每次打开都去请求歌手详情。
 * - 内存里记本次运行查过的；磁盘（prefs「artistPics」）记「时间|地址」，重开应用也不用再请求
 * - 歌手页、搜索结果、相似歌手等已经拿到头像的地方顺手记进来（只记内存，不写盘）
 * - 同一位歌手同时只发一次请求；查不到 / 插件没给头像记成空串，一天后再试；请求失败只在内存里记 10 分钟
 * - 磁盘最多记 [max] 位，超出时删掉最早记的
 */
object ArtistPics {
    /** 磁盘最多记几位（测试里调小） */
    internal var max = 400
    private const val NONE_TTL = 24 * 3600_000L
    private const val FAIL_TTL = 10 * 60_000L

    private class Hit(val url: String, val at: Long, val failed: Boolean = false)

    private val mem = HashMap<String, Hit>()
    private val inflight = HashMap<String, Deferred<String>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val kv get() = Plat.prefs("artistPics")

    /** 取头像的方式：默认请求插件的歌手详情；测试里换掉 */
    internal var fetch: suspend (String) -> String? = { SourceApi.artist(it).pic }
    internal var now: () -> Long = { System.currentTimeMillis() }

    /** 只有插件音源的歌手能查；本地 / WebDAV 的歌没有歌手详情 */
    private fun canFetch(id: String) = id.isNotEmpty() && id != "0" && Plugins.isPlugin(id)

    private fun fresh(h: Hit): Boolean = when {
        h.failed -> now() - h.at < FAIL_TTL
        h.url.isEmpty() -> now() - h.at < NONE_TTL
        else -> true
    }

    /** 已知的头像：地址 / 空串（确定没有）/ null（还不知道，需要 [get]） */
    fun peek(id: String): String? {
        if (!canFetch(id)) return ""
        synchronized(this) { mem[id]?.let { return if (fresh(it)) it.url else null } }
        val saved = runCatching { kv.getString(id, null) }.getOrNull() ?: return null
        val cut = saved.indexOf('|'); if (cut <= 0) return null
        val h = Hit(saved.substring(cut + 1), saved.substring(0, cut).toLongOrNull() ?: return null)
        synchronized(this) { mem[id] = h }
        return if (fresh(h)) h.url else null
    }

    /**
     * 拿头像地址，没有头像返回空串。同一位歌手并发调用只请求一次；
     * 请求放在后台跑，弹窗关掉（调用方被取消）也会跑完记进缓存，下次打开直接用
     */
    suspend fun get(id: String): String {
        peek(id)?.let { return it }
        val d = synchronized(this) {
            inflight[id] ?: scope.async {
                val url = try { fetch(id).orEmpty().also { save(id, it) } }
                    catch (e: Exception) { synchronized(this@ArtistPics) { mem[id] = Hit("", now(), failed = true) }; "" }
                synchronized(this@ArtistPics) { inflight.remove(id) }
                url
            }.also { inflight[id] = it }
        }
        return d.await()
    }

    /** 别处已经拿到的头像（歌手页、歌手列表）：只记内存 */
    fun note(id: String, pic: String?) {
        if (pic.isNullOrEmpty() || !canFetch(id)) return
        synchronized(this) { if (mem.size > 3000) mem.clear(); mem[id] = Hit(pic, now()) }
    }

    private fun save(id: String, url: String) {
        val t = now()
        synchronized(this) { mem[id] = Hit(url, t) }
        runCatching {
            val k = kv
            k.edit().putString(id, "$t|$url").apply()
            val all = k.all()
            if (all.size > max) {
                val old = all.entries.sortedBy { (it.value as? String)?.substringBefore('|')?.toLongOrNull() ?: 0L }.take(all.size - max)
                k.edit().apply { old.forEach { remove(it.key) } }.apply()
            }
        }
    }

    /** 测试用：只清内存，模拟重开应用 */
    internal fun forgetMemory() = synchronized(this) { mem.clear() }

    /** 测试用：清空内存和磁盘 */
    internal fun reset() {
        synchronized(this) { mem.clear(); inflight.clear() }
        runCatching { kv.edit().clear().apply() }
    }
}
