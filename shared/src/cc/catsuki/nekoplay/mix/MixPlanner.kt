package cc.catsuki.nekoplay.mix

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cc.catsuki.nekoplay.*
import cc.catsuki.nekoplay.KV
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.Track
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

/** 某两首歌之间单独保存的过渡（编辑页「保存」） */
data class MixPair(val style: MixStyle, val outStart: Long? = null, val inStart: Long? = null) {
    fun json(): JSONObject = JSONObject().put("s", style.json()).apply { outStart?.let { put("o", it) }; inStart?.let { put("i", it) } }
    companion object {
        fun from(o: JSONObject?): MixPair? {
            val s = MixStyle.from(o?.optJSONObject("s")) ?: return null
            return MixPair(s, o!!.optLong("o", -1).takeIf { it >= 0 }, o.optLong("i", -1).takeIf { it >= 0 })
        }
    }
}

/** 混音过渡的开关、默认风格、逐对设置，以及「这一段过渡具体从哪到哪」的计算 */
object MixPlanner {
    private var kv: KV? = null
    private val prefs: KV get() = kv ?: Plat.prefs("mix").also { kv = it }
    /** 总开关（默认关：和以前一样一首放完再放下一首） */
    var on by mutableStateOf(false); private set
    /** 没单独设置的歌之间用的风格 */
    var style by mutableStateOf(MixStyle()); private set
    /** 逐对设置变了就加一：已经排好的过渡要重算 */
    var rev by mutableIntStateOf(0); private set
    private val pairs = LinkedHashMap<String, MixPair>()

    /** 这台设备能不能做过渡（要两台播放器；iOS 暂不支持） */
    val supported: Boolean get() = Plat.impl.audio is MixAudio
    /** 开着并且这台设备支持 */
    val active: Boolean get() = on && supported

    fun load() {
        on = prefs.getBoolean("on", false)
        style = MixStyle.from(runCatching { JSONObject(prefs.getString("style", "") ?: "") }.getOrNull()) ?: MixStyle()
        pairs.clear()
        runCatching { JSONObject(prefs.getString("pairs", "") ?: "") }.getOrNull()?.let { o ->
            o.keys().forEach { k -> MixPair.from(o.optJSONObject(k))?.let { pairs[k] = it } }
        }
    }
    internal fun migrateLocalIds(ids: LocalIds) {
        val changes = mutableMapOf<Pair<String, String>, MixPair?>()
        for ((k, value) in pairs) {
            val a = k.substringBefore('>'); val b = k.substringAfter('>')
            val next = ids.id(a) to ids.id(b)
            if (a == next.first && b == next.second) continue
            changes[a to b] = null
            if (pair(next.first, next.second) == null) changes[next] = value
        }
        savePairs(changes)
    }

    fun enable(v: Boolean) { on = v; prefs.edit().putBoolean("on", v).apply(); rev++ }
    fun setDefault(s: MixStyle) { style = s; prefs.edit().putString("style", s.json().toString()).apply(); rev++ }

    private fun key(outId: String, inId: String) = "$outId>$inId"
    fun pair(outId: String, inId: String): MixPair? = pairs[key(outId, inId)]
    fun savePair(outId: String, inId: String, p: MixPair?) = savePairs(mapOf((outId to inId) to p))
    /** 一次存好几段（整单套用、导入预设），只写一次盘；null = 删掉那段 */
    fun savePairs(m: Map<Pair<String, String>, MixPair?>) {
        if (m.isEmpty()) return
        m.forEach { (k, p) -> val kk = key(k.first, k.second); pairs.remove(kk); if (p != null) pairs[kk] = p }
        // 只留最近 1000 对，免得越存越多（整个歌单的混音一次就要存几十对）
        while (pairs.size > 1000) pairs.remove(pairs.keys.first())
        prefs.edit().putString("pairs", JSONObject().apply { pairs.forEach { (k, v) -> put(k, v.json()) } }.toString()).apply()
        rev++
    }

    /** 编辑页还没保存的改动：试听时用它，离开编辑页清掉 */
    @Volatile var draft: Pair<String, MixPair>? = null
    fun setDraft(outId: String, inId: String, p: MixPair?) { draft = p?.let { key(outId, inId) to it } }

    /** 开着并且支持时，给 out → inn 算过渡；关着返回 null（照旧无缝 / 淡入淡出） */
    fun plan(out: Track, inn: Track, outDurMs: Long): MixPlan? {
        if (!on) return null
        val k = key(out.id, inn.id)
        val cfg = draft?.takeIf { it.first == k }?.second ?: pairs[k]
        return compute(MixAnalysis.get(out.id), MixAnalysis.get(inn.id), outDurMs.takeIf { it > 0 } ?: out.durationMs, cfg, style)
    }

    /** 当前这首剩多少毫秒时就该把下一首排进播放器（过渡开始前留 15 秒准备） */
    fun leadMs(cur: Track, durMs: Long): Long {
        if (!on || !supported) return 12_000
        val dur = durMs.takeIf { it > 0 } ?: cur.durationMs
        val a = MixAnalysis.get(cur.id)
        val barMs = if (a != null && a.bpm > 0) a.barMs else 2000f
        var bars = style.bars
        var custom = Long.MAX_VALUE
        pairs.forEach { (k, v) -> if (k.startsWith(cur.id + ">")) { bars = maxOf(bars, v.style.bars); v.outStart?.let { custom = minOf(custom, it) } } }
        val start = minOf(dur - (bars * barMs).toLong(), custom)
        return max(12_000L, dur - start + 15_000)
    }

    /** 纯计算（测试直接调）：两首的分析结果 + 逐对设置 + 默认风格 → 具体过渡 */
    fun compute(oa: TrackAnalysis?, ia: TrackAnalysis?, outDurMs: Long, cfg: MixPair?, def: MixStyle): MixPlan {
        val picked = cfg?.style ?: def
        val beat = oa != null && ia != null && oa.bpm > 0 && ia.bpm > 0
        val ratio = if (beat) oa!!.bpm / ia!!.bpm else 1f
        val matchable = beat && abs(ratio - 1f) <= 0.08f
        val st = when (picked.preset) {
            MixPreset.AUTO -> if (matchable) MixStyle(MixPreset.AUTO, MixVol.IN_SLOW_OUT_FAST, MixEq.SWAP, MixFilter.NONE, picked.bars, true)
                else MixStyle(MixPreset.AUTO, MixVol.EQUAL, MixEq.NONE, MixFilter.NONE, picked.bars, false)
            else -> picked
        }
        val barMs = if (oa != null && oa.bpm > 0) oa.barMs else 2000f
        val dur = outDurMs.takeIf { it > 0 } ?: oa?.durationMs ?: 0L
        val end = oa?.soundEndMs?.takeIf { it > 0 }?.coerceAtMost(if (dur > 0) dur else Long.MAX_VALUE) ?: dur
        var len = (st.bars * barMs).toLong()
        // 过渡不能比这首歌的一半还长
        if (end > 0) len = len.coerceAtMost(end / 2)
        val natural = (end - len).let { if (oa != null && oa.bpm > 0) oa.prevBar(it) else it }
        val outStart = (cfg?.outStart ?: natural).coerceIn(0L, max(0L, end - 1000))
        val inStart = cfg?.inStart ?: when {
            ia == null -> 0L
            ia.bpm > 0 -> ia.nextBar(max(0L, ia.soundStartMs - 30)).coerceAtLeast(0L)
            else -> ia.soundStartMs
        }
        val locked = st.tempo && matchable
        return MixPlan(outStart, inStart, len.coerceAtLeast(500), st, if (locked) ratio else 1f, locked)
    }
}
