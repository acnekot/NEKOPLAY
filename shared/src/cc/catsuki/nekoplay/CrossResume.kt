package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
    val updatedAt: Long,
) {
    val isMobile: Boolean get() = platform == "android" || platform == "ios"
}

/**
 * 跨端续播：复用现有 WebDAV / 备份服务器通道读写 nekoplay-handoff.json，
 * 按设备独立控制是否允许接收该设备的续播进度（不触碰局域网投放 LanCast）。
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

    val devices = MutableStateFlow<List<HandoffDevice>>(emptyList())
    val candidate = MutableStateFlow<HandoffDevice?>(null)

    private var localUpdatedAt = 0L
    private var dismissedKey = ""

    val configured: Boolean get() = Backup.url.trim().startsWith("http")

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
        dismissedKey = "${cur.id}:${cur.updatedAt}"
        candidate.value = null
    }

    fun resumeFrom(dev: HandoffDevice) {
        val t = dev.track ?: return
        dismissedKey = "${dev.id}:${dev.updatedAt}"
        candidate.value = null
        localUpdatedAt = System.currentTimeMillis()
        Ctl.playList(listOf(t), 0)
        if (dev.posMs > 0L) Engine.seek(dev.posMs)
    }

    private fun handoffUrl(): String = Backup.url.trim().trimEnd('/') + "/nekoplay-handoff.json"

    private fun buildReq(url: String): Request.Builder = Request.Builder().url(url).apply {
        if (Backup.token.isNotEmpty()) header("Authorization", "Bearer ${Backup.token}")
        else if (Backup.user.isNotEmpty()) header("Authorization", Credentials.basic(Backup.user, Backup.pass, Charsets.UTF_8))
    }

    suspend fun syncNow(): Boolean {
        ensureLoaded()
        if (!configured) return false
        syncing = true
        lastError = null
        return try {
            val remoteList = withContext(Dispatchers.IO) {
                val url = handoffUrl()
                val existing = runCatching {
                    SourceApi.http.newCall(buildReq(url).get().build()).execute().use { r ->
                        if (r.isSuccessful) decodeState(r.body?.string() ?: "{}") else emptyMap()
                    }
                }.getOrDefault(emptyMap()).toMutableMap()

                val selfId = deviceId()
                val curTrack = Engine.state.value.current
                if (curTrack != null) {
                    val now = System.currentTimeMillis()
                    localUpdatedAt = now
                    existing[selfId] = HandoffDevice(
                        id = selfId,
                        name = Plat.impl.deviceName().ifBlank { Plat.impl.name },
                        platform = Plat.impl.name,
                        track = curTrack,
                        posMs = Engine.position.value,
                        playing = Engine.state.value.playing,
                        updatedAt = now,
                    )
                    val body = encodeState(existing).toRequestBody("application/json".toMediaType())
                    SourceApi.http.newCall(buildReq(url).put(body).build()).execute().use { }
                }
                existing.values.filter { it.id != selfId }.sortedByDescending { it.updatedAt }
            }
            devices.value = remoteList
            recomputeCandidate()
            true
        } catch (e: Exception) {
            lastError = e.message
            false
        } finally {
            syncing = false
        }
    }

    private fun recomputeCandidate() {
        candidate.value = pickCandidate(
            selfId = deviceId(),
            list = devices.value,
            disabled = disabledIds,
            dismissedKey = dismissedKey,
            localUpdatedAt = localUpdatedAt,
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
            if (d.track != null) o.put("track", d.track.toJson())
            arr.put(o)
        }
        return JSONObject().put("devices", arr).toString()
    }

    fun decodeState(text: String): Map<String, HandoffDevice> = runCatching {
        val root = JSONObject(text)
        val arr = root.optJSONArray("devices") ?: return emptyMap()
        val out = LinkedHashMap<String, HandoffDevice>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            val track = o.optJSONObject("track")?.let { Track.fromJson(it) }
            out[id] = HandoffDevice(
                id = id,
                name = o.optString("name", id),
                platform = o.optString("platform", "desktop"),
                track = track,
                posMs = o.optLong("posMs", 0L).coerceAtLeast(0L),
                playing = o.optBoolean("playing", false),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }
        out
    }.getOrDefault(emptyMap())

    fun pickCandidate(
        selfId: String,
        list: List<HandoffDevice>,
        disabled: Set<String>,
        dismissedKey: String,
        localUpdatedAt: Long,
    ): HandoffDevice? = list
        .filter { it.id != selfId && it.id !in disabled && it.track != null && it.updatedAt > localUpdatedAt }
        .filter { "${it.id}:${it.updatedAt}" != dismissedKey }
        .maxByOrNull { it.updatedAt }
}
