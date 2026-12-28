package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable internal fun Slide(s: RecapSlide, r: YearRecap, v: SlideView, t: () -> Float) = when (s) {
    RecapSlide.COVER -> CoverSlide(r, v, t)
    RecapSlide.TIME -> TimeSlide(r, v, t)
    RecapSlide.DAY -> DaySlide(r, v)
    RecapSlide.SONG -> SongSlide(r, v)
    RecapSlide.ARTIST -> ArtistSlide(r, v, t)
    RecapSlide.HOURS -> HourSlide(r, v, t)
    RecapSlide.MOMENT -> MomentSlide(r, v)
    RecapSlide.CARD -> CardSlide(r, v)
}

/** 每页标题上面那句话 */
@Composable private fun Lead(text: String) = T(text, Fs.HEAD, c.k, 700, lines = 2, lh = 1.35f)

/** 说明数字怎么来的，只在需要说明时才有 */
@Composable private fun Foot(text: String) = T(text, Fs.META, c.s, lines = 3, lh = 1.5f, modifier = Modifier.padding(top = 14.dp))

/** 大字号的时长：数字大、单位小，底边对齐 */
@Composable internal fun BigTime(sec: Long, size: Float, num: Color = c.p, unit: Color = c.k) = Row {
    timeParts(sec).forEachIndexed { i, (n, u) ->
        if (i > 0) Spacer(Modifier.width(size.dp * .14f))
        T(n, size, num, 800, mono = true, ls = -.05f, modifier = Modifier.alignByBaseline())
        T(tr(u), size * .27f, unit, 700, modifier = Modifier.padding(start = 4.dp).alignByBaseline())
    }
}

/** 并排几个小数字：数字底边对齐，标题在下面 */
@Composable private fun Facts(vararg facts: Pair<String, String>) {
    fun part(i: Int) = if (i == facts.lastIndex) 1.5f else 1f // 最后一个是时长，字多
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        facts.forEachIndexed { i, (_, n) -> T(n, Fs.HEAD, c.k, 800, fitMin = Fs.SUB, modifier = Modifier.weight(part(i)).alignByBaseline()) }
    }
    Spacer(Modifier.height(3.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        facts.forEachIndexed { i, (label, _) -> T(label, Fs.META, c.s, lines = 2, modifier = Modifier.weight(part(i))) }
    }
}

@Composable private fun CoverSlide(r: YearRecap, v: SlideView, t: () -> Float) = SlideFrame(v, "ON THIS DEVICE", {
    PixelDigits("${r.year}", c.p, t = t)
    Spacer(Modifier.height(22.dp))
    T(tr("年度总结"), Fs.HERO, w = 800, lh = 1.3f)
    Spacer(Modifier.height(4.dp))
    T(spanText(r), Fs.BODY, c.s, 600)
}) {
    // 手机横过来高度不够放十二块月历，换成一整条
    if (v.short) YearMap(r, c.k, c.p, t = t) else MonthMaps(r, t = t)
    // 年初就有记录的不用说；中途才装上的写明从哪天开始，免得以为漏了
    if (r.first.drop(5) > "01-07") Foot(trf("这台设备上最早的听歌统计是 %s", dayText(r.first)))
}

@Composable private fun TimeSlide(r: YearRecap, v: SlideView, t: () -> Float) = SlideFrame(v, "LISTENING TIME", {
    Lead(tr("这一年一共听了"))
    BigTime((r.total * t()).toLong(), 68f)
    Spacer(Modifier.height(18.dp))
    Facts(tr("听歌天数") to "${r.activeDays}", tr("最长连续天数") to "${r.streak}", tr("听歌日平均") to timeText(r.total / r.activeDays))
}) {
    PixelBars(r.months, r.months.indexOf(r.months.max()), v.bars, (1..12).map { "$it" }, t = t)
    if (r.total < 3600 || r.activeDays < 3) Foot(tr("记录刚开始不久，继续听，这里会慢慢填满"))
}

@Composable private fun DaySlide(r: YearRecap, v: SlideView) = SlideFrame(v, "BEST DAY", {
    Lead(tr("听得最多的一天"))
    Spacer(Modifier.height(6.dp))
    T(dayText(r.bestDay), 52f, c.p, 800, fitMin = 30f, lh = 1.2f)
    T("${weekText(r.bestDay)} · ${timeText(r.best)}", Fs.TITLE, c.k, 700)
}) {
    if (r.bestTracks.isNotEmpty()) {
        T(trf("那天放过 %s 首歌", r.bestTracks.size), Fs.SUB, c.s, 600)
        Spacer(Modifier.height(10.dp))
        val per = if (v.row) 4 else 3
        r.bestTracks.take(if (v.row) 8 else 9).chunked(per).forEach { l ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                l.forEach { CoverFill(it.cover, it.title, decodeSize = 120.dp, modifier = Modifier.weight(1f)) }
                repeat(per - l.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 一首歌一行，点了从这首开始放这份排行 */
@Composable private fun RankLine(no: String, s: Track, tail: String, onClick: () -> Unit) {
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().press(onLong = { trackActions(nav, s) }, hover = Hov.ROW, onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (no.isNotEmpty()) T(no, Fs.SUB, c.s, 700, mono = true, modifier = Modifier.width(30.dp))
        Cover(s.cover, 42.dp, s.title); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { T(s.title, Fs.BODY, w = 700); T(s.artist, Fs.META, c.s) }
        if (tail.isNotEmpty()) { Spacer(Modifier.width(8.dp)); T(tail, Fs.META, c.s, mono = true) }
    }
}

/** 排行没盖住整年时写明范围 */
@Composable private fun RankFoot(r: YearRecap) {
    if (r.rankFrom.isNotEmpty()) Foot(trf("歌曲和歌手排行从 %s 开始算", dayText(r.rankFrom)))
    if (r.rankUntil.isNotEmpty()) Foot(trf("歌曲和歌手排行算到 %s", r.rankUntil))
}

@Composable private fun SongSlide(r: YearRecap, v: SlideView) {
    val list = remember(r) { r.songs.take(50).map { it.t } }
    val top = r.songs.first()
    SlideFrame(v, "TOP SONGS", {
        Lead(tr("最常听的歌"))
        Spacer(Modifier.height(14.dp))
        Cover(top.t.cover, if (v.row) (v.h * .42f).coerceIn(96.dp, 260.dp) else 196.dp, top.t.title, modifier = Modifier.press(.98f) { Ctl.playList(list, 0) })
        Spacer(Modifier.height(14.dp))
        T(top.t.title, Fs.HERO, w = 800, lines = 2, lh = 1.25f)
        T(top.t.artist, Fs.BODY, c.s)
        Spacer(Modifier.height(4.dp))
        T("${trKnown("${top.plays} 次")} · ${timeText(top.sec)}", Fs.TITLE, c.p, 700)
    }) {
        r.songs.drop(1).take(4).forEachIndexed { i, s -> RankLine(two(i + 2), s.t, trKnown("${s.plays} 次")) { Ctl.playList(list, i + 1) } }
        Spacer(Modifier.height(14.dp))
        if (list.size > 1) FillBtn(trf("播放最常听的 %s 首", list.size), Modifier.fillMaxWidth()) { Ctl.playList(list, 0) }
        RankFoot(r)
    }
}

@Composable private fun ArtistSlide(r: YearRecap, v: SlideView, t: () -> Float) = SlideFrame(v, "TOP ARTISTS", {
    val a = r.artists.first()
    Lead(tr("听得最久的歌手"))
    Spacer(Modifier.height(4.dp))
    T(a.name, Fs.DISPLAY, c.p, 800, lines = 2, lh = 1.2f)
    T("${timeText(a.sec)} · ${trKnown("${a.plays} 次")}", Fs.TITLE, c.k, 700)
}) {
    r.artists.take(5).forEachIndexed { i, a ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(two(i + 1), Fs.SUB, if (i == 0) c.p else c.s, 700, mono = true, modifier = Modifier.width(30.dp))
            T(a.name, Fs.BODY, w = 700, modifier = Modifier.weight(1f)); Spacer(Modifier.width(8.dp)); T(timeText(a.sec), Fs.META, c.s, mono = true)
        }
        PixelLine(a.sec.toFloat() / r.artists.first().sec, if (i == 0) c.p else c.p.copy(alpha = .5f), Modifier.padding(top = 5.dp, bottom = 14.dp), t)
    }
    T(trf("这一年听过 %s 首歌、%s 位歌手", r.songCount, r.artists.size), Fs.BODY, c.k, 600, lines = 2, lh = 1.4f)
    RankFoot(r)
}

@Composable private fun HourSlide(r: YearRecap, v: SlideView, t: () -> Float) = SlideFrame(v, "HOURS", {
    Lead(tr("最常听歌的时候"))
    T("${two(r.peakHour)}:00", 68f, c.p, 800, mono = true, ls = -.05f)
    T(trf("到 %s", "${two((r.peakHour + 1) % 24)}:00"), Fs.TITLE, c.k, 700)
}) {
    PixelBars(r.hours, r.peakHour, v.bars, List(24) { if (it % 6 == 0 || it == 23) "$it" else "" }, t = t)
    if (r.hourBasis == HourBasis.HISTORY) Foot(trf("按最近播放里 %s 条记录的时间算", r.hours.sum()))
    else if (r.hourFrom.isNotEmpty()) Foot(trf("从 %s 开始算", dayText(r.hourFrom)))
}

@Composable private fun Moment(e: RecentEntry, title: String, big: String, small: String, size: Float) = Column {
    Lead(title)
    T(big, size, c.p, 800, lh = 1.2f, fitMin = 28f)
    T(small, Fs.TITLE, c.k, 700)
    Spacer(Modifier.height(8.dp))
    RankLine("", e.track, "") { Ctl.playList(listOf(e.track), 0) }
}

@Composable private fun MomentSlide(r: YearRecap, v: SlideView) {
    val first: @Composable (Dp) -> Unit = { gap ->
        r.earliest?.let {
            Spacer(Modifier.height(gap))
            Moment(it, tr("最早的一条播放记录"), dayText(it.day), "${weekText(it.day)} · ${Store.timeLabel(it.playedAt)}", 44f)
        }
    }
    val late = r.latest
    if (late == null) SlideFrame(v, "MOMENTS", { first(0.dp) }) {}
    else SlideFrame(v, "MOMENTS", { Moment(late, tr("听到最晚的一次"), Store.timeLabel(late.playedAt).orEmpty(), "${dayText(late.day)} · ${weekText(late.day)}", 60f) }) { first(0.dp) }
}
