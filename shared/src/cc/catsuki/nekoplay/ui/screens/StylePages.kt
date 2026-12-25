package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 看图挑样式：设置 → 播放页 →「播放页样式」「播放控件样式」各一页卡片，设置 → 歌词 和新手引导里是能横着滑的一排。
// 卡片里画的是缩小的真播放页（PlayerStill.kt）

/**
 * 前几张预览可以画了：等页面滑进来再开始，之后一帧放一张。五个播放页挤在一帧里排，手机上会卡一下。
 */
@Composable private fun rememberStagger(n: Int): Int {
    var k by remember { mutableIntStateOf(0) }
    LaunchedEffect(n) {
        delay(Motion.pageMs.toLong())
        while (k < n) { k++; withFrameNanos { } }
    }
    return k
}

/** 还没轮到时先占着位置，轮到了淡入 */
@Composable private fun Later(ready: Boolean, content: @Composable () -> Unit) {
    val a = animateFloatAsState(if (ready) 1f else 0f, Motion.standard(), label = "still")
    Box(Modifier.fillMaxSize().background(c.ph)) { if (ready) Box(Modifier.graphicsLayer { alpha = a.value }) { content() } }
}

/** 播放页卡片的高宽比要先知道，预览没画出来时卡片也是这么大 */
@Composable private fun PlayerCardBody(i: Int, still: Still, ready: Boolean) =
    Box(Modifier.fillMaxWidth().aspectRatio(stillRatio())) { Later(ready) { StillPlayer(i, still) } }

/**
 * 一张样式卡片：预览、在用的标记和名字。点一下就换上；[onZoom] 不为空时长按（电脑右键）或点右下角看大图。
 * 标记压在预览左上角；[flat] 是播放控件和歌词那种矮卡片，压上去会盖住内容，挪到名字右边
 */
@Composable private fun StyleCard(
    name: String, on: Boolean, modifier: Modifier, onZoom: (() -> Unit)? = null, flat: Boolean = false, onPick: () -> Unit, preview: @Composable () -> Unit,
) {
    val p = c
    val label = tr(name)
    val big = tr("看大图")
    Column(modifier) {
        Box(Modifier.fillMaxWidth().semantics { contentDescription = label; selected = on }.press(.98f, true, onLong = onZoom) { if (!on) onPick() }) {
            preview()
            Box(Modifier.matchParentSize().border(if (on) 2.dp else 1.dp, if (on) p.p else p.l2))
            if (on && !flat) Box(Modifier.padding(6.dp)) { Tag(tr("使用中")) }
        }
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            T(label, 13, if (on) p.p else p.k, 700, modifier = Modifier.weight(1f))
            if (on && flat) Tag(tr("使用中"))
            if (onZoom != null) Box(Modifier.size(36.dp, 40.dp).semantics { contentDescription = big }.press(onClick = onZoom), contentAlignment = Alignment.CenterEnd) {
                NIcon(SP_EXPAND, 16.dp, p.s)
            }
        }
    }
}

/** 等宽的几列卡片，一张至少 [min] 宽 */
@Composable private fun StyleGrid(count: Int, min: Dp, card: @Composable (Int, Modifier) -> Unit) =
    BoxWithConstraints(Modifier.widthIn(max = 860.dp).fillMaxSize()) {
        val cols = ((maxWidth - Sz.PAGE * 2 + Sz.GAP) / (min + Sz.GAP)).toInt().coerceIn(1, count)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding()), Arrangement.spacedBy(8.dp)) {
            (0 until count).chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
                    row.forEach { card(it, Modifier.weight(1f)) }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }

/** 设置 → 播放页 → 播放页样式。手机画竖屏的样子，宽屏画左右两半的样子 */
@Composable fun PlayerStylePage() {
    val nav = LocalNav.current
    val still = rememberStill()
    val shown = rememberStagger(PlayerLayout.STYLES.size)
    StyleGrid(PlayerLayout.STYLES.size, if (Screen.wide) 320.dp else 140.dp) { i, m ->
        StyleCard(PlayerLayout.STYLES[i], PlayerLayout.style == i, m, { nav.push(Page.StyleZoom(i)) }, onPick = { PlayerLayout.setStyle(i) }) { PlayerCardBody(i, still, i < shown) }
    }
}

/** 设置 → 播放页 → 播放控件样式：画在现在这种播放页的底色上 */
@Composable fun CtrlStylePage() {
    val still = rememberStill()
    StyleGrid(PlayerLayout.CTRL_STYLES.size, if (Screen.wide) 240.dp else 140.dp) { i, m ->
        StyleCard(PlayerLayout.CTRL_STYLES[i], PlayerLayout.ctrl == i - 1, m, flat = true, onPick = { PlayerLayout.setCtrl(i - 1) }) { StillTrio(i - 1, still) }
    }
}

/** 能横着滑的一排卡片，打开时在用的那张看得到 */
@Composable private fun StyleLane(names: List<String>, sel: Int, width: Dp, flat: Boolean, onPick: (Int) -> Unit, preview: @Composable (Int) -> Unit) =
    LazyRow(Modifier.fillMaxWidth().layoutNoPad(18.dp), rememberLazyListState((sel - 1).coerceAtLeast(0)), PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
        items(names.size) { i -> StyleCard(names[i], sel == i, Modifier.width(width), flat = flat, onPick = { onPick(i) }) { preview(i) } }
    }

/** 新手引导里的播放页样式 */
@Composable internal fun PlayerStyleLane() {
    val still = rememberStill()
    val shown = rememberStagger(PlayerLayout.STYLES.size)
    StyleLane(PlayerLayout.STYLES, PlayerLayout.style, if (Screen.wide) 220.dp else 128.dp, false, PlayerLayout::setStyle) { PlayerCardBody(it, still, it < shown) }
}

/** 歌词滚动样式：设置 → 歌词 和新手引导共用 */
@Composable internal fun LyricStyleLane() {
    val still = rememberStill()
    StyleLane(LyricPref.STYLES, LyricPref.style, if (Screen.wide) 200.dp else 158.dp, true, LyricPref::applyPreset) { StillLyricLook(it, still) }
}

/** 播放页样式的大图：左右滑着看，也能点两边露出来的那张或箭头；合适再点下面的按钮换上 */
@Composable fun StyleZoomPage(index: Int) {
    val p = c
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    val names = PlayerLayout.STYLES
    val shown = rememberStagger(1)
    val pager = rememberPagerState(index.coerceIn(names.indices)) { names.size }
    val at = pager.currentPage
    fun go(i: Int) { if (i in names.indices) scope.launch { pager.animateScrollToPage(i) } }
    Column(Modifier.fillMaxSize().padding(top = 16.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val w = minOf(maxWidth * .8f, maxHeight * stillRatio())
            HorizontalPager(pager, pageSize = PageSize.Fixed(w), contentPadding = PaddingValues(horizontal = (maxWidth - w) / 2), pageSpacing = 14.dp, beyondViewportPageCount = 1) { i ->
                val name = tr(names[i])
                Box(Modifier.width(w).semantics { contentDescription = name; selected = i == PlayerLayout.style }.then(if (i == at) Modifier else Modifier.press { go(i) })) {
                    PlayerCardBody(i, still, i == index || shown > 0) // 先画点开的那张，两边的等页面滑进来再画
                    Box(Modifier.matchParentSize().border(1.dp, p.l2))
                }
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconHit(NIcons.back, 18.dp, if (at > 0) p.k else p.l3) { go(at - 1) }
            T(tr(names[at]), 16, w = 700, align = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.width(150.dp))
            IconHit(NIcons.chevronRight, 18.dp, if (at < names.lastIndex) p.k else p.l3) { go(at + 1) }
        }
        val use = Modifier.padding(horizontal = Sz.PAGE).widthIn(max = 360.dp).fillMaxWidth()
        if (at == PlayerLayout.style) OutlineBtn("使用中", Btn.L, p.s, use) { } else FillBtn("使用", use, Btn.L) { PlayerLayout.setStyle(at) }
    }
}
