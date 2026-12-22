package cc.catsuki.nekoplay

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 每首歌选用的歌词：「这首歌的 id → 提供歌词的那首歌的 id」（别的音源插件里的同一首歌）。
 * 没选的用歌曲自己的音源；选的歌词拿不到时也退回自己的音源。存在 prefs "lyricPick"。
 */
object LyricPick {
    private val map = mutableStateMapOf<String, String>()
    private val k get() = Plat.prefs("lyricPick")

    /** 这首歌选用的歌词来源（另一首歌的 id），没选是 null */
    fun of(id: String): String? = map[id] ?: k.getString(id, null)?.takeIf { it.isNotEmpty() }?.also { map[id] = it }

    /** lyricId 为空或就是歌曲自己时恢复默认；改完让歌词缓存重新取 */
    fun set(id: String, lyricId: String?) {
        val v = lyricId?.takeIf { it.isNotEmpty() && it != id }
        if (v == null) map.remove(id) else map[id] = v
        k.edit().apply { if (v == null) remove(id) else putString(id, v) }.apply()
        LyricCache.forget(id)
    }

    internal fun migrateLocalIds(ids: LocalIds) {
        for (old in k.all().keys) {
            val new = ids.id(old)
            if (old == new) continue
            val v = of(old) ?: continue
            if (of(new) == null) { map[new] = v; k.edit().putString(new, v).apply() }
            map.remove(old); k.edit().remove(old).apply()
        }
    }
}

/**
 * 歌词的一个来源：某个音源插件里的一首歌和它的歌词。
 * [own] 是歌曲自己所在的音源；[lyric] 为空表示还没取（搜索结果）或这首没有歌词。
 */
data class LyricCandidate(val pid: String, val source: String, val track: Track, val lyric: LyricData?, val score: Double, val own: Boolean = false) {
    /** 有逐字歌词 */
    val words get() = lyric?.yrc != null
    /** 有翻译 */
    val translated get() = lyric?.tr != null
    /** 预览用的第一句有内容的歌词 */
    val preview: String get() = lyric?.let { d -> LyricMatch.firstLine(d) } ?: ""
}

/** 歌名 / 歌手 / 时长的相似度：用来在别的音源里找同一首歌 */
object LyricMatch {
    private val brackets = Regex("""[(（\[【][^)）\]】]*[)）\]】]""")
    private val junk = Regex("""[\s\p{Punct}·・、，。！？～~「」『』《》“”‘’]+""")

    fun norm(s: String): String = s.lowercase().replace(brackets, "").replace(junk, "").ifEmpty { s.lowercase().replace(junk, "") }

    /** 0..1：一样是 1，一个包含另一个是 0.85，其余按相邻两字重合度算 */
    fun sim(a: String, b: String): Double {
        val x = norm(a); val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if (x.contains(y) || y.contains(x)) return .85
        fun grams(s: String) = if (s.length < 2) setOf(s) else (0 until s.length - 1).map { s.substring(it, it + 2) }.toSet()
        val gx = grams(x); val gy = grams(y)
        return 2.0 * gx.intersect(gy).size / (gx.size + gy.size)
    }

    /** 歌手按「/、&,」拆开，取两边最像的一对 */
    fun artistSim(a: String, b: String): Double {
        val sp = Regex("""\s*[/、&,，;；]\s*|\s+(?:feat\.?|ft\.?)\s+""", RegexOption.IGNORE_CASE)
        val xa = a.split(sp).filter { it.isNotBlank() }.ifEmpty { listOf(a) }
        val xb = b.split(sp).filter { it.isNotBlank() }.ifEmpty { listOf(b) }
        return xa.maxOf { p -> xb.maxOf { q -> sim(p, q) } }
    }

    /** 和原曲有多像：歌名占大头，歌手其次，时长差 3 秒内加分、差 20 秒以上扣分 */
    fun score(want: Track, got: Track): Double {
        val title = sim(want.title, got.title)
        val artist = if (want.artist.isBlank() || got.artist.isBlank()) .5 else artistSim(want.artist, got.artist)
        val dur = if (want.durationMs <= 0 || got.durationMs <= 0) .5 else {
            val d = kotlin.math.abs(want.durationMs - got.durationMs)
            when { d <= 3_000 -> 1.0; d <= 10_000 -> .6; d <= 20_000 -> .3; else -> 0.0 }
        }
        return title * .6 + artist * .3 + dur * .1
    }

    private val CREDIT = Regex("""^[^:：]{1,12}[:：]""")

    /** 低于这个分数就当成别的歌，不拿它的歌词 */
    const val MIN = .62

    fun firstLine(d: LyricData): String {
        val src = d.yrc?.let { Lrc.parseYrc(it, null) }?.takeIf { it.isNotEmpty() } ?: Lrc.parse(d.lrc, null)
        // 跳过开头的「作词：…」「作曲：…」这类信息行
        return src.firstOrNull { it.text.isNotBlank() && !CREDIT.containsMatchIn(it.text) }?.text ?: src.firstOrNull { it.text.isNotBlank() }?.text ?: ""
    }
}

/**
 * 歌词聚合：从每个能搜歌、能给歌词的音源插件里找同一首歌并取歌词；也能按关键词手动搜。
 * 插件仓不用改：用的就是音源插件本来就有的 search(q, "track") 和 lyric(id)。
 */
object LyricSources {
    private const val PER_SOURCE_MS = 12_000L

    /** 能提供歌词的音源插件（已启用、有 lyric） */
    suspend fun providers(): List<JsSource> = Plugins.enabledSources.filter { it.start() && it.has("lyric") }

    private fun searchable(s: JsSource) = s.has("search") && "track" in s.searchTypes

    private suspend fun tracks(pid: String, q: String): List<Track> = (runCatching { Plugins.search(pid, q, "track") }.getOrNull() as? List<*>).orEmpty().filterIsInstance<Track>()

    private suspend fun fetch(id: String): LyricData? = runCatching { Plugins.lyricRaw(id) }.getOrNull()

    /** 歌曲自己的音源 + 其他音源里最像的那首，各取一份歌词；自己的排第一，其余按像不像排 */
    suspend fun candidates(t: Track): List<LyricCandidate> = coroutineScope {
        val ownPid = if (!t.local && Plugins.isPlugin(t.id)) Plugins.pidOf(t.id) else null
        val q = listOf(t.title, t.artist.takeIf { it != "未知艺人" }).filter { !it.isNullOrBlank() }.joinToString(" ")
        providers().map { s ->
            async {
                withTimeoutOrNull(PER_SOURCE_MS) {
                    if (s.id == ownPid) return@withTimeoutOrNull LyricCandidate(s.id, s.name, t, fetch(t.id), 1.0, own = true)
                    if (q.isBlank() || !searchable(s)) return@withTimeoutOrNull null
                    val hits = tracks(s.id, q).take(8)
                    // 按分数从高到低试，第一首有歌词的就用（前面的可能是没歌词的翻唱 / 纯音乐）
                    hits.map { it to LyricMatch.score(t, it) }.filter { it.second >= LyricMatch.MIN }.sortedByDescending { it.second }.take(3)
                        .firstNotNullOfOrNull { (h, sc) -> fetch(h.id)?.let { LyricCandidate(s.id, s.name, h, it, sc) } }
                }
            }
        }.awaitAll().filterNotNull().filter { it.own || it.lyric != null }
            .sortedWith(compareByDescending<LyricCandidate> { it.own }.thenByDescending { it.score })
    }

    /** 手动搜：每个音源最多 [per] 首，歌词留到选中时再取 */
    suspend fun search(q: String, want: Track? = null, per: Int = 6): List<LyricCandidate> = coroutineScope {
        if (q.isBlank()) return@coroutineScope emptyList()
        providers().filter { searchable(it) }.map { s ->
            async {
                withTimeoutOrNull(PER_SOURCE_MS) {
                    tracks(s.id, q).take(per)
                        .map { LyricCandidate(s.id, s.name, it, null, want?.let { w -> LyricMatch.score(w, it) } ?: 0.0) }
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }

    /** 取一首搜索结果的歌词（选中时用）；没有歌词返回 null */
    suspend fun load(c: LyricCandidate): LyricCandidate? = (c.lyric ?: fetch(c.track.id))?.let { c.copy(lyric = it) }
}
