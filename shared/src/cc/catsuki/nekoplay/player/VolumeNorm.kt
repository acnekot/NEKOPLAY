package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.pow

/**
 * 音量均衡（响度标准化）：
 * 整首歌按 EBU R128 / ITU-R BS.1770 测整合响度（[LoudnessMeter]），把每首都拉到 [TARGET_LUFS]；
 * 提升时按峰值封顶（离 0 dBFS 至少留 1 dB），所以不会削波爆音。
 *
 * 增益不乘在播放器音量上：每台播放器打开 / 排下一首时自己来问 [gainDbFor]，在应用内的处理链里生效
 * （安卓音频处理器、桌面 mpv 的 volume-gain），音量 100% 时也能把安静的歌提上去，无缝切歌时在歌与歌的交界处切换。
 * iOS 的系统播放器音量最大只到 1，只能压低，目标相应放低到 -16 LUFS。
 *
 * 测量结果按歌缓存到 loudness_r128.json；下一首在这首刚开始放时就提前测好。
 * 没测过的歌先用同类歌曲增益的中位数开播，测完 1.5 秒内平滑过渡到准确值。
 */
object VolumeNorm {
    private val kv by lazy { Plat.prefs("ui") }
    private val file by lazy { File(Plat.impl.filesDir, "loudness_r128.json") }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val gate = Semaphore(2)

    const val TARGET_LUFS = -14f
    /** iOS 只能压低：目标放低到 -16（和 Apple 的「音量平衡」差不多），需要提升的歌少，歌与歌之间更一致 */
    private val target: Float get() = if (Plat.impl.name == "ios") -16f else TARGET_LUFS
    const val MAX_BOOST_DB = 9f
    const val MAX_CUT_DB = -20f
    /** 提升后峰值不超过 -1 dBFS（分析时的采样率不一定是原始的，峰值可能略低估，多留的这 1 dB 兜住） */
    const val CEILING_DB = -1f
    private const val MAX_MS = 12 * 60_000L
    private const val GLIDE_MS = 1500L

    private class Entry(val lufs: Float, val peakDb: Float, val podcast: Boolean)

    private var loaded = false
    private var cacheLoaded = false
    private val cache = LinkedHashMap<String, Entry>()
    private val jobs = HashMap<String, Job>()
    /** 每首歌最后一次交给播放器的增益（平滑过渡从这里起步） */
    private val sent = LinkedHashMap<String, Float>()
    private var glide: Job? = null
    private var currentTrack: Track? = null
    private var currentMedia: Pair<String?, String>? = null

    var songOn by mutableStateOf(false)
        private set
    var podcastOn by mutableStateOf(true)
        private set
    /** 设置页显示：当前这首测出的响度和调整量（没测完时 null） */
    var currentInfo by mutableStateOf<Pair<Float, Float>?>(null)
        private set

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
        // 旧版按 RMS 估的增益不再用
        runCatching { File(Plat.impl.filesDir, "loudness_cache.json").takeIf { it.exists() }?.delete() }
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

    /** 测出的响度 → 增益（dB）：拉到目标响度，提升受峰值和上限约束 */
    fun gainDb(lufs: Float, peakDb: Float): Float {
        if (lufs.isNaN() || lufs < -70f) return 0f
        var g = target - lufs
        if (g > 0f) g = minOf(g, (CEILING_DB - peakDb).coerceAtLeast(0f), MAX_BOOST_DB)
        return g.coerceAtLeast(MAX_CUT_DB)
    }

    fun linear(db: Float): Float = 10f.pow(db / 20f)

    private fun ensureCacheLoaded() {
        if (cacheLoaded) return
        cacheLoaded = true
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            for (k in o.keys().asSequence()) {
                val a = o.optJSONArray(k) ?: continue
                val l = a.optDouble(0, Double.NaN).toFloat()
                val p = a.optDouble(1, 0.0).toFloat()
                if (!l.isNaN()) cache[k] = Entry(l, p, a.optInt(2, 0) == 1)
            }
        }.logFailure("VolumeNorm.loadCache")
    }

    private fun persistCache() {
        val snap = synchronized(this) {
            JSONObject().apply {
                for ((k, v) in cache) put(k, JSONArray().put(v.lufs.toDouble()).put(v.peakDb.toDouble()).put(if (v.podcast) 1 else 0))
            }.toString()
        }
        val ver = nextWriteVersion()
        io.launch { runCatching { file.writeTextAtomicIfNewer(ver, snap) }.logFailure("VolumeNorm.saveCache") }
    }

    fun measured(trackId: String): LoudnessResult? = synchronized(this) {
        ensureCacheLoaded()
        cache[trackId]?.let { LoudnessResult(it.lufs, it.peakDb) }
    }

    /** 没测过的歌先用的增益：同类歌曲测过的增益取中位数（测过的太少时用经验值） */
    private fun guessDb(podcast: Boolean): Float {
        val gs = synchronized(this) {
            ensureCacheLoaded()
            cache.values.toList().asReversed().asSequence().filter { it.podcast == podcast }.take(200).map { gainDb(it.lufs, it.peakDb) }.toMutableList()
        }
        if (gs.size < 5) return if (podcast) 0f else -5f
        gs.sort()
        return gs[gs.size / 2]
    }

    private fun wantDb(t: Track): Float {
        if (!enabledFor(t)) return 0f
        val m = measured(t.id) ?: return guessDb(isPodcast(t))
        return gainDb(m.lufs, m.peakDb)
    }

    /** 播放器打开 / 排下一首时来问这首该用多少增益（dB）；问过的值记下来，之后改动从这里平滑过渡 */
    fun gainDbFor(t: Track): Float {
        val g = wantDb(t)
        synchronized(sent) {
            sent.remove(t.id)
            sent[t.id] = g
            while (sent.size > 16) sent.remove(sent.keys.first())
        }
        return g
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

    private fun save(t: Track, r: LoudnessResult) {
        synchronized(this) {
            ensureCacheLoaded()
            cache.remove(t.id)
            cache[t.id] = Entry(r.lufs, r.peakDb, isPodcast(t))
            while (cache.size > 3000) {
                val first = cache.keys.firstOrNull() ?: break
                cache.remove(first)
            }
        }
        persistCache()
    }

    /** 当前这首开始放（打开或无缝接上）：没测过就马上测，播放器手里的值和应有值不一样就平滑过去 */
    fun onTrackLoaded(track: Track, url: String?, cacheKey: String) {
        currentTrack = track
        currentMedia = url to cacheKey
        updateInfo(track)
        sync(track)
        prepare(track, url, cacheKey)
    }

    /** 提前测（下一首）：开着均衡、还没测过、没在测时才开工 */
    fun prepare(track: Track, url: String?, cacheKey: String) {
        if (!enabledFor(track) || measured(track.id) != null) return
        synchronized(jobs) {
            if (jobs[track.id]?.isActive == true) return
            jobs[track.id] = io.launch { analyze(track, url, cacheKey) }
            if (jobs.size > 8) jobs.entries.removeAll { !it.value.isActive }
        }
    }

    private suspend fun analyze(track: Track, url: String?, cacheKey: String) {
        // iOS 要等整首下载进缓存才能读，读不到就过一会儿再试（只为正在放 / 排着的歌重试）
        repeat(6) { attempt ->
            val r = gate.withPermit {
                val m = LoudnessMeter()
                val ok = runCatching { Plat.impl.decodePcm(url, cacheKey, MAX_MS, m) }.logFailure("VolumeNorm.decode").getOrDefault(false)
                if (ok) m.result() else null
            }
            if (r != null) {
                save(track, r)
                main.launch {
                    if (currentTrack?.id == track.id) updateInfo(track)
                    sync(track)
                }
                return
            }
            if (attempt == 5 || !stillWanted(track)) return
            delay(20_000)
        }
    }

    private fun stillWanted(t: Track): Boolean {
        if (currentTrack?.id == t.id) return true
        val s = Engine.state.value
        return s.queue.getOrNull(s.index + 1)?.id == t.id
    }

    /** 开关切换后：正在放的这首平滑过渡到新的增益（刚打开、还没测过的马上测），排着的下一首也改 */
    fun refreshCurrent() {
        val t = currentTrack ?: return
        updateInfo(t)
        sync(t)
        currentMedia?.let { (u, k) -> prepare(t, u, k) }
        val s = Engine.state.value
        s.queue.getOrNull(s.index + 1)?.takeIf { it.id != t.id }?.let(::sync)
    }

    private fun updateInfo(t: Track) {
        val m = measured(t.id)
        currentInfo = if (m != null && enabledFor(t)) m.lufs to gainDb(m.lufs, m.peakDb) else null
    }

    /** 播放器手里这首的增益和应有值不一样：正在放的这首 1.5 秒内平滑过渡，排着的下一首直接改 */
    private fun sync(t: Track) {
        val want = wantDb(t)
        val from = synchronized(sent) { sent[t.id] } ?: run {
            synchronized(sent) { sent[t.id] = want }
            Plat.impl.audio.setNormGain(t.id, want)
            return
        }
        if (kotlin.math.abs(from - want) < 0.05f) return
        synchronized(sent) { sent[t.id] = want }
        if (currentTrack?.id != t.id) {
            Plat.impl.audio.setNormGain(t.id, want)
            return
        }
        glide?.cancel()
        glide = main.launch {
            val steps = (GLIDE_MS / 50).toInt()
            for (i in 1..steps) {
                val x = i.toFloat() / steps
                val e = x * x * (3 - 2 * x)
                Plat.impl.audio.setNormGain(t.id, from + (want - from) * e)
                delay(50)
            }
        }
    }
}
