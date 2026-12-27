package cc.catsuki.nekoplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * 两首歌是不是同一个版本：放歌用，比 [LyricMatch] 严。歌词用错版本看得出来，放错版本（把伴奏当原版）很难受，
 * 所以先比版本标记（Live、伴奏、翻唱……），再比歌名、歌手和时长；差一点就只算「可能是」，不自动放。
 */
object TrackMatch {
    /** SURE 可以直接放；MAYBE 只能给用户挑；NONE 是别的歌 */
    enum class Level { SURE, MAYBE, NONE }
    /** [why]：没到 SURE 差在哪，version / duration / title / artist */
    data class Verdict(val level: Level, val score: Double, val why: String = "")

    const val SAME_MS = 3_000L
    const val MAYBE_MS = 10_000L
    /** 括号里有认不出来的说明、又只有一边有：时长几乎一样才当成同一版 */
    private const val STRICT_MS = 1_500L

    private fun word(vararg w: String) = w.joinToString("|", "(?<![a-z])(?:", ")(?![a-z])")
    private val TAGS: List<Pair<String, Regex>> = listOf(
        "live" to word("live", "concert", "unplugged") + "|现场|現場|演唱会|演唱會|音乐会|音樂會|巡演|不插电|不插電",
        "inst" to word("instrumental", "inst", "karaoke", "off vocal", "backing track", "no vocal") + "|伴奏|卡拉ok|无人声|無人聲|消音|纯音乐|純音樂",
        "cover" to word("cover", "covered") + "|翻唱|翻自|原唱|致敬|模仿",
        "remix" to word("remix", "mix", "dj", "edm", "bootleg", "mashup") + "|混音|电音|電音|串烧|串燒",
        "speed" to word("sped up", "speed up", "slowed", "nightcore", "reverb") + "|加速|减速|減速|降速|慢速|变速|變速|倍速|升调|降调|[01]\\.\\d+ ?x",
        "arr" to word("acoustic", "piano", "guitar", "orchestra", "orchestral", "music box", "a cappella", "acappella") + "|钢琴|鋼琴|吉他|小提琴|八音盒|古筝|管弦|交响|清唱",
        "cut" to word("tv size", "tv ver", "short ver", "radio edit", "edit", "extended") + "|片段|剪辑|铃声|抖音|完整版|加长版",
        "voice" to "女声|女聲|男声|男聲|女生版|男生版|童声|合唱版|对唱版|独唱",
        "redo" to word("demo", "re-?recorded", "taylor's version", "ai") + "|小样|重唱|重录|新版|周年|(?:19|20)\\d\\d ?(?:版|ver)",
        "yue" to word("cantonese") + "|粤语|粵語",
        "zh" to word("mandarin", "chinese ver") + "|国语|國語|中文版",
        "ja" to word("japanese ver") + "|日文|日语|日語",
        "en" to word("english ver") + "|英文|英语|英語",
        "ko" to word("korean ver") + "|韩文|韩语|韓語",
    ).map { (k, r) -> k to Regex(r) }
    /** 专辑名里只看这几样：「某某演唱会」里的歌名常常不写 Live */
    private val ALBUM_TAGS = setOf("live", "inst", "cover", "remix", "speed")
    /** 括号里这些字不影响是哪一版 */
    private val HARMLESS = Regex(
        word("feat", "ft", "with", "ost", "theme", "opening", "ending", "remaster", "remastered", "original", "explicit", "clean", "album version", "single") +
            "|主题曲|主題曲|插曲|片头|片尾|宣传|推广|原声|重制|原版|电影|电视剧|动画|动漫|游戏|综艺|《",
    )
    private val BRACKET = Regex("""[(（\[【]([^)）\]】]*)[)）\]】]""")
    private val SPLIT = Regex("""\s*[/、&,，;；]\s*|\s+(?:feat\.?|ft\.?)\s+""", RegexOption.IGNORE_CASE)

    /** 歌名（和专辑名）里的版本标记 */
    fun tags(t: Track): Set<String> {
        val title = t.title.lowercase(); val album = t.album.lowercase()
        return TAGS.filter { (k, r) -> r.containsMatchIn(title) || (k in ALBUM_TAGS && r.containsMatchIn(album)) }.map { it.first }.toSet()
    }
    /** 去掉括号和版本标记的歌名；全去光了就用原来的（有的歌就叫「Live」） */
    private fun base(title: String): String {
        val s = TAGS.fold(title.lowercase()) { a, (_, r) -> r.replace(a, " ") }
        return LyricMatch.norm(s).ifEmpty { LyricMatch.norm(title) }
    }
    /** 括号里认不出来的说明 */
    private fun notes(title: String): Set<String> = BRACKET.findAll(title.lowercase()).map { it.groupValues[1].trim() }
        .filter { n -> n.isNotEmpty() && !HARMLESS.containsMatchIn(n) && TAGS.none { it.second.containsMatchIn(n) } }.map { LyricMatch.norm(it) }.toSet()

    private fun names(a: String) = a.split(SPLIT).map { LyricMatch.norm(it) }.filter { it.isNotEmpty() }
    /** 同一个人：一样，或者只多了外文名（G.E.M. 邓紫棋 / 邓紫棋） */
    private fun samePerson(a: String, b: String): Boolean {
        if (a == b) return true
        val (long, short) = if (a.length > b.length) a to b else b to a
        return short.any { it.code > 0x2E80 } && short in long && long.replace(short, "").all { it.code < 0x250 }
    }
    private fun sameArtists(a: String, b: String): Boolean {
        val x = names(a); val y = names(b)
        if (x.isEmpty() || y.isEmpty()) return false
        // 两边排第一的都要在对方名单里：「原唱者 / 翻唱者」并排写的不算
        return y.any { samePerson(x.first(), it) } && x.any { samePerson(y.first(), it) }
    }

    fun judge(want: Track, got: Track): Verdict {
        val score = LyricMatch.score(want, got)
        val a = base(want.title); val b = base(got.title)
        if (a.isEmpty() || b.isEmpty()) return Verdict(Level.NONE, score, "title")
        val title = a == b; val artist = sameArtists(want.artist, got.artist)
        val known = want.durationMs > 0 && got.durationMs > 0
        val gap = abs(want.durationMs - got.durationMs)
        val version = tags(want) == tags(got) && (gap <= STRICT_MS || notes(want.title) == notes(got.title))
        if (title && artist && version && known && gap <= SAME_MS) return Verdict(Level.SURE, score)
        val near = (title || LyricMatch.sim(a, b) >= .85) && (artist || LyricMatch.artistSim(want.artist, got.artist) >= .85) && (!known || gap <= MAYBE_MS)
        val why = when { !title -> "title"; !artist -> "artist"; !version -> "version"; else -> "duration" }
        return Verdict(if (near) Level.MAYBE else Level.NONE, score, why)
    }
}

/**
 * 给一首歌的信息，在这台设备上找能放的那份（插件的 nk.player.matchTrack）：
 * 先认原来的音源，再找本地音乐，再到别的音源里搜。只有 [TrackMatch.Level.SURE] 而且真能放整首的才算找到。
 */
object TrackFinder {
    private const val PER_SOURCE_MS = 10_000L
    private const val HITS = 10
    private const val MAX_CANDIDATES = 5
    private class Hit(val track: Track, val verdict: TrackMatch.Verdict)

    private fun wanted(o: JSONObject) = Track("", o.optString("title"), o.optString("artist"), o.optString("album"), o.optLong("duration"), null)

    private suspend inline fun <T> quietly(block: () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** 能不能放整首；不能时返回原因 */
    private suspend fun blocked(t: Track): String? = if (t.local) null else try {
        SourcePlayback.resolve(t.id, Engine.q, MediaPurpose.PLAYBACK).requireStream().trial
    } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "这首歌在本机放不了" }

    private fun result(level: String, t: Track?, maybe: List<Hit>, reason: String, message: String): JSONObject =
        JSONObject().put("ok", true).put("level", level).put("track", t?.let { PluginBridge.trackJson(it) } ?: JSONObject.NULL)
            .put("via", t?.let { Plugins.sourceName(it.id) }.orEmpty()).put("reason", reason).put("message", message)
            .put("candidates", JSONArray(maybe.sortedByDescending { it.verdict.score }.take(MAX_CANDIDATES).map(::candidate)))
    private fun candidate(h: Hit) = JSONObject().put("track", PluginBridge.trackJson(h.track)).put("score", h.verdict.score)
        .put("why", h.verdict.why).put("via", Plugins.sourceName(h.track.id).orEmpty())

    suspend fun find(o: JSONObject): JSONObject {
        val want = wanted(o)
        if (want.title.isBlank()) return JSONObject().put("ok", false).put("reason", "invalid").put("message", "缺少歌名")
        var reason = ""; var message = ""
        val own = if (o.optString("kind") == "plugin") Plugins.heirOf(o.optString("plugin")) else ""
        if (own.isNotEmpty()) {
            val r = TrackRefs.resolve(o)
            if (r.optBoolean("ok")) {
                val j = r.getJSONObject("track")
                val t = Plugins.trackFor(j.getString("id")).takeIf { it.title.isNotEmpty() } ?: want.copy(
                    id = j.getString("id"), title = j.optString("title"), artist = j.optString("artist"), album = j.optString("album"),
                    durationMs = j.optLong("duration").takeIf { it > 0 } ?: want.durationMs, cover = j.optString("cover").ifEmpty { null },
                )
                message = blocked(t) ?: return result("same", t, emptyList(), "", "")
                reason = "unplayable"
            } else { reason = r.optString("reason"); message = r.optString("message") }
        }
        val local = LocalMusic.list.value.map { Hit(it, TrackMatch.judge(want, it)) }.filter { it.verdict.level != TrackMatch.Level.NONE }
        local.firstOrNull { it.verdict.level == TrackMatch.Level.SURE }?.let { return result("sure", it.track, emptyList(), "", "") }

        val q = listOf(want.title, want.artist.takeIf { it != "未知艺人" }).filter { !it.isNullOrBlank() }.joinToString(" ")
        val found = coroutineScope {
            Plugins.enabledSources.filter { it.id != own }.map { s ->
                async {
                    withTimeoutOrNull(PER_SOURCE_MS) {
                        quietly {
                            if (!s.start() || !s.has("search") || !s.has("stream") || "track" !in s.searchTypes) return@quietly emptyList<Hit>()
                            (Plugins.search(s.id, q, "track") as? List<*>).orEmpty().filterIsInstance<Track>().take(HITS)
                                .map { Hit(it, TrackMatch.judge(want, it)) }.filter { it.verdict.level != TrackMatch.Level.NONE }
                        }
                    }.orEmpty()
                }
            }.awaitAll()
        }
        for (hits in found) for (h in hits.filter { it.verdict.level == TrackMatch.Level.SURE }.sortedByDescending { it.verdict.score }.take(2)) {
            val no = blocked(h.track) ?: return result("sure", h.track, emptyList(), "", "")
            if (reason.isEmpty()) { reason = "unplayable"; message = no }
        }
        val maybe = (local + found.flatten()).filter { it.verdict.level == TrackMatch.Level.MAYBE }
        return result(if (maybe.isEmpty()) "none" else "maybe", null, maybe, reason.ifEmpty { "not_found" }, message)
    }
}
