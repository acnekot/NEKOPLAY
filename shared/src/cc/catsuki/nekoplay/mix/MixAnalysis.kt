package cc.catsuki.nekoplay.mix

import androidx.compose.runtime.mutableStateMapOf
import cc.catsuki.nekoplay.*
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
    /** 解码很吃 CPU：同一时间最多分析两首（打开过渡编辑页时上下两首一起算，不用排队等） */
    private val gate = Semaphore(2)

    private fun file(id: String) = File(Plat.impl.filesDir, "mix/${Hash.md5(id)}.bin")

    /** 磁盘上也没有的（过渡每帧都会问，不能每次都读盘） */
    private val missing = HashSet<String>()

    internal fun migrateLocalIds(ids: Map<String, String>) {
        for (old in mem.keys.toList()) {
            val new = ids[old] ?: continue
            mem.remove(old)?.let { mem.getOrPut(new) { it } }
        }
        missing.removeAll(ids.values.toSet())
        scope.launch {
            if (!File(Plat.impl.filesDir, "mix").exists()) return@launch
            for ((old, new) in ids) {
                val src = file(old)
                if (src.exists() && !file(new).exists()) src.renameTo(file(new))
            }
        }
    }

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
        t.src?.let {
            val url = when {
                it.startsWith("dav:") -> DavMusic.playUrl(it)
                it.startsWith("cd:") -> runCatching { cc.catsuki.nekoplay.CdLib.playUrl(it) }.getOrNull() ?: return null
                else -> it
            }
            return url to "loc_${t.id}"
        }
        Downloads.file(t.id)?.let { return it.toURI().toString() to "dl_${t.id}" }
        val hit = EngineCache.cachedLevel(t.id, Engine.q, Plat.impl.audio, Plat.prefs("ui"))
        if (hit != null && !Plat.isDesktop) return null to EngineCache.key(t.id, hit.first)
        val r = runCatching { SourcePlayback.resolve(t.id, Engine.q, MediaPurpose.PRELOAD) }.getOrNull() ?: return null
        if (r.restricted || r.borrowed != null) return null
        val st = r.stream ?: return null
        if (st.trial != null) return null
        return st.url to EngineCache.key(t.id, st.level)
    }

    /** 大端定长头 + 四段波形；不用 DataOutputStream，iOS 上也能编译 */
    internal fun write(f: File, a: TrackAnalysis) {
        f.parentFile?.mkdirs()
        val n = a.amp.size
        val b = ByteArray(HEAD + 4 * n)
        var p = 0
        fun i32(v: Int) { for (k in 3 downTo 0) b[p++] = (v ushr (8 * k)).toByte() }
        fun i64(v: Long) { for (k in 7 downTo 0) b[p++] = (v ushr (8 * k)).toByte() }
        i32(VERSION); i64(a.durationMs); i32(a.bpm.toRawBits()); i64(a.downbeatMs); i32(a.key)
        i64(a.soundStartMs); i64(a.soundEndMs); i32(a.blockMs.toRawBits()); i32(n)
        for (arr in arrayOf(a.amp, a.lo, a.mid, a.hi)) { arr.copyInto(b, p, 0, n); p += n }
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(b)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    internal fun read(f: File): TrackAnalysis? {
        if (!f.exists()) return null
        val b = f.readBytes()
        if (b.size < HEAD) return null
        var p = 0
        fun i32(): Int { var v = 0; repeat(4) { v = (v shl 8) or (b[p++].toInt() and 0xff) }; return v }
        fun i64(): Long { var v = 0L; repeat(8) { v = (v shl 8) or (b[p++].toLong() and 0xff) }; return v }
        if (i32() != VERSION) return null
        val dur = i64(); val bpm = Float.fromBits(i32()); val db = i64(); val key = i32()
        val s0 = i64(); val s1 = i64(); val bm = Float.fromBits(i32()); val n = i32()
        if (n !in 0..200_000 || b.size < HEAD + 4 * n) return null
        fun arr() = b.copyOfRange(p, p + n).also { p += n }
        return TrackAnalysis(dur, bpm, db, key, s0, s1, bm, arr(), arr(), arr(), arr())
    }
    private const val HEAD = 4 + 8 + 4 + 8 + 4 + 8 + 8 + 4 + 4
}
