package cc.catsuki.nekoplay.mix

import androidx.compose.runtime.mutableStateMapOf
import cc.catsuki.nekoplay.DavMusic
import cc.catsuki.nekoplay.Downloads
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.EngineCache
import cc.catsuki.nekoplay.Hash
import cc.catsuki.nekoplay.MediaPurpose
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.SourcePlayback
import cc.catsuki.nekoplay.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** 歌曲分析结果：内存里一份（界面跟着刷新），磁盘上一份（每首只分析一次） */
object MixAnalysis {
    private const val VERSION = 1
    /** 最多分析 12 分钟，太长的混音集只看前面 */
    private const val MAX_MS = 12 * 60_000L
    private val mem = mutableStateMapOf<String, TrackAnalysis>()
    /** 正在分析 / 分析失败过的（失败不反复重试，重启后再试） */
    val busy = mutableStateMapOf<String, Boolean>()
    private val failed = HashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 解码很吃 CPU：同一时间只分析一首 */
    private val gate = Semaphore(1)

    private fun file(id: String) = File(Plat.impl.filesDir, "mix/${Hash.md5(id)}.bin")

    /** 磁盘上也没有的（过渡每帧都会问，不能每次都读盘） */
    private val missing = HashSet<String>()

    fun get(id: String): TrackAnalysis? {
        mem[id]?.let { return it }
        if (id in missing) return null
        val r = runCatching { read(file(id)) }.getOrNull()
        if (r == null) missing += id else mem[id] = r
        return r
    }

    /** 只看内存（界面用：读的是快照状态，分析完会自动刷新；读盘交给 [get]） */
    fun peek(id: String): TrackAnalysis? = mem[id]

    /** 直接放一份结果进内存（测试用） */
    internal fun remember(id: String, a: TrackAnalysis) { mem[id] = a; missing -= id }

    /** 后台分析（已有结果或正在分析就不重复） */
    fun request(t: Track, url: String? = null, cacheKey: String? = null) {
        if (mem.containsKey(t.id) || busy[t.id] == true || t.id in failed) return
        busy[t.id] = true
        scope.launch {
            try { ensure(t, url, cacheKey) } finally { busy.remove(t.id) }
        }
    }

    /** 拿到或算出分析结果；平台不能解码、受限的在线流等返回 null */
    suspend fun ensure(t: Track, url: String? = null, cacheKey: String? = null): TrackAnalysis? {
        withContext(Dispatchers.IO) { get(t.id) }?.let { return it }
        if (t.id in failed) return null
        return gate.withPermit {
            mem[t.id]?.let { return@withPermit it }
            val media = if (url != null || cacheKey != null) url to (cacheKey ?: "") else media(t)
            if (media == null) { failed += t.id; return@withPermit null }
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val pcm = Plat.impl.decodeMono(media.first, media.second, MixDsp.SR, MAX_MS) ?: return@runCatching null
                    if (pcm.size < MixDsp.SR * 5) return@runCatching null
                    MixDsp.analyze(pcm).also { a -> runCatching { write(file(t.id), a) } }
                }.getOrNull()
            }
            if (r == null) failed += t.id else mem[t.id] = r
            r
        }
    }

    /** 和 Engine 排下一首同样的取地址顺序：本地文件 → 下载 → 播放缓存 → 在线（受限 / 试听 / 借用的流不分析） */
    private suspend fun media(t: Track): Pair<String?, String>? {
        t.src?.let { return (if (it.startsWith("dav:")) DavMusic.playUrl(it) else it) to "loc_${t.id}" }
        Downloads.file(t.id)?.let { return it.toURI().toString() to "dl_${t.id}" }
        val hit = EngineCache.cachedLevel(t.id, Engine.q, Plat.impl.audio, Plat.prefs("ui"))
        if (hit != null && !Plat.isDesktop) return null to EngineCache.key(t.id, hit.first)
        val r = runCatching { SourcePlayback.resolve(t.id, Engine.q, MediaPurpose.PRELOAD) }.getOrNull() ?: return null
        if (r.restricted || r.borrowed != null) return null
        val st = r.stream ?: return null
        if (st.trial != null) return null
        return st.url to EngineCache.key(t.id, st.level)
    }

    internal fun write(f: File, a: TrackAnalysis) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(VERSION); o.writeLong(a.durationMs); o.writeFloat(a.bpm); o.writeLong(a.downbeatMs); o.writeInt(a.key)
            o.writeLong(a.soundStartMs); o.writeLong(a.soundEndMs); o.writeFloat(a.blockMs); o.writeInt(a.amp.size)
            o.write(a.amp); o.write(a.lo); o.write(a.mid); o.write(a.hi)
        }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    internal fun read(f: File): TrackAnalysis? {
        if (!f.exists()) return null
        DataInputStream(f.inputStream().buffered()).use { i ->
            if (i.readInt() != VERSION) return null
            val dur = i.readLong(); val bpm = i.readFloat(); val db = i.readLong(); val key = i.readInt()
            val s0 = i.readLong(); val s1 = i.readLong(); val bm = i.readFloat(); val n = i.readInt()
            if (n !in 0..200_000) return null
            fun arr() = ByteArray(n).also { i.readFully(it) }
            return TrackAnalysis(dur, bpm, db, key, s0, s1, bm, arr(), arr(), arr(), arr())
        }
    }
}
