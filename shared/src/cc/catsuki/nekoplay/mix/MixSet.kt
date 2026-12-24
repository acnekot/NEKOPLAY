package cc.catsuki.nekoplay.mix

import cc.catsuki.nekoplay.*
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Track
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * 整个歌单的混音：播放列表按顺序排好，每相邻两首之间一段过渡（存在 [MixPlanner] 的逐对设置里）。
 * 这里放和界面无关的部分：加歌、挪歌、整单套用风格、混音预设文件的导出和导入。
 */
object MixSet {
    const val TYPE = "nekoplay.mix"
    const val VERSION = 1

    /** 导入时读出来的预设：歌和每段过渡（第 i 段是第 i 首到第 i+1 首），过渡为 null 时用默认 */
    data class Preset(val name: String, val tracks: List<Track>, val links: List<MixPair?>, val def: MixStyle?)

    /** 加到混音的最后；播放列表是空的时只排好不出声 */
    fun add(t: Track) {
        val s = Engine.state.value
        if (s.queue.isEmpty()) Engine.prepare(listOf(t), 0, 0) else Engine.enqueue(t)
    }

    /** 把第 [from] 首挪到第 [to] 首的位置；正在放的歌不重新加载 */
    fun move(from: Int, to: Int) {
        val s = Engine.state.value
        if (from !in s.queue.indices || to !in s.queue.indices || from == to) return
        val q = s.queue.toMutableList()
        val cur = s.current
        q.add(to, q.removeAt(from))
        val idx = when (s.index) { from -> to; in minOf(from, to)..maxOf(from, to) -> s.index + if (from < to) -1 else 1; else -> s.index }
        if (cur == null || q.getOrNull(idx)?.id != cur.id) return
        Engine.editQueue(q, idx)
    }

    /** 每段过渡：已单独设置的那段，没有就是 null（用默认） */
    fun links(q: List<Track>): List<MixPair?> = (0 until (q.size - 1).coerceAtLeast(0)).map { MixPlanner.pair(q[it].id, q[it + 1].id) }

    /** 整单套用同一个风格（保留各段拖过的出入点） */
    fun applyAll(q: List<Track>, style: MixStyle) {
        val m = LinkedHashMap<Pair<String, String>, MixPair?>()
        for (i in 0 until q.size - 1) {
            val old = MixPlanner.pair(q[i].id, q[i + 1].id)
            m[q[i].id to q[i + 1].id] = MixPair(style, old?.outStart, old?.inStart)
        }
        MixPlanner.savePairs(m)
    }

    /** 记下整单现在的逐段设置；调用返回的函数就放回去（整单套用、还原默认之后撤销用） */
    fun snapshot(q: List<Track>): () -> Unit {
        val m = LinkedHashMap<Pair<String, String>, MixPair?>()
        for (i in 0 until q.size - 1) m[q[i].id to q[i + 1].id] = MixPlanner.pair(q[i].id, q[i + 1].id)
        return { MixPlanner.savePairs(m) }
    }

    /** 清掉整单的逐段设置，全部回到默认 */
    fun resetAll(q: List<Track>) {
        val m = LinkedHashMap<Pair<String, String>, MixPair?>()
        for (i in 0 until q.size - 1) m[q[i].id to q[i + 1].id] = null
        MixPlanner.savePairs(m)
    }

    /** 导出：歌 + 每段过渡（没单独设置的段写成当时的默认风格，换台设备导入也是一样的效果） */
    fun export(name: String, q: List<Track>, def: MixStyle = MixPlanner.style): JSONObject {
        val links = JSONArray()
        links(q).forEach { p -> links.put((p ?: MixPair(def)).json()) }
        return JSONObject().put("type", TYPE).put("v", VERSION).put("name", name).put("at", System.currentTimeMillis())
            .put("default", def.json()).put("tracks", JSONArray(q.map { it.toJson() })).put("links", links)
    }

    /** 读预设文本；不是混音预设或一首歌都没有时抛出带原因的异常 */
    fun parse(text: String): Preset {
        val o = runCatching { JSONObject(text.trim()) }.getOrNull() ?: throw IllegalArgumentException("不是有效的混音预设")
        if (o.optString("type") != TYPE) throw IllegalArgumentException("不是有效的混音预设")
        if (o.optInt("v", 1) > VERSION) throw IllegalArgumentException("预设来自更新的版本，先更新应用")
        val ta = o.optJSONArray("tracks") ?: JSONArray()
        val tracks = (0 until ta.length()).mapNotNull { i -> ta.optJSONObject(i)?.let { runCatching { Track.fromJson(it) }.getOrNull() } }
        if (tracks.isEmpty()) throw IllegalArgumentException("预设里没有歌")
        val la = o.optJSONArray("links") ?: JSONArray()
        val links = (0 until tracks.size - 1).map { i -> MixPair.from(la.optJSONObject(i)) }
        return Preset(o.optString("name"), tracks, links, MixStyle.from(o.optJSONObject("default")))
    }

    /** 只把预设里的过渡存下来（按歌的 id 配对），不动播放列表 */
    fun applyLinks(p: Preset) {
        val m = LinkedHashMap<Pair<String, String>, MixPair?>()
        p.links.forEachIndexed { i, l -> if (l != null) m[p.tracks[i].id to p.tracks[i + 1].id] = l }
        MixPlanner.savePairs(m)
    }

    /** 换成预设里的歌单（不自动播放）并存下过渡，顺手打开混音 */
    fun load(p: Preset) {
        Engine.prepare(p.tracks, 0, 0)
        applyLinks(p)
        if (MixPlanner.supported && !MixPlanner.on) MixPlanner.enable(true)
    }

    /** 下一首相对上一首要调多少速度（+1.6 表示快 1.6%）；没测出节拍时 null */
    fun tempoShift(oa: TrackAnalysis?, ia: TrackAnalysis?): Float? =
        if (oa == null || ia == null || oa.bpm <= 0 || ia.bpm <= 0) null else (oa.bpm / ia.bpm - 1f) * 100f

    /** 速度差在对齐节拍的范围内（和 [MixPlanner.compute] 一样是 8%） */
    fun tempoOk(shift: Float?): Boolean = shift != null && abs(shift) <= 8f

    /** 两个 Camelot 调号接起来顺不顺：同号、同号换大小调、相邻号同调式都算顺 */
    fun keyOk(a: String?, b: String?): Boolean? {
        if (a == null || b == null) return null
        val na = a.dropLast(1).toIntOrNull() ?: return null
        val nb = b.dropLast(1).toIntOrNull() ?: return null
        if (na == nb) return true
        val d = (abs(na - nb) % 12).let { minOf(it, 12 - it) }
        return d == 1 && a.last() == b.last()
    }
}
