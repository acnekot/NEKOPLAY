package cc.catsuki.nekoplay

import java.util.Calendar

/** 年度总结里的一位歌手：按听了多久排 */
data class RecapArtist(val name: String, val sec: Long, val plays: Int, val cover: String?)

/** 几点听歌是从哪算出来的 */
enum class HourBasis {
    /** 按每首歌实际听了多久，单位秒 */
    TIME,
    /** 按最近播放里每条记录的时间，单位条：按钟点的记录开始得晚，盖不住这一年时用它 */
    HISTORY,
}

/** 一年的听歌回顾，数字全部来自本机统计（[Stats]）和最近播放；没有的项是空的，不估、不补 */
data class YearRecap(
    val year: Int,
    /** 这一年里第一天和最后一天有听歌的日期（yyyy-MM-dd） */
    val first: String, val last: String,
    /** 每天听了多少秒，只有听过的日子 */
    val days: Map<String, Long>,
    val total: Long,
    /** 1–12 月各听了多少秒 */
    val months: List<Long>,
    /** 最长连续听了几天 */
    val streak: Int,
    /** 听得最多的一天和那天听过的歌（那天的最近播放被清掉时是空的） */
    val bestDay: String, val bestTracks: List<Track>,
    /** 听满一次的歌，按次数排；次数和时长只算这一年的 */
    val songs: List<Stats.Song>,
    val artists: List<RecapArtist>,
    /** 听过几首歌（没听满一次的也算） */
    val songCount: Int,
    /** 歌曲和歌手排行只到这一天 / 从这一天算起；空的就是盖住整年 */
    val rankUntil: String, val rankFrom: String,
    val hours: List<Long>, val hourBasis: HourBasis,
    /** 钟点只从这一天算起；空的就是盖住整年 */
    val hourFrom: String,
    /** 听到最晚的一次、最早的一条播放记录 */
    val latest: RecentEntry?, val earliest: RecentEntry?,
) {
    val plays get() = songs.sumOf { it.plays }
    val activeDays get() = days.size
    val best get() = days[bestDay] ?: 0L
    /** 最常听歌的钟点；记录太少看不出来时是 -1 */
    val peakHour get() = if (hours.sum() < (if (hourBasis == HourBasis.TIME) 1800L else 10L)) -1 else hours.indices.maxBy { hours[it] }
}

object Recap {
    /** 有听歌记录的年份，新的在前 */
    fun years(days: Map<String, Long>): List<Int> =
        days.entries.filter { it.value > 0 }.mapNotNull { it.key.take(4).toIntOrNull() }.distinct().sortedDescending()

    /** 曲库里要不要摆入口：12 月摆今年的，1 月摆去年的，平时从「听歌统计」进 */
    fun inSeason(today: String, days: Map<String, Long>): Int? {
        val year = today.take(4).toIntOrNull() ?: return null
        val want = when (today.drop(5).take(2)) { "12" -> year; "01" -> year - 1; else -> return null }
        return want.takeIf { it in years(days) }
    }

    fun build(
        year: Int, songs: Collection<Stats.Song>, days: Map<String, Long>, hours: Map<String, List<Long>>, since: String, history: List<RecentEntry>,
    ): YearRecap? {
        val pre = "$year-"
        val mine = days.filter { it.key.startsWith(pre) && it.key.length == 10 && it.value > 0 }.toList().sortedBy { it.first }.toMap()
        if (mine.isEmpty()) return null
        // 按月分开记之前的播放只有一个总数。它属于哪一年看那段时间的日期；跨了年就算给听得多的那年，并写明排行只到哪天
        val old = days.filter { it.value > 0 && (since.isEmpty() || it.key <= since) }
        val oldBy = old.entries.groupBy { it.key.take(4) }.mapValues { (_, v) -> v.sumOf { it.value } }
        val oldYear = oldBy.maxByOrNull { it.value }?.key?.toIntOrNull()
        val ranked = songs.mapNotNull { s ->
            val kept = s.months.values.fold(Stats.Tally(0, 0), Stats.Tally::plus)
            val rest = if (oldYear == year) Stats.Tally((s.plays - kept.plays).coerceAtLeast(0), (s.sec - kept.sec).coerceAtLeast(0)) else Stats.Tally(0, 0)
            val sum = s.months.filterKeys { it.startsWith(pre) }.values.fold(rest, Stats.Tally::plus)
            if (sum.sec <= 0) null else s.copy(plays = sum.plays, sec = sum.sec)
        }.sortedWith(compareByDescending<Stats.Song> { it.plays }.thenByDescending { it.sec }.thenBy { it.t.id })
        val spans = oldBy.size > 1

        val mineHistory = history.filter { it.playedAt > 0 && it.day.startsWith(pre) }
        val timed = mineHistory.map { it to minuteOf(it.playedAt) }
        val best = mine.maxBy { it.value }.key
        // 按钟点的记录盖住整年才用它，不然只剩最后几天；最近播放清空过、条数太少时退回来用
        val byTime = hours.filterKeys { it.startsWith(pre) }.values.fold(List(24) { 0L }) { a, b -> a.zip(b) { x, y -> x + y } }
        val byHistory = LongArray(24).also { h -> timed.forEach { (_, min) -> h[min / 60]++ } }.toList()
        val whole = since.isNotEmpty() && mine.keys.first() >= since
        val basis = if (whole || byHistory.sum() < 10) HourBasis.TIME else HourBasis.HISTORY
        return YearRecap(
            year, mine.keys.first(), mine.keys.last(), mine, mine.values.sum(),
            months = List(12) { m -> mine.filterKeys { it.substring(5, 7).toIntOrNull() == m + 1 }.values.sum() },
            streak = longestRun(mine.keys.map(::epochDay)),
            bestDay = best, bestTracks = mineHistory.filter { it.day == best }.map { it.track }.distinctBy { it.id },
            songs = ranked.filter { it.plays > 0 }, artists = artists(ranked), songCount = ranked.size,
            rankUntil = if (spans && oldYear == year) since else "",
            rankFrom = if (spans && oldYear != year && oldBy.containsKey(year.toString())) since else "",
            hours = if (basis == HourBasis.TIME) byTime else byHistory, hourBasis = basis,
            hourFrom = if (basis == HourBasis.TIME && !whole) since else "",
            latest = latest(timed), earliest = mineHistory.minByOrNull { it.playedAt },
        )
    }

    private fun artists(songs: List<Stats.Song>): List<RecapArtist> {
        val by = LinkedHashMap<String, MutableList<Stats.Song>>()
        songs.forEach { s -> Stats.artistsOf(s.t).filter { it != "未知歌手" }.distinct().forEach { by.getOrPut(it) { ArrayList() } += s } }
        return by.map { (name, l) -> RecapArtist(name, l.sumOf { it.sec }, l.sumOf { it.plays }, l.firstOrNull { it.t.cover != null }?.t?.cover) }
            .sortedWith(compareByDescending<RecapArtist> { it.sec }.thenBy { it.name })
    }

    /** 当天的第几分钟（本地时间） */
    private fun minuteOf(ms: Long): Int = Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

    /** 听到最晚的一次：凌晨 5 点前算前一晚的，越接近 5 点越晚；没有凌晨的就看晚上 9 点以后的，再没有就不说 */
    private fun latest(history: List<Pair<RecentEntry, Int>>): RecentEntry? {
        fun late(min: Int) = if (min < 300) min + 1440 else min
        return history.maxByOrNull { late(it.second) }?.takeIf { late(it.second) >= 21 * 60 }?.first
    }

    // ---- 日期：只做整数运算，不经过时区和夏令时 ----

    /** yyyy-MM-dd 是 1970-01-01 之后第几天 */
    fun epochDay(d: String): Int {
        val m = d.substring(5, 7).toInt(); val y = d.take(4).toInt() - if (m <= 2) 1 else 0
        val doy = (153 * (m + if (m > 2) -3 else 9) + 2) / 5 + d.substring(8, 10).toInt() - 1
        val yoe = y % 400
        return y / 400 * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
    }

    /** 星期几：0 是周一，6 是周日 */
    fun weekday(epoch: Int): Int = (epoch + 3).mod(7)

    fun daysIn(year: Int): Int = epochDay("${year + 1}-01-01") - epochDay("$year-01-01")

    fun longestRun(days: List<Int>): Int {
        var best = 0; var run = 0; var prev = Int.MIN_VALUE
        days.sorted().forEach { d -> run = if (d == prev + 1) run + 1 else 1; prev = d; best = maxOf(best, run) }
        return best
    }
}
