package cc.catsuki.nekoplay

import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 跨端续播的远端读写（#366），和播放器、界面无关：测试里两台设备各开一个，连同一个假 WebDAV。
 *
 * - 读失败（断网、服务器报错、文件坏了）直接抛错，绝不拿空记录去覆盖远端；文件不存在（404）才算空。
 * - 每台设备只改自己那条；合并时同一台设备留「播放活动时间」更新的那条，别的设备的记录原样保留。
 * - 服务器给 ETag 时用 If-Match 条件写，被别人抢先写了（412）就重新读、重新合并再写；
 *   不给 ETag 的服务器写完再读一遍，自己那条没在上面（被同时写入盖掉了）就重写。
 * - 本机记录没有新的播放活动、远端也没丢，就只读不写，同步一次不会把本机时间刷成「刚刚」。
 */
class HandoffSync(
    private val http: () -> OkHttpClient,
    private val endpoint: () -> Endpoint?,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val backoffMs: (Int) -> Long = { n -> 200L * (n + 1) + (0..150).random() },
) {
    data class Endpoint(val url: String, val auth: String?)

    class SyncFailed(message: String) : Exception(message)

    data class Result(val devices: Map<String, HandoffDevice>, val wrote: Boolean)

    private data class Remote(val devices: Map<String, HandoffDevice>, val etag: String?, val exists: Boolean)

    /** 上次读到的全部记录：同时写入把别的设备盖掉时，下次本机写的时候顺手补回去 */
    private var known = emptyMap<String, HandoffDevice>()
    private var knownUrl = ""

    /**
     * 读远端，必要时把 [self] 写上去。[self] 为 null 时只读。
     * 返回合并后的全部记录（含本机）。任何读写失败都抛 [SyncFailed]，远端保持原样。
     */
    suspend fun sync(self: HandoffDevice?): Result {
        val ep = endpoint() ?: throw SyncFailed("没有配置 WebDAV")
        if (ep.url != knownUrl) { known = emptyMap(); knownUrl = ep.url }
        var wrote = false
        repeat(ATTEMPTS) { attempt ->
            val remote = read(ep)
            val merged = merge(known, remote.devices)
            if (self == null || !needsWrite(self, remote.devices[self.id])) {
                known = merged
                return Result(merged, wrote)
            }
            val now = clock()
            val out = prune(merged + (self.id to self.copy(syncedAt = now)), now, keepId = self.id)
            // 最后一次不带条件：碰上不认 If-Match 的服务器也能写进去，写完照样核对
            val conditional = attempt < ATTEMPTS - 1
            when (write(ep, out, remote, conditional)) {
                WriteOutcome.CONFLICT -> { delay(backoffMs(attempt)); return@repeat }
                WriteOutcome.OK -> wrote = true
            }
            known = out
            // 带 ETag 的条件写已经保证没盖掉别人；没有 ETag 就读回来看自己那条在不在
            if (remote.etag != null && conditional) return Result(out, true)
            val back = read(ep)
            known = merge(known, back.devices)
            if (!needsWrite(self, back.devices[self.id])) return Result(known, true)
            delay(backoffMs(attempt))
        }
        throw SyncFailed(if (wrote) "和其他设备同时写入，没能确认写上" else "其他设备一直在写，稍后重试")
    }

    private enum class WriteOutcome { OK, CONFLICT }

    private fun req(ep: Endpoint): Request.Builder = Request.Builder().url(ep.url).apply {
        ep.auth?.let { header("Authorization", it) }
        header("Cache-Control", "no-cache")
    }

    private fun read(ep: Endpoint): Remote {
        val call = runCatching { http().newCall(req(ep).get().build()).execute() }
            .getOrElse { throw SyncFailed("连不上服务器：${it.message ?: it.javaClass.simpleName}") }
        return call.use { r ->
            when {
                r.code == 404 -> Remote(emptyMap(), null, exists = false)
                !r.isSuccessful -> throw SyncFailed("读取失败：HTTP ${r.code}")
                else -> {
                    val text = runCatching { r.body?.string() ?: "" }.getOrElse { throw SyncFailed("读取中断：${it.message}") }
                    val map = if (text.isBlank()) emptyMap() else CrossResume.decodeStrict(text) ?: throw SyncFailed("远端续播记录损坏，没有覆盖")
                    Remote(map, r.header("ETag")?.takeIf { it.isNotBlank() }, exists = true)
                }
            }
        }
    }

    private fun write(ep: Endpoint, map: Map<String, HandoffDevice>, base: Remote, conditional: Boolean): WriteOutcome {
        val body = CrossResume.encodeState(map).toRequestBody("application/json".toMediaType())
        val b = req(ep).put(body)
        if (conditional) {
            if (base.etag != null) b.header("If-Match", base.etag)
            else if (!base.exists) b.header("If-None-Match", "*")
        }
        val call = runCatching { http().newCall(b.build()).execute() }
            .getOrElse { throw SyncFailed("上传失败：${it.message ?: it.javaClass.simpleName}") }
        return call.use { r ->
            when {
                r.isSuccessful -> WriteOutcome.OK
                r.code == 412 -> WriteOutcome.CONFLICT
                else -> throw SyncFailed("上传失败：HTTP ${r.code}")
            }
        }
    }

    companion object {
        const val ATTEMPTS = 4
        const val MAX_DEVICES = 10
        const val STALE_MS = 30L * 86_400_000L
        private const val REAL_EPOCH_FLOOR = 1_000_000_000_000L

        /** 本机这条要不要写：远端没有、播放活动更新，或者设备名 / 曲目 / 进度 / 队列 / 模式跟远端不一样 */
        fun needsWrite(self: HandoffDevice, remote: HandoffDevice?): Boolean {
            if (remote == null) return true
            if (self.updatedAt != remote.updatedAt) return self.updatedAt > remote.updatedAt
            return self.name != remote.name ||
                self.posMs != remote.posMs ||
                self.track?.id != remote.track?.id ||
                self.playing != remote.playing ||
                self.mode != remote.mode ||
                self.queueIndex != remote.queueIndex ||
                self.queue.size != remote.queue.size ||
                self.queue.map { it.id } != remote.queue.map { it.id }
        }

        /** 清理超过 30 天未活跃且超过 10 台上限的旧设备记录（保留本机与最新活跃设备） */
        fun prune(map: Map<String, HandoffDevice>, now: Long, keepId: String? = null): Map<String, HandoffDevice> {
            val fresh = map.filterValues { d ->
                d.id == keepId || !(d.updatedAt >= REAL_EPOCH_FLOOR && now >= REAL_EPOCH_FLOOR && now - d.updatedAt > STALE_MS)
            }
            if (fresh.size <= MAX_DEVICES) return fresh
            val sorted = fresh.values.sortedWith(compareByDescending<HandoffDevice> { it.id == keepId }.thenByDescending { it.updatedAt })
            return LinkedHashMap<String, HandoffDevice>().apply { sorted.take(MAX_DEVICES).forEach { put(it.id, it) } }
        }

        /** 同一台设备留播放活动更新的那条（一样新就留后写进文件的）；谁都不删 */
        fun merge(a: Map<String, HandoffDevice>, b: Map<String, HandoffDevice>): Map<String, HandoffDevice> {
            val out = LinkedHashMap(a)
            for ((id, d) in b) {
                val cur = out[id]
                if (cur == null || newer(d, cur)) out[id] = d
            }
            return out
        }

        private fun newer(x: HandoffDevice, y: HandoffDevice): Boolean =
            x.updatedAt > y.updatedAt || (x.updatedAt == y.updatedAt && x.syncedAt >= y.syncedAt)

        internal fun authHeader(token: String, user: String, pass: String): String? = when {
            token.isNotEmpty() -> "Bearer $token"
            user.isNotEmpty() -> okhttp3.Credentials.basic(user, pass, Charsets.UTF_8)
            else -> null
        }
    }
}
