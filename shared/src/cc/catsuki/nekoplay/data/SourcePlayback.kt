package cc.catsuki.nekoplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal enum class MediaPurpose { PLAYBACK, PRELOAD, DOWNLOAD }

internal object SourcePlayback {
    data class Borrowed(val source: JsSource, val slot: String, val lease: SourceSessions.Lease, val badge: String) {
        fun current() = SourceSessions.current(source, slot, lease)
        fun use(action: () -> Unit) = SourceSessions.use(source, slot, lease, action)
    }

    data class Result(
        val stream: Stream?, val error: String, val restricted: Boolean = false,
        val borrowed: Borrowed? = null, val fallback: Result? = null,
    ) {
        fun requireStream() = stream ?: throw SourceError(error)
    }

    private data class Key(val source: JsSource, val id: String, val quality: Int, val purpose: MediaPurpose?)
    private data class Cached(val result: JSONObject, val at: Long)
    private val cache = mutableMapOf<Key, Cached>()
    private val lock = Mutex()
    private const val TTL = 8 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pending = mutableMapOf<Key, Deferred<JSONObject>>()

    suspend fun forget(id: String) = lock.withLock {
        cache.keys.removeAll { it.id == id }
        // 旧请求仍可交付给已有调用者，但不能再命中或回填缓存。
        pending.keys.removeAll { it.id == id }
    }

    private suspend fun primary(source: JsSource, id: String, quality: Int, purpose: MediaPurpose, slot: String?): JSONObject {
        val key = Key(source, id, quality, purpose.takeIf { slot != null })
        val request = lock.withLock {
            cache[key]?.takeIf { System.currentTimeMillis() - it.at < TTL }?.let { return it.result }
            pending[key]?.let { return@withLock it }
            // 单个等待者取消不应取消其他人共用的取址。独立会话借用仍在 primary 之后逐次校验。
            lateinit var task: Deferred<JSONObject>
            task = scope.async(start = CoroutineStart.LAZY) {
                try {
                    val result = if (slot == null) source.call("stream", Plugins.raw(id), quality)
                        else source.call("stream", Plugins.raw(id), quality, JSONObject().put("purpose", purpose.name.lowercase()))
                    val json = result as? JSONObject ?: JSONObject()
                    if (json.optString("url").isNotEmpty() && json.optString("restriction").isEmpty()) lock.withLock {
                        if (pending[key] === task) {
                            val now = System.currentTimeMillis()
                            cache.entries.removeAll { now - it.value.at >= TTL }
                            cache[key] = Cached(json, now)
                        }
                    }
                    json
                } finally {
                    lock.withLock { if (pending[key] === task) pending.remove(key) }
                }
            }
            pending[key] = task
            task
        }
        return request.await()
    }

    private fun stream(json: JSONObject): Stream? {
        val url = json.optString("url").takeIf { it.isNotBlank() } ?: return null
        val trial = if (json.optBoolean("trial")) json.optString("message").ifEmpty { "当前只能放试听片段" } else null
        val format = json.optString("ext").ifEmpty { url.substringBefore('?').substringAfterLast('.', "mp3") }
        return Stream(url, format, json.optInt("kbps"), json.optString("level", "standard"), trial)
    }

    suspend fun resolve(id: String, quality: Int, purpose: MediaPurpose): Result {
        val source = Plugins.of(id)
        val slot = SourceSessions.slot(source)
        val primary = primary(source, id, quality, purpose, slot)
        val stream = stream(primary)
        val error = primary.optString("error").ifEmpty { "插件没有给出播放地址" }
        val restriction = primary.optString("restriction")
        val vip = restriction == "vip" && (stream == null || stream.trial != null)
        // 完整、但比要的音质低，音源说独立会话可能给得更好。预加载时先按受限算，到播放时再取，免得接上的是低的那份；
        // 播放时借不到就照常放手上这份，也照常缓存
        val lower = restriction == "quality" && stream != null && stream.trial == null &&
            (purpose == MediaPurpose.PLAYBACK || (purpose == MediaPurpose.PRELOAD && slot != null && ready(source, slot)))
        val eligibleSlot = slot?.takeIf { vip || lower }
        // 试听片段一律算受限：不缓存、不预先接上、不能下载，免得以后被当成整首
        val base = Result(stream, error, stream?.trial != null || (eligibleSlot != null && (vip || purpose == MediaPurpose.PRELOAD)))
        if (purpose != MediaPurpose.PLAYBACK || eligibleSlot == null || !source.has("resolvePlayback")) return base
        return borrow(source, eligibleSlot, id, quality, primary, base)
    }

    private suspend fun ready(source: JsSource, slot: String): Boolean =
        try { SourceSessions.snapshot(source, slot).credential != null }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }

    private suspend fun borrow(source: JsSource, slot: String, id: String, quality: Int, primary: JSONObject, base: Result): Result {
        val session = try { SourceSessions.snapshot(source, slot) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { return base.withMessage("暂时无法读取独立播放会话") }
        val credential = session.credential ?: return if (session.status == "relogin") base.withMessage("独立播放会话需要重新登录") else base
        val isolated = source.isolatedCopy()
        try {
            val ctx = JSONObject().put("purpose", "playback").put("slot", slot).put("credential", credential)
            val resolved = isolated.call("resolvePlayback", Plugins.raw(id), quality, primary, ctx) as? JSONObject ?: return base
            if (!SourceSessions.current(source, slot, session.lease)) return base
            when (resolved.optString("status")) {
                "relogin" -> if (SourceSessions.expire(source, slot, session.lease)) return base.withMessage("独立播放会话需要重新登录")
                "temporaryError" -> return base.withMessage("独立播放会话暂时不可用")
                "ok" -> {
                    val borrowed = stream(resolved)?.takeIf { it.trial == null && isOnline(it.url) } ?: return base
                    val badge = resolved.optString("badge").trim().take(40).ifEmpty { "借用 VIP" }
                    return Result(borrowed, base.error, borrowed = Borrowed(source, slot, session.lease, badge), fallback = base)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (SourceSessions.current(source, slot, session.lease)) return base.withMessage("独立播放会话暂时不可用")
        } finally {
            isolated.close()
        }
        return base
    }

    private fun Result.withMessage(message: String) = copy(
        // 手上是完整的就照常放，不能标成试听
        stream = stream?.let { if (it.trial == null) it else it.copy(trial = "${it.trial} · $message") },
        error = message,
    )

    private fun isOnline(url: String) = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
}
