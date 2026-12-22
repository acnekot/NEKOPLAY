package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** 设置页（含它下面的各级子页）里不显示底部迷你播放条 / 电脑版底部播放条 */
val Nav.inSettings: Boolean get() = stack.any { it == Page.Settings || it is Page.SetSub }

/** Spotify 主页顶上的筛选标签：0 全部 / 1 音乐（单曲） / 2 歌单 */
object SpHome {
    val CHIPS = listOf("全部", "音乐", "歌单")
    var filter by mutableIntStateOf(0)
}

/** Spotify 主页顶部渐变的起始色（顶栏和主页共用） */
internal fun spHomeTint(p: Pal): Color = p.p.copy(alpha = if (p.dark) .22f else .14f)

/** 底栏三项的视觉顺序（tab 值）：Spotify 主页 / 搜索 / 曲库，YT Music 主页 / 探索 / 曲库 */
internal val themedTabs = listOf(0, 2, 1)
internal fun tabPos(tab: Int) = if (AppTheme.thirdTab) themedTabs.indexOf(tab).coerceAtLeast(0) else tab.coerceIn(0, 1)

// ======================= 顶栏 =======================

/** Spotify / YT Music 的手机顶栏；进子页面时收起来（子页面有自己的返回栏） */
@Composable fun ThemedTopBar() {
    val nav = LocalNav.current
    val p = c
    // Spotify 主页顶上的主色渐变从顶栏就开始，和主页里那层接上
    val bg = if (AppTheme.spotify && nav.tab == 0 && nav.stack.isEmpty()) spHomeTint(p).compositeOver(p.page) else p.page
    Column(Modifier.fillMaxWidth().background(bg).statusBarsPadding()) {
        AnimatedVisibility(nav.stack.isEmpty(), enter = expandVertically(Motion.standard()) + fadeIn(Motion.quick()), exit = shrinkVertically(Motion.standard()) + fadeOut(Motion.quick())) {
            if (AppTheme.spotify) SpotifyTopRow() else YtmTopRow()
        }
    }
}

/** Spotify：头像在最左（点开账号菜单），主页跟着筛选标签，搜索 / 曲库是大标题 */
@Composable private fun SpotifyTopRow() {
    val nav = LocalNav.current
    val p = c
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).press { nav.menu = !nav.menu }, contentAlignment = Alignment.Center) { Box(Modifier.clip(CircleShape)) { Avatar(32.dp, 14) } }
        Spacer(Modifier.width(10.dp))
        when (nav.tab) {
            0 -> LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(SpHome.CHIPS) { i, l -> PillChip(tr(l), SpHome.filter == i) { SpHome.filter = i } }
            }
            2 -> T(tr("搜索"), Fs.PAGE, w = 800, modifier = Modifier.weight(1f))
            else -> {
                // 曲库页自己有大标题，顶栏只留头像和搜索
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(44.dp).press(.92f) { nav.tab = 2 }, contentAlignment = Alignment.Center) { NIcon(NIcons.search, 22.dp, p.k) }
            }
        }
    }
}

/** YT Music：左边应用名，右边投放、搜索、头像 */
@Composable private fun YtmTopRow() {
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        T("NEKOPLAY", Fs.HEAD, w = 800, ls = .01f, modifier = Modifier.press { nav.player = false; nav.stack.clear(); nav.tab = 0 })
        Spacer(Modifier.weight(1f))
        DeviceBtn(44.dp)
        Box(Modifier.size(44.dp).press(.92f) { nav.player = false; nav.push(Page.Search) }, contentAlignment = Alignment.Center) { NIcon(NIcons.search, 22.dp, c.k) }
        Box(Modifier.size(44.dp).press { nav.menu = !nav.menu }, contentAlignment = Alignment.Center) { Box(Modifier.clip(CircleShape)) { Avatar(30.dp, 13) } }
        Spacer(Modifier.width(4.dp))
    }
}

/** 圆角胶囊标签：Spotify 选中是主色底，YT Music 选中是反色底 */
@Composable fun PillChip(label: String, on: Boolean, onClick: () -> Unit) {
    val p = c
    val bg = if (on) (if (AppTheme.spotify) p.p else p.k) else p.sheet
    val fg = if (on) (if (AppTheme.spotify) (if (p.dark) Color.Black else Color.White) else p.page) else p.k
    Box(Modifier.height(32.dp).clip(RoundedCornerShape(if (AppTheme.spotify) 16.dp else 8.dp)).background(bg).press(.96f, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center) { T(label, 13, fg, 600, lines = 1) }
}

// ======================= 底栏 =======================

/** Spotify / YT Music 底栏：三项图标 + 小字，选中项变亮，没有色块 */
@Composable fun ThemedBottomNav() {
    val nav = LocalNav.current
    val p = c
    val active = nav.stack.isEmpty()
    val items = if (AppTheme.spotify) listOf(Triple(NIcons.home, "主页", 0), Triple(NIcons.search, "搜索", 2), Triple(NIcons.library, "曲库", 1))
        else listOf(Triple(NIcons.home, "主页", 0), Triple(NIcons.globe, "探索", 2), Triple(NIcons.library, "曲库", 1))
    val bg = if (AppTheme.spotify) p.page else barBg()
    Row(Modifier.fillMaxWidth().background(bg).drawBehind { if (AppTheme.ytm) drawRect(p.l1, size = Size(size.width, 1.dp.toPx())) }
        .navigationBarsPadding().height(58.dp)) {
        items.forEach { (icon, label, k) ->
            val on = nav.tab == k && active
            val sel = animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "tnb$k")
            val fg = if (on) p.k else p.s
            Column(Modifier.weight(1f).fillMaxHeight().press(haptic = true) { nav.stack.clear(); nav.tab = k },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.graphicsLayer { val s = 1f + .08f * sel.value; scaleX = s; scaleY = s }) { NIcon(icon, 23.dp, fg) }
                Spacer(Modifier.height(3.dp))
                T(tr(label), 11, fg, if (on) 700 else 500)
            }
        }
    }
}

// ======================= 迷你播放条 =======================

/** 播放进度（0..1），只在绘制阶段读，不让整条重组 */
@Composable private fun progressState(durMs: Long): State<Float> {
    val dur = durMs.coerceAtLeast(1L)
    return remember(dur) { Now.position.map { (it.toFloat() / dur).coerceIn(0f, 1f) }.distinctUntilChanged() }.collectAsState((Now.position.value.toFloat() / dur).coerceIn(0f, 1f))
}

/** 横滑切歌：左滑下一首、右滑上一首（Spotify 迷你条的手势） */
private fun Modifier.swipeSkip(fm: Boolean, onDx: (Float) -> Unit): Modifier = pointerInput(fm) {
    var acc = 0f
    detectHorizontalDragGestures(
        onDragStart = { acc = 0f },
        onDragEnd = {
            val th = 64.dp.toPx()
            if (acc < -th) Ctl.next() else if (acc > th && !fm) Ctl.prev()
            acc = 0f; onDx(0f)
        },
        onDragCancel = { acc = 0f; onDx(0f) },
    ) { ch, dx -> ch.consume(); acc += dx; onDx(acc) }
}

/** Spotify 迷你条：悬浮的圆角卡片，进度线贴在卡片底边；左右滑切歌，点开播放页 */
@Composable fun SpotifyMiniBar(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val frac = progressState(t.durationMs)
    var dx by remember { mutableFloatStateOf(0f) }
    val card = androidx.compose.ui.graphics.lerp(p.sheet, p.p, if (p.dark) .10f else .06f)
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).height(56.dp).clip(RoundedCornerShape(8.dp)).background(card)
        .swipeSkip(st.fm) { dx = it }
        .press { SharedHero.capture("now:${t.id}", t.cover, t.title, tag = "mini"); nav.lyrics = false; nav.player = true }) {
        Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 4.dp).graphicsLayer { translationX = dx * .35f; alpha = 1f - (kotlin.math.abs(dx) / 600f).coerceAtMost(.5f) },
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clip(RoundedCornerShape(4.dp))) {
                Cover(t.cover, 40.dp, t.title, border = false, modifier = Modifier.heroAnchor("now:${t.id}", t.cover, t.title, tag = "mini", priority = 2, unclipped = true))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { T(t.title, 14, w = 700); T(playbackArtist(t.artist, st.playbackBadge), 12, p.s) }
            DeviceBtn(40.dp, mini = true)
            Box(Modifier.size(44.dp, 48.dp).press(haptic = true) { Ctl.toggle() }, contentAlignment = Alignment.Center) { NIcon(if (st.playing) NIcons.pause else NIcons.play, 22.dp) }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp).height(2.dp).drawBehind {
            drawRect(p.k.copy(alpha = .22f))
            drawRect(p.k, size = Size(size.width * frac.value, size.height))
        })
    }
}

/** YT Music 迷你条：铺满宽度，进度线在顶边；上滑打开播放页 */
@Composable fun YtmMiniBar(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val frac = progressState(t.durationMs)
    fun open() { SharedHero.capture("now:${t.id}", t.cover, t.title, tag = "mini"); nav.lyrics = false; nav.player = true }
    Box(Modifier.fillMaxWidth().height(64.dp).background(p.sheet).drawBehind {
        drawRect(p.k.copy(alpha = .18f), size = Size(size.width, 2.dp.toPx()))
        drawRect(p.k, size = Size(size.width * frac.value, 2.dp.toPx()))
    }.pointerInput(Unit) {
        var acc = 0f
        detectVerticalDragGestures(onDragStart = { acc = 0f }, onDragEnd = { if (acc < -36.dp.toPx()) open() }) { ch, dy -> ch.consume(); acc += dy }
    }.press { open() }) {
        Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clip(RoundedCornerShape(3.dp))) {
                Cover(t.cover, 44.dp, t.title, border = false, modifier = Modifier.heroAnchor("now:${t.id}", t.cover, t.title, tag = "mini", priority = 2, unclipped = true))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { T(t.title, 15, w = 600); T(playbackArtist(t.artist, st.playbackBadge), 12, p.s) }
            DeviceBtn(40.dp, mini = true)
            Box(Modifier.size(44.dp, 48.dp).press(haptic = true) { Ctl.toggle() }, contentAlignment = Alignment.Center) { NIcon(if (st.playing) NIcons.pause else NIcons.play, 24.dp) }
            Box(Modifier.size(44.dp, 48.dp).press(haptic = true) { Ctl.next() }, contentAlignment = Alignment.Center) { NIcon(NIcons.next, 20.dp) }
        }
    }
}

/** 宽屏侧栏的选中底：Spotify / YT Music 用圆角浅底块，其它主题仍是主色块 */
internal fun sideHighlight(p: Pal): Color = if (AppTheme.custom) p.sheet else p.p
internal fun sideOnFg(p: Pal): Color = if (AppTheme.custom) p.k else Color.White
