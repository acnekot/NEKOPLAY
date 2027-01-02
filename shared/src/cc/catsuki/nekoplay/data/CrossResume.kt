package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

data class HandoffDevice(
    val id: String,
    val name: String,
    val platform: String,
    val track: Track?,
    val posMs: Long,
    val playing: Boolean,
    /** 实际播放活动的时间（放、停、切歌、拖进度），续播比的是它 */
    val updatedAt: Long,
    /** 这条写进文件的时间，只用来排查 */
    val syncedAt: Long = 0L,
) {
    val isMobile: Boolean get() = platform == "android" || platform == "ios"
}

/**
 * 跨端续播：复用现有 WebDAV / 备份服务器通道读写 nekoplay-handoff.json，
 * 按设备独立控制是否允许接收该设备的续播进度（不触碰局域网投放 LanCast）。
 *
 * #366 起自动同步：放歌时每 [periodMs] 存一次，暂停、切歌、拖进度、切到后台马上传；
 * 启动、回到前台和闲着时每 [idlePollMs] 拉一次，别的设备有更新就弹续播提示。读写细节见 [HandoffSync]。
 */
object CrossResume {
    private val kv by lazy { Plat.prefs("ui") }
    private var loaded = false

    var disabledIds by mutableStateOf(emptySet<String>())
        private set
    var syncing by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set
    /** 上次同步成功的时间 */
    var lastSyncAt by mutableLongStateOf(0L)
        private set

    val devices = MutableStateFlow<List<HandoffDevice>>(emptyList())
    val candidate = MutableStateFlow<HandoffDevice?>(null)

    /** 本机最后一次真正在放 / 被操作的时间（存起来，重启后只恢复了旧曲目不算新活动） */
    private var localActiveAt = 0L
    private var savedActiveAt = 0L
    private var dismissedKey = ""

    @Volatile internal var periodMs = 30_000L
    @Volatile internal var idlePollMs = 120_000L
    @Volatile internal var debounceMs = 1_500L
    @Volatile internal var tickMs = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lock = Mutex()
    private var started = false
    private var pending: Job? = null
    private var lastAttemptAt = 0L
    private var failures = 0
    private var retryAt = 0L

    val configured: Boolean get() = Backup.url.trim().startsWith("http")

    private val sync = HandoffSync(
        http = { SourceApi.http },
        endpoint = { if (configured) HandoffSync.Endpoint(handoffUrl(), HandoffSync.authHeader(Backup.token, Backup.user, Backup.pass)) else null },
    )

    fun deviceId(): String {
        val existing = kv.getString("handoff_id", null)
        if (!existing.isNullOrBlank()) return existing
        val gen = (1..16).joinToString("") { Random.nextInt(16).toString(16) }
        kv.edit().putString("handoff_id", gen).apply()
        return gen
    }

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        disabledIds = kv.getStringSet("handoff_disabled", emptySet())?.toSet() ?: emptySet()
        localActiveAt = kv.getLong("handoff_active_at", 0L)
        savedActiveAt = localActiveAt
        dismissedKey = kv.getString("handoff_dismissed", "") ?: ""
    }

    fun isDeviceEnabled(id: String): Boolean {
        ensureLoaded()
        return id !in disabledIds
    }

    fun setDeviceEnabled(id: String, on: Boolean) {
        ensureLoaded()
        val next = if (on) disabledIds - id else disabledIds + id
        disabledIds = next
        kv.edit().putStringSet("handoff_disabled", next).apply()
        recomputeCandidate()
    }

    fun dismissCandidate() {
        val cur = candidate.value ?: return
        dismiss("${cur.id}:${cur.updatedAt}")
        candidate.value = null
    }

    private fun dismiss(key: String) {
        dismissedKey = key
        kv.edit().putString("handoff_dismissed", key).apply()
    }

    fun resumeFrom(dev: HandoffDevice) {
        val t = dev.track ?: return
        dismiss("${dev.id}:${dev.updatedAt}")
        candidate.value = null
        markActive(force = true)
        val target = dev.posMs.coerceAtLeast(0L)
        Ctl.playList(listOf(t), 0)
        if (target > 0L) Engine.seek(target)
        // 打开以后核对一下位置：有的音源打开时会从头放，偏了就再跳一次
        if (target > 0L) scope.launch {
            val ok = withTimeoutOrNull(20_000L) {
                Engine.state.first { Engine.ready && it.current?.id == t.id }
            } ?: return@launch
            if (ok.current?.id == t.id && kotlin.math.abs(Engine.position.value - target) > 3_000L) Engine.seek(target)
        }
        request(debounceMs)
    }

    /** 开始自动同步（主界面调一次；没配置 WebDAV 时只是挂着，配好后下次检查就开始） */
    fun start() {
        if (started) return
        started = true
        ensureLoaded()
        scope.launch { watchPlayback() }
        scope.launch {
            AppLife.foreground.drop(1).collect { front ->
                // 切到后台：把最后的位置传上去；回到前台：看看别的设备有没有新进度
                if (!front && Engine.state.value.playing) markActive(force = true)
                request(0L)
            }
        }
        scope.launch {
            while (true) {
                delay(tickMs)
                tick()
            }
        }
        request(0L)
    }

    private suspend fun watchPlayback() {
        var prev: Pair<String?, Boolean>? = null
        combine(Engine.state.map { it.current?.id to it.playing }.distinctUntilChanged(), Engine.seekRev) { a, b -> a to b }
            .distinctUntilChanged()
            .collect { (cur, rev) ->
                val (id, playing) = cur
                val p = prev
                prev = cur
                if (p == null) { lastRev = rev; return@collect }
                val seeked = rev != lastRev
                lastRev = rev
                val want = Engine.state.value.want
                val changedTrack = id != p.first && id != null && want
                val toggled = id == p.first && id != null && playing != p.second
                if (changedTrack || toggled || (seeked && id != null)) {
                    markActive(force = true)
                    request(debounceMs)
                }
            }
    }

    private var lastRev = 0L

    private fun tick() {
        val now = System.currentTimeMillis()
        val s = Engine.state.value
        if (s.playing && s.current != null) markActive(force = false)
        val due = when {
            lastError != null -> now >= retryAt
            s.playing && s.current != null -> now - lastAttemptAt >= periodMs
            else -> AppLife.foreground.value && now - lastAttemptAt >= idlePollMs
        }
        if (due && pending?.isActive != true) request(0L)
    }

    private fun markActive(force: Boolean) {
        val now = System.currentTimeMillis()
        localActiveAt = now
        if (force || now - savedActiveAt >= periodMs) {
            savedActiveAt = now
            kv.edit().putLong("handoff_active_at", now).apply()
        }
    }

    /** 过 [delayMs] 同步一次；连着来的只留最后一次 */
    private fun request(delayMs: Long) {
        if (!configured) return
        pending?.cancel()
        pending = scope.launch {
            if (delayMs > 0) delay(delayMs)
            runSync()
        }
    }

    private fun self(): HandoffDevice? {
        val cur = Engine.state.value.current ?: return null
        return HandoffDevice(
            id = deviceId(),
            name = Plat.impl.deviceName().ifBlank { Plat.impl.name },
            platform = Plat.impl.name,
            track = cur,
            posMs = Engine.position.value,
            playing = Engine.state.value.playing,
            updatedAt = localActiveAt,
        )
    }

    /** 立即同步一次（设置页的按钮）；返回是否成功 */
    suspend fun syncNow(): Boolean {
        ensureLoaded()
        if (!configured) return false
        return runSync()
    }

    private suspend fun runSync(): Boolean = lock.withLock {
        val now = System.currentTimeMillis()
        lastAttemptAt = now
        if (NetWait.offline) {
            fail("没有网络，联网后自动重试")
            return@withLock false
        }
        syncing = true
        try {
            val me = self()
            val res = withContext(Dispatchers.IO) { sync.sync(me) }
            val selfId = deviceId()
            devices.value = res.devices.values.filter { it.id != selfId }.sortedByDescending { it.updatedAt }
            lastSyncAt = System.currentTimeMillis()
            lastError = null
            failures = 0
            recomputeCandidate()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e.message ?: e.javaClass.simpleName)
            false
        } finally {
            syncing = false
        }
    }

    private fun fail(msg: String) {
        lastError = msg
        failures++
        retryAt = System.currentTimeMillis() + minOf(300_000L, 15_000L shl minOf(failures - 1, 5))
    }

    private fun handoffUrl(): String = Backup.url.trim().trimEnd('/') + "/nekoplay-handoff.json"

    private fun recomputeCandidate() {
        candidate.value = pickCandidate(
            selfId = deviceId(),
            list = devices.value,
            disabled = disabledIds,
            dismissedKey = dismissedKey,
            localUpdatedAt = localActiveAt,
            localTrackId = Engine.state.value.current?.id,
            localPosMs = Engine.position.value,
        )
    }

    fun encodeState(map: Map<String, HandoffDevice>): String {
        val arr = JSONArray()
        for (d in map.values) {
            val o = JSONObject()
                .put("id", d.id)
                .put("name", d.name)
                .put("platform", d.platform)
                .put("posMs", d.posMs)
                .put("playing", d.playing)
                .put("updatedAt", d.updatedAt)
                .put("syncedAt", d.syncedAt)
            if (d.track != null) o.put("track", d.track.toJson())
            arr.put(o)
        }
        return JSONObject().put("devices", arr).toString()
    }

    fun decodeState(text: String): Map<String, HandoffDevice> = decodeStrict(text) ?: emptyMap()

    /** 解析失败返回 null（和「文件里一台设备都没有」区分开，坏文件不能当空的覆盖掉） */
    fun decodeStrict(text: String): Map<String, HandoffDevice>? = runCatching<Map<String, HandoffDevice>> {
        val root = JSONObject(text)
        val arr = root.optJSONArray("devices") ?: return@runCatching emptyMap()
        val out = LinkedHashMap<String, HandoffDevice>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            val track = o.optJSONObject("track")?.let { runCatching { Track.fromJson(it) }.getOrNull() }
            val updated = o.optLong("updatedAt", 0L)
            out[id] = HandoffDevice(
                id = id,
                name = o.optString("name", id),
                platform = o.optString("platform", "desktop"),
                track = track,
                posMs = o.optLong("posMs", 0L).coerceAtLeast(0L),
                playing = o.optBoolean("playing", false),
                updatedAt = updated,
                syncedAt = o.optLong("syncedAt", updated),
            )
        }
        out
    }.getOrNull()

    /** 本机正放着同一首、位置差不到这么多，就不提示续播 */
    private const val SAME_SPOT_MS = 5_000L

    fun pickCandidate(
        selfId: String,
        list: List<HandoffDevice>,
        disabled: Set<String>,
        dismissedKey: String,
        localUpdatedAt: Long,
        localTrackId: String? = null,
        localPosMs: Long = 0L,
    ): HandoffDevice? = list
        .filter { it.id != selfId && it.id !in disabled && it.track != null && it.updatedAt > localUpdatedAt }
        .filter { "${it.id}:${it.updatedAt}" != dismissedKey }
        .filter { !(it.track?.id == localTrackId && kotlin.math.abs(it.posMs - localPosMs) < SAME_SPOT_MS) }
        .maxByOrNull { it.updatedAt }
}
