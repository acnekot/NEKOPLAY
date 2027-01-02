package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/**
 * 本机听歌统计：每首歌听了几次、多久，每天听了多久（异步防抖 + 原子落盘，不阻塞主线程切歌）。
 * 每首歌还按月分开记一份、每个月按钟点记一份，年度总结要用（[Recap]）。这两份是 0.8.8 才加的，
 * [since] 是从哪天开始有；更早的播放只在每首歌的总数里，分不出是哪个月听的。
 */
object Stats {
    /** 听了几次、多久 */
    data class Tally(val plays: Int, val sec: Long) {
        operator fun plus(o: Tally) = Tally(plays + o.plays, sec + o.sec)
    }

    /** [plays]、[sec] 是一直以来的总数；[months] 是每个月（yyyy-MM）的，从 [since] 那天开始才有 */
    data class Song(val t: Track, val plays: Int, val sec: Long, val months: Map<String, Tally> = emptyMap())
    val songs = MutableStateFlow<Map<String, Song>>(emptyMap())
    val days = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** 每个月（yyyy-MM）在 0–23 点各听了多少秒 */
    val hours = MutableStateFlow<Map<String, List<Long>>>(emptyMap())
    /** 按月、按钟点的记录从哪天开始有；空的是还没记过 */
    var since = ""; private set
    private val file get() = File(Plat.impl.filesDir, "stats.json")
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null
    private val df get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    fun today(): String = df.format(Date())

    fun load() = runCatching {
        if (!file.exists()) return@runCatching
        val o = JSONObject(file.readText())
        songs.value = o.optJSONObject("songs")?.let { s ->
            s.keys().asSequence().associateWith { k -> s.getJSONObject(k).let { Song(Track.fromJson(it.getJSONObject("t")), it.optInt("n"), it.optLong("s"), monthsFrom(it.optJSONObject("m"))) } }
        } ?: emptyMap()
        days.value = o.optJSONObject("days")?.let { d -> d.keys().asSequence().associateWith { d.optLong(it) } } ?: emptyMap()
        hours.value = o.optJSONObject("hours")?.let { h -> h.keys().asSequence().associateWith { k -> h.getJSONArray(k).let { a -> List(24) { i -> a.optLong(i) } } } } ?: emptyMap()
        since = o.optString("since")
    }.logFailure("Stats.load")

    private fun monthsFrom(o: JSONObject?): Map<String, Tally> =
        o?.keys()?.asSequence()?.associateWith { k -> o.getJSONArray(k).let { Tally(it.optInt(0), it.optLong(1)) } } ?: emptyMap()

    private fun mergeMonths(a: Map<String, Tally>, b: Map<String, Tally>): Map<String, Tally> =
        if (a.isEmpty()) b else a + b.mapValues { (k, v) -> a[k]?.plus(v) ?: v }

    /** 一首歌听完 / 切走时记一笔：听满 30 秒（或短歌听了一半）算一次播放 */
    fun add(t: Track, sec: Long, nowMs: Long = System.currentTimeMillis()) {
        if (sec < 5) return
        val counted = sec >= 30 || (t.durationMs > 0 && sec * 2000 >= t.durationMs)
        val one = Tally(if (counted) 1 else 0, sec)
        val old = songs.value[t.id]
        val d = df.format(Date(nowMs)); val month = d.take(7)
        if (since.isEmpty()) since = d
        songs.value = songs.value + (t.id to Song(t, (old?.plays ?: 0) + one.plays, (old?.sec ?: 0) + sec, mergeMonths(old?.months.orEmpty(), mapOf(month to one))))
        days.value = days.value + (d to (days.value[d] ?: 0) + sec)
        val now = Calendar.getInstance().apply { timeInMillis = nowMs }
        hours.value = hours.value + (month to spreadHours(hours.value[month] ?: List(24) { 0L }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE) * 60 + now.get(Calendar.SECOND), sec))
        scheduleSave()
    }

    /** 记的时候是 [hour] 点过 [into] 秒，刚听完 [sec] 秒：从现在往回摊到各个钟点里 */
    internal fun spreadHours(base: List<Long>, hour: Int, into: Int, sec: Long): List<Long> {
        val out = base.toMutableList()
        var h = hour; var room = into.toLong(); var left = sec.coerceAtMost(86_400L)
        while (true) {
            val take = minOf(left, room)
            out[h] += take; left -= take
            if (left <= 0) return out
            h = (h + 23) % 24; room = 3600
        }
    }

    internal fun migrateLocalIds(ids: LocalIds) {
        val next = mutableMapOf<String, Song>()
        for (song in songs.value.values) {
            val t = ids.track(song.t)
            val prev = next[t.id]
            next[t.id] = Song(t, song.plays + (prev?.plays ?: 0), song.sec + (prev?.sec ?: 0), mergeMonths(prev?.months.orEmpty(), song.months))
        }
        if (next != songs.value) { songs.value = next; flushSync() }
    }

    private fun serialize(): String {
        val keep = songs.value.values.sortedByDescending { it.sec }
        val s = JSONObject(); keep.forEach { x ->
            val o = JSONObject().put("t", x.t.toJson()).put("n", x.plays).put("s", x.sec)
            if (x.months.isNotEmpty()) o.put("m", JSONObject().apply { x.months.forEach { (k, v) -> put(k, JSONArray().put(v.plays).put(v.sec)) } })
            s.put(x.t.id, o)
        }
        val d = JSONObject(); days.value.forEach { (k, v) -> d.put(k, v) }
        val h = JSONObject(); hours.value.forEach { (k, v) -> h.put(k, JSONArray(v)) }
        return JSONObject().put("songs", s).put("days", d).put("hours", h).put("since", since).toString()
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = io.launch {
            delay(2_000L)
            runCatching { writeLatest() }.logFailure("Stats.save")
        }
    }

    /** 取版本号和拍快照放在同一把锁里：版本号新的快照一定不比版本号旧的旧 */
    private fun writeLatest() {
        val (v, text) = synchronized(this) { nextWriteVersion() to serialize() }
        file.writeTextAtomicIfNewer(v, text)
    }

    fun flushSync() = runCatching { saveJob?.cancel(); writeLatest() }.logFailure("Stats.flush")
    fun dump(): String = serialize()
    fun restore(text: String) { runCatching { JSONObject(text); file.writeTextAtomic(text); load() }.logFailure("Stats.restore") }

    fun clear() { saveJob?.cancel(); songs.value = emptyMap(); days.value = emptyMap(); hours.value = emptyMap(); since = ""; file.deleteAsLatest() }

    /** 最近 n 天（含今天）每天的秒数，从早到晚 */
    fun lastDays(n: Int): List<Pair<String, Long>> {
        val c = Calendar.getInstance(); val out = ArrayList<Pair<String, Long>>()
        repeat(n) { out += df.format(c.time) to (days.value[df.format(c.time)] ?: 0); c.add(Calendar.DAY_OF_YEAR, -1) }
        return out.reversed()
    }
    /** 歌手栏拆成一个个名字：「甲 / 乙」是两个人 */
    fun artistsOf(t: Track): List<String> = t.artist.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
    fun fmtTime(sec: Long): String = when {
        sec >= 3600 -> tr("%d 小时 %d 分").replaceFirst("%d", (sec / 3600).toString()).replaceFirst("%d", (sec % 3600 / 60).toString())
        sec >= 60 -> tr("%d 分钟").replaceFirst("%d", (sec / 60).toString())
        else -> tr("%d 秒").replaceFirst("%d", sec.toString())
    }
}
