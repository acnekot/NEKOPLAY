package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 年度总结：数字只来自真实记录、旧数据不丢、跨年分得开；翻页翻得动、停下来不重画 */
class RecapTest {
    private fun at(s: String) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(s)!!.time
    private fun song(id: String, artist: String = "白鹭", ms: Long = 200_000) = Track(id, "歌$id", artist, "专辑", ms, null)
    private fun entry(id: String, time: String) = RecentEntry(song(id), at(time), time.take(10))
    private fun build(year: Int, history: List<RecentEntry> = emptyList()) =
        Recap.build(year, Stats.songs.value.values, Stats.days.value, Stats.hours.value, Stats.since, history)

    /** 0.8.7 存下来的样子：只有总数和每天的时长 */
    private fun old(days: Map<String, Long>, songs: Map<Track, Pair<Int, Long>>) = JSONObject()
        .put("songs", JSONObject().apply { songs.forEach { (t, v) -> put(t.id, JSONObject().put("t", t.toJson()).put("n", v.first).put("s", v.second)) } })
        .put("days", JSONObject().apply { days.forEach { (k, v) -> put(k, v) } }).toString()

    private var lang = ""

    @BeforeTest fun setUp() { TestEnv.init(); Stats.clear(); lang = I18n.code; I18n.set(I18n.ZH_CN) }
    @AfterTest fun tearDown() { Stats.clear(); I18n.set(lang) }

    @Test fun oldStatsKeepTheirTotalsAndNewPlaysGetMonths() {
        Stats.restore(old(mapOf("2026-11-22" to 600L, "2026-12-20" to 400L), mapOf(song("a") to (4 to 1000L))))
        assertEquals("", Stats.since)
        Stats.add(song("a"), 100, at("2026-12-28 20:10")); Stats.add(song("b"), 60, at("2026-12-28 20:20"))
        assertEquals("2026-12-28", Stats.since)
        assertEquals(5, Stats.songs.value["a"]!!.plays); assertEquals(1100L, Stats.songs.value["a"]!!.sec)
        assertEquals(mapOf("2026-12" to Stats.Tally(1, 100)), Stats.songs.value["a"]!!.months)

        // 存盘、备份再读回来一样
        val songs = Stats.songs.value; val hours = Stats.hours.value; val text = Stats.dump()
        Stats.clear(); assertEquals("", Stats.since)
        Stats.restore(text)
        assertEquals(songs, Stats.songs.value); assertEquals(hours, Stats.hours.value); assertEquals("2026-12-28", Stats.since)

        // 旧数据都算在今年，没有哪首、哪一天丢掉
        val r = assertNotNull(build(2026))
        assertEquals(1160L, r.total); assertEquals(3, r.activeDays); assertEquals("2026-11-22", r.first); assertEquals("2026-12-28", r.last)
        assertEquals(listOf("a" to 5, "b" to 1), r.songs.map { it.t.id to it.plays })
        assertEquals("", r.rankFrom + r.rankUntil)
        assertEquals(listOf(600L, 560L), r.months.takeLast(2))
        assertNull(build(2025), "没有记录的年份没有总结")
    }

    @Test fun nextYearStartsFromZero() {
        Stats.restore(old(mapOf("2026-12-01" to 900L), mapOf(song("a") to (9 to 900L))))
        Stats.add(song("a"), 200, at("2026-12-31 23:00")); Stats.add(song("a"), 200, at("2027-01-01 09:00"))
        repeat(2) { Stats.add(song("b"), 200, at("2027-02-03 09:00")) }
        val now = assertNotNull(build(2027))
        assertEquals(listOf("b" to 2, "a" to 1), now.songs.map { it.t.id to it.plays }, "去年的次数不带进今年")
        assertEquals(600L, now.total); assertEquals("", now.rankFrom)
        assertEquals(HourBasis.TIME, now.hourBasis); assertEquals(600L, now.hours.sum(), "整年都按钟点记了，按实际时长算")
        assertEquals(10, assertNotNull(build(2026)).songs.single().plays)
        assertEquals(listOf(2027, 2026), Recap.years(Stats.days.value))
    }

    @Test fun updatingAfterNewYearSaysWhereTheRankingEnds() {
        Stats.restore(old(mapOf("2026-12-01" to 900L, "2027-01-02" to 100L), mapOf(song("a") to (9 to 1000L))))
        Stats.add(song("b"), 200, at("2027-01-05 09:00"))
        val last = assertNotNull(build(2026)); val now = assertNotNull(build(2027))
        assertEquals("2027-01-05", last.rankUntil); assertEquals(9, last.songs.single().plays); assertEquals(900L, last.total)
        assertEquals("2027-01-05", now.rankFrom); assertEquals(listOf("b"), now.songs.map { it.t.id }); assertEquals(300L, now.total)
    }

    @Test fun hoursComeFromHistoryUntilAWholeYearIsRecorded() {
        Stats.restore(old(mapOf("2026-12-01" to 900L), mapOf(song("a") to (9 to 900L))))
        Stats.add(song("a"), 600, at("2026-12-28 08:05"))
        val h = (0 until 12).map { entry("h$it", "2026-12-01 22:%02d".format(it)) } + entry("x", "2026-12-02 02:47") + entry("y", "2026-11-22 09:00")
        val r = assertNotNull(build(2026, h))
        assertEquals(HourBasis.HISTORY, r.hourBasis); assertEquals(22, r.peakHour); assertEquals(14L, r.hours.sum())
        assertEquals("x", r.latest?.track?.id, "凌晨的比晚上的更晚"); assertEquals("y", r.earliest?.track?.id)
        assertEquals("2026-12-01", r.bestDay); assertEquals(12, r.bestTracks.size)
        // 最近播放清空过：只剩今天起按钟点记的，写明从哪天开始
        val bare = assertNotNull(build(2026))
        assertEquals(HourBasis.TIME, bare.hourBasis); assertEquals("2026-12-28", bare.hourFrom); assertEquals(-1, bare.peakHour, "十分钟看不出习惯")
        assertNull(bare.latest); assertNull(bare.earliest)
    }

    @Test fun listeningTimeIsSpreadBackOverTheHours() {
        fun at(hour: Int, into: Int, sec: Long) = Stats.spreadHours(List(24) { 0L }, hour, into, sec).withIndex().filter { it.value > 0 }.associate { it.index to it.value }
        assertEquals(mapOf(20 to 300L), at(20, 600, 300))
        assertEquals(mapOf(20 to 60L, 19 to 240L), at(20, 60, 300))
        assertEquals(mapOf(0 to 30L, 23 to 3600L, 22 to 100L), at(0, 30, 3730))
    }

    @Test fun calendarMathMatchesTheRealCalendar() {
        listOf("1970-01-01", "2024-02-29", "2026-11-22", "2026-12-31", "2027-03-01", "2100-02-28").forEach { d ->
            val real = LocalDate.parse(d)
            assertEquals(real.toEpochDay().toInt(), Recap.epochDay(d)); assertEquals(real.dayOfWeek.value - 1, Recap.weekday(Recap.epochDay(d)))
        }
        assertEquals(366, Recap.daysIn(2028)); assertEquals(365, Recap.daysIn(2026))
        assertEquals(3, Recap.longestRun(listOf("2026-12-31", "2027-01-01", "2026-12-30", "2026-12-01").map(Recap::epochDay)))
        assertEquals(0, Recap.longestRun(emptyList()))
    }

    @Test fun libraryShowsItOnlyAroundNewYear() {
        val days = mapOf("2026-12-28" to 100L)
        assertEquals(2026, Recap.inSeason("2026-12-28", days)); assertEquals(2026, Recap.inSeason("2027-01-31", days))
        assertNull(Recap.inSeason("2027-02-01", days)); assertNull(Recap.inSeason("2027-12-01", days), "那一年还没听过")
    }

    @Test fun slidesWithoutEnoughDataAreLeftOut() {
        Stats.add(song("a"), 40, at("2026-12-28 20:10"))
        assertEquals(listOf(RecapSlide.COVER, RecapSlide.TIME, RecapSlide.SONG, RecapSlide.CARD), recapSlides(assertNotNull(build(2026))))
        Stats.clear(); Stats.add(song("a"), 10, at("2026-12-28 20:10"))
        assertEquals(listOf(RecapSlide.COVER, RecapSlide.TIME, RecapSlide.CARD), recapSlides(assertNotNull(build(2026))), "没听满一次的不进排行")
    }

    @Test fun textsFollowTheLanguage() {
        assertEquals("1 小时 1 分钟", timeText(3660)); assertEquals("2 小时", timeText(7200)); assertEquals("1200 小时", timeText(1200 * 3600L + 1800)); assertEquals("42 秒", timeText(42))
        assertEquals("12 月 6 日", dayText("2026-12-06")); assertEquals("周日", weekText("2026-12-06"))
        val keys = Regex(""""([^"]*[\u4e00-\u9fff][^"]*)"""")
        val used = Regex("""(?:\btrf?|Fact|Ranks)\("([^"]*[\u4e00-\u9fff][^"]*)"""")
        val src = TestEnv.repo.resolve("shared/src/cc/catsuki/nekoplay/ui/recap").listFiles()!!.flatMap { f -> used.findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertTrue(src.size > 20 && src.all { keys.containsMatchIn("\"$it\"") })
        assertEquals(emptyList(), src.filter { it !in I18nDict.en || it !in I18nDict.ja }, "每句都要有英、日译文")
        I18n.set(I18n.EN); assertEquals("1 hr 1 min", timeText(3660)); assertEquals("Dec 6", dayText("2026-12-06")); assertEquals("2026 Recap", trf("%s 年度总结", 2026))
        I18n.set(I18n.JA); assertEquals("12月6日", dayText("2026-12-06"))
    }

    @Test fun pagesTurnAndThenStopDrawing() {
        listOf(false, true).forEach { wide ->
            Stats.clear()
            (1..5).forEach { d -> repeat(3) { Stats.add(song("s$it", "歌手$it"), 900, at("2026-12-0$d 21:30")) } }
            val nav = Nav().apply { stack.add(Page.Recap(2026)) }
            val w = if (wide) 1100 else 400
            val s = UiScene(w, 760, Density(1f)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Dark.page)) { PageContent(nav.stack.last()) } }
            }
            try {
                var t = 0L
                fun pump(ms: Long) { val end = t + ms; while (t < end) { s.render(t).close(); Thread.sleep(3); t += 16 } }
                fun shot() = s.render(t).use { it.encodeToData()!!.bytes }
                pump(2_500)
                val slides = recapSlides(assertNotNull(build(2026)))
                assertTrue(RecapSlide.ARTIST in slides && RecapSlide.HOURS in slides)
                val seen = ArrayList<ByteArray>()
                for (i in slides.indices) {
                    seen += shot()
                    assertFalse(s.dirty, "第 ${i + 1} 页停下来以后不该还在重画（宽屏 $wide）")
                    // 右下角的箭头翻到下一页
                    val at = Offset(w - 28f, 760 - 22f)
                    s.send(PointerEventType.Press, at, t, PointerType.Touch); pump(48); s.send(PointerEventType.Release, at, t, PointerType.Touch)
                    pump(2_200)
                }
                assertTrue(seen.zipWithNext().all { (a, b) -> !a.contentEquals(b) }, "每点一下都翻了一页")
                val end = shot()
                System.getenv("SHOT_DIR")?.let { java.io.File(it, "end-$wide-a.png").writeBytes(seen.last()); java.io.File(it, "end-$wide-b.png").writeBytes(end) }
                assertTrue(seen.last().contentEquals(end), "最后一页再点不动")
                assertEquals(1, nav.stack.size)
            } finally { s.close() }
        }
    }
}
