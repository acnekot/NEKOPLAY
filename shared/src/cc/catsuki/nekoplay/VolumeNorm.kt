package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 音量均衡（响度归一化）：
 * 针对歌曲与播客分别提供开关；基于 RMS 响度与峰值防削波估算曲目级增益（目标约 -14 dBFS），
 * 缓存到本地 loudness_cache.json，并与用户音量 / 淡入淡出叠加生效，不改变界面音量条位置。
 */
object VolumeNorm {
    private val kv by lazy { Plat.prefs("ui") }
    private val file by lazy { File(Plat.impl.filesDir, "loudness_cache.json") }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var loaded = false
    private var cacheLoaded = false
    private val cache = LinkedHashMap<String, Float>()
    private var analyzeJob: Job? = null
    private var currentTrack: Track? = null

    /** 目标 RMS（约 -14 dBFS），允许增益范围 [-9 dB, +6 dB] */
    const val TARGET_RMS = 0.20f
    const val MIN_GAIN = 0.355f
    const val MAX_GAIN = 1.995f
    const val PEAK_CEILING = 0.98f

    var songOn by mutableStateOf(false)
        private set
    var podcastOn by mutableStateOf(true)
        private set
    var activeGain by mutableFloatStateOf(1f)
        private set

    var onGainChanged: () -> Unit = {}

    val anyOn: Boolean
        get() {
            ensureLoaded()
            return songOn || podcastOn
        }

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        songOn = kv.getBoolean("vnorm_song", false)
        podcastOn = kv.getBoolean("vnorm_podcast", true)
    }

    private fun ensureCacheLoaded() {
        if (cacheLoaded) return
        cacheLoaded = true
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            for (k in o.keys().asSequence()) {
                val g = o.optDouble(k, 1.0).toFloat()
                if (!g.isNaN() && g in MIN_GAIN..MAX_GAIN) cache[k] = g
            }
        }.logFailure("VolumeNorm.loadCache")
    }

    private fun persistCache() {
        val snap = synchronized(this) {
            JSONObject().apply {
                for ((k, v) in cache) put(k, v.toDouble())
            }.toString()
        }
        val ver = nextWriteVersion()
        io.launch { runCatching { file.writeTextAtomicIfNewer(ver, snap) }.logFailure("VolumeNorm.saveCache") }
    }

    fun setSong(on: Boolean) {
        ensureLoaded()
        songOn = on
        kv.edit().putBoolean("vnorm_song", on).apply()
        refreshCurrent()
    }

    fun setPodcast(on: Boolean) {
        ensureLoaded()
        podcastOn = on
        kv.edit().putBoolean("vnorm_podcast", on).apply()
        refreshCurrent()
    }

    fun isPodcast(t: Track): Boolean =
        t.id.startsWith("dj:") ||
            t.id.startsWith("radio:") ||
            t.album.contains("播客") ||
            t.album.contains("电台")

    fun enabledFor(t: Track): Boolean {
        ensureLoaded()
        return if (isPodcast(t)) podcastOn else songOn
    }

    /** 根据单声道 PCM（-1..1）估算归一化增益，带峰值防削波限制 */
    fun analyzePcm(samples: FloatArray): Float {
        if (samples.isEmpty()) return 1f
        var sumSq = 0.0
        var peak = 0f
        for (s in samples) {
            val a = abs(s)
            if (a > peak) peak = a
            sumSq += s.toDouble() * s.toDouble()
        }
        val rms = sqrt(sumSq / samples.size).toFloat()
        if (rms < 0.002f || peak < 0.002f) return 1f
        var gain = (TARGET_RMS / rms).coerceIn(MIN_GAIN, MAX_GAIN)
        if (peak * gain > PEAK_CEILING) {
            gain = (PEAK_CEILING / peak).coerceAtLeast(MIN_GAIN)
        }
        return gain
    }

    fun cachedGain(trackId: String): Float? = synchronized(this) {
        ensureCacheLoaded()
        cache[trackId]
    }

    @Synchronized internal fun migrateLocalIds(ids: LocalIds) {
        ensureCacheLoaded()
        currentTrack = currentTrack?.let(ids::track)
        var changed = false
        for (old in cache.keys.toList()) {
            val new = ids.id(old)
            if (old != new) {
                cache.remove(old)?.let { cache.getOrPut(new) { it } }
                changed = true
            }
        }
        if (changed) persistCache()
    }

    private fun saveGain(trackId: String, gain: Float) {
        synchronized(this) {
            ensureCacheLoaded()
            cache[trackId] = gain
            while (cache.size > 1500) {
                val first = cache.keys.firstOrNull() ?: break
                cache.remove(first)
            }
        }
        persistCache()
    }

    fun onTrackLoaded(track: Track, url: String?, cacheKey: String) {
        currentTrack = track
        analyzeJob?.cancel()
        if (!enabledFor(track)) {
            updateGain(1f)
            return
        }
        val hit = cachedGain(track.id)
        if (hit != null) {
            updateGain(hit)
            return
        }
        updateGain(1f)
        analyzeJob = io.launch {
            val pcm = runCatching { Plat.impl.decodeMono(url, cacheKey, 16_000, 45_000L) }.getOrNull() ?: return@launch
            val gain = analyzePcm(pcm)
            saveGain(track.id, gain)
            if (currentTrack?.id == track.id && enabledFor(track)) {
                updateGain(gain)
            }
        }
    }

    fun refreshCurrent() {
        val t = currentTrack
        if (t == null || !enabledFor(t)) {
            updateGain(1f)
            return
        }
        updateGain(cachedGain(t.id) ?: 1f)
    }

    fun effectiveVolume(userVol: Float): Float = (userVol * activeGain).coerceIn(0f, 1f)

    private fun updateGain(gain: Float) {
        if (activeGain != gain) {
            activeGain = gain
            onGainChanged()
        }
    }
}
