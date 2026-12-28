package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ======================= 年度总结 =======================
// 曲库（12 月和 1 月）和「听歌统计」进来，一页一页左右翻，最后一页是能存、能分享的图片。
// 数字都在本机算（Recap.kt），不联网；哪一页没有足够的记录就不出现，不拿空页凑数

internal enum class RecapSlide { COVER, TIME, DAY, SONG, ARTIST, HOURS, MOMENT, CARD }

internal fun recapSlides(r: YearRecap): List<RecapSlide> = RecapSlide.entries.filter {
    when (it) {
        RecapSlide.COVER, RecapSlide.TIME, RecapSlide.CARD -> true
        RecapSlide.DAY -> r.activeDays >= 3
        RecapSlide.SONG -> r.songs.isNotEmpty()
        RecapSlide.ARTIST -> r.artists.size >= 2
        RecapSlide.HOURS -> r.peakHour >= 0
        RecapSlide.MOMENT -> r.earliest != null && r.activeDays >= 3
    }
}

private class Loaded(val r: YearRecap?)

@Composable fun RecapPage(year: Int) {
    // 打开时算一次，看的时候接着放歌数字也不跳；最近播放要从盘上读，放后台
    val got by produceState<Loaded?>(null, year) {
        value = withContext(Dispatchers.IO) { Loaded(Recap.build(year, Stats.songs.value.values, Stats.days.value, Stats.hours.value, Stats.since, Store.recentEntries.value)) }
    }
    val r = got?.r
    when {
        got == null -> StatusText("LOADING", Modifier.padding(Sz.PAGE))
        r == null -> EmptyNote("EMPTY", "听几首歌再来看看", Modifier.padding(Sz.PAGE))
        else -> RecapPager(r)
    }
}

@Composable private fun RecapPager(r: YearRecap) {
    val slides = remember(r) { recapSlides(r) }
    val pager = rememberPagerState { slides.size }
    val scope = rememberCoroutineScope()
    val at = pager.currentPage
    fun go(i: Int) { if (i in slides.indices) scope.launch { if (AnimStyle.off) pager.scrollToPage(i) else pager.animateScrollToPage(i) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 手机横过来也够宽，和电脑一样左右摆
        val view = SlideView(maxWidth > maxHeight && maxWidth >= 600.dp, maxHeight - 68.dp)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                slides.indices.forEach { i ->
                    Box(Modifier.weight(1f).height(24.dp).semantics { contentDescription = "${i + 1} / ${slides.size}"; selected = i == at }.press { go(i) }, contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxWidth().height(3.dp).background(if (i <= at) c.p else c.l3))
                    }
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { slides[it].name }) { i -> Slide(slides[i], r, view, rememberReveal(i == at)) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconHit(NIcons.back, 18.dp, if (at > 0) c.k else c.l3) { go(at - 1) }
                NavLabel("${two(at + 1)} / ${two(slides.size)}", modifier = Modifier.weight(1f).wrapContentWidth())
                IconHit(NIcons.chevronRight, 18.dp, if (at < slides.lastIndex) c.k else c.l3) { go(at + 1) }
            }
        }
    }
}

/** 翻到这一页时从 0 走到 1，只走一次；动效关掉时直接是 1 */
@Composable private fun rememberReveal(active: Boolean): () -> Float {
    val a = remember { Animatable(if (AnimStyle.off) 1f else 0f) }
    LaunchedEffect(active) { if (active && a.value < 1f) a.animateTo(1f, tween((900 / Anim.f).toInt(), easing = FastOutSlowInEasing)) }
    return remember(a) { { a.value } }
}

/** 一页有多大地方：[row] 是左右摆，[h] 是能用的高度 */
internal class SlideView(val row: Boolean, val h: Dp) {
    val short get() = row && h < 420.dp
    /** 柱子图的高度：把标题以下剩的地方用上 */
    val bars: Dp get() = if (row) (h * .42f).coerceIn(110.dp, 300.dp) else (h - 400.dp).coerceIn(132.dp, 300.dp)
}

/** 一页的版面：手机上下排，宽屏标题在左、图在右 */
@Composable internal fun SlideFrame(v: SlideView, tag: String, head: @Composable ColumnScope.() -> Unit, body: @Composable ColumnScope.() -> Unit) {
    if (v.row) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 1040.dp).fillMaxWidth().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) { Tag(tag); Spacer(Modifier.height(14.dp)); head() }
            Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp), content = body)
        }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Sz.PAGE).padding(top = 10.dp, bottom = 16.dp)) {
        Tag(tag); Spacer(Modifier.height(14.dp)); head()
        Spacer(Modifier.height(30.dp)); body()
    }
}

/** 曲库和「听歌统计」里的入口 */
@Composable internal fun RecapRow(year: Int) {
    val nav = LocalNav.current
    val days by Stats.days.collectAsState()
    val sum = remember(days, year) { days.entries.filter { it.key.startsWith("$year-") }.sumOf { it.value } }
    ListRow({ RecapBadge(year, 56.dp) }, trf("%s 年度总结", year), timeText(sum)) { nav.push(Page.Recap(year)) }
}
