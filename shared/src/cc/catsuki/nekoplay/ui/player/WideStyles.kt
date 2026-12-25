package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ======================= 宽屏的封面沉浸 / YT Music / Spotify 样式 =======================
// 用的是手机那三页的零件（CoverPlayer.kt、YtmParts.kt、SpotifyParts.kt、SpotifyCards.kt），这里只管宽屏怎么摆：
// 左边封面和控制键，右边放手机上要切过去才看得到的歌词、评论、队列。
// 队列和评论盖在右边同一块地方，不像经典样式那样再加一栏：封面不用跟着缩，关掉就露出原来的歌词。
// 谁盖着谁由 wideView 决定，返回（NavBack.kt）和快捷键（InputBus.kt）按同样的顺序退。

/** 右边那一块放的是什么，后面的盖住前面的。LYRICS 只有 Spotify 用：它平时放的是卡片，点开歌词卡才是整块歌词 */
internal enum class WideView { MAIN, LYRICS, QUEUE, COMMENTS }

internal fun Nav.wideView(): WideView = when {
    comments != null -> WideView.COMMENTS
    side == 2 -> WideView.QUEUE
    lyrics && PlayerLayout.spotify -> WideView.LYRICS
    else -> WideView.MAIN
}

/** 右边那一块：盖上来的从右边滑进来，关掉时滑回去。评论自带底色 [commentsBg]，[commentsMod] 把它裁成一块面板 */
@Composable private fun WidePane(modifier: Modifier, commentsBg: Color, commentsMod: Modifier = Modifier, content: @Composable AnimatedContentScope.(WideView) -> Unit) {
    val nav = LocalNav.current
    val dark = c.dark
    AnimatedContent(nav.wideView() to nav.comments, modifier.clipToBounds(), transitionSpec = {
        if (targetState.first > initialState.first) (slideInHorizontally(Motion.page()) { it / 3 } + fadeIn(Motion.standard())) togetherWith fadeOut(Motion.quick())
        else fadeIn(Motion.standard()) togetherWith (slideOutHorizontally(Motion.standard()) { it / 3 } + fadeOut(Motion.quick()))
    }, label = "widePane") { (view, track) ->
        // 评论的发送键是强调色底白图标，YT Music / Spotify 的强调色就是白的，换成评论区「封面主色」那套配色才看得清
        if (track != null) CompositionLocalProvider(LocalPal provides commentCoverPal(commentsBg, dark)) {
            Box(Modifier.fillMaxSize().then(commentsMod)) { CommentsBody(track) { nav.comments = null } }
        } else content(view)
    }
}

/** 收起播放页（也可以按 Esc），固定在左上角 */
@Composable private fun WideClose(modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    Box(modifier.size(44.dp).press { nav.player = false }, contentAlignment = Alignment.Center) { NIcon(NIcons.chevronDown, 22.dp) }
}

/**
 * 封面沉浸：封面边长。设置里封面大小是默认的 80% 时顶到窗口上下边（最多占宽度的 56%），调小就跟着缩，
 * 调大是在又高又窄的窗口里再占宽一点。
 */
internal fun wideCoverSide(w: Dp, h: Dp, pct: Int): Dp =
    if (pct <= 80) minOf(h, w * .56f) * (pct / 80f) else minOf(h, w * (.56f + (pct - 80) * .003f))

/** YT Music / Spotify 左半边怎么摆：封面边长、控制键那一列多宽、封面和歌名是不是并排 */
internal class WideLeft(val cover: Dp, val col: Dp, val beside: Boolean)

/**
 * 左半边 [w] 宽、[h] 高，两边至少各留 [side]；歌名那一行高 [head]，控制键和留白共 [rest]。封面大小按设置里的比例，和经典样式一样；
 * 窗口矮到封面放不下 200dp 时，歌名挪到封面右边，省出来的高度给封面。
 */
private fun wideLeft(w: Dp, h: Dp, pct: Int, side: Dp, head: Dp, rest: Dp): WideLeft {
    val room = h - rest - head; val fit = w - side * 2
    if (room >= 200.dp) {
        val cover = minOf(maxOf((h - 290.dp) * (pct / 100f), 200.dp), room, fit)
        return WideLeft(cover, maxOf(cover, minOf(312.dp, fit)), false) // 封面小的时候，这一列也得放得下五个键
    }
    val col = minOf(420.dp, fit)
    return WideLeft((minOf(h - rest, col * .48f) * (pct / 80f).coerceAtMost(1f)).coerceAtLeast(96.dp), col, true)
}

/** YT Music：左上角的收起键宽 52dp，封面不碰到它；[YTM_PROG] + [YTM_CTRL] 上面还有两行胶囊按钮，换成三行时见 [CoverSlot] */
internal fun ytmLeft(w: Dp, h: Dp, pct: Int) = wideLeft(w, h, pct, side = 52.dp, head = 92.dp, rest = 248.dp)

/** Spotify：顶栏、进度条、控制键、最下面一行，高度见 SpotifyParts.kt */
internal fun spLeft(w: Dp, h: Dp, pct: Int) = wideLeft(w, h, pct, side = 32.dp, head = 72.dp, rest = 252.dp)

/** 左半边的封面：圆角、开合直飞的样子和手机上同一种样式一致 */
@Composable private fun WideSquare(t: Track, size: Dp, corner: Dp, style: HeroCoverStyle) {
    Box(Modifier.size(size).graphicsLayer { shape = RoundedCornerShape(corner); clip = true }
        .heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true, coverStyle = style)) {
        CompositionLocalProvider(LocalPal provides c.copy(k = Color.Transparent)) { CoverRevealSwitch(t.cover, size, t.title, revealKey = t.id) }
    }
}

/**
 * 封面占的那一格。胶囊按钮换成几行要看语言和字号，排之前不知道：先排封面以外的，剩下的高度才是封面的，
 * 放不下 [size] 就把封面缩小（上下仍共留 16dp），播放键不会被挤出窗口。
 */
@Composable private fun ColumnScope.CoverSlot(size: Dp, content: @Composable (Dp) -> Unit) =
    BoxWithConstraints(Modifier.weight(1f, fill = false)) { content(minOf(size, maxHeight - 16.dp).coerceAtLeast(48.dp)) }

/** 歌词下面紧挨着歌名，最后一行渐隐掉，免得贴着歌名切成半截 */
private fun Modifier.fadeBottom(h: Dp): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - h.toPx(), endY = size.height), blendMode = BlendMode.DstIn)
}

/** 封面沉浸里歌名和控制键那一块：左边和歌词的字对齐；最宽 [CTRL_MAX]，再宽时间和按钮就离得太远了 */
private val CTRL_PAD = 22.dp
private val CTRL_MAX = 680.dp

@Composable internal fun WideCoverBody(t: Track, st: PlayState, x: BtnCtx) {
    val nav = LocalNav.current
    val p = c
    // 和手机一样喜欢、评论在歌名右边，其余按「播放页按钮」里 PC 那套的顺序排在播放键下面
    val side = PlayerLayout.keys(true, "side"); val bottom = PlayerLayout.keys(true, "bottom")
    val like = listOf("like").filter { it in side + bottom }
    val sl = coverSlots(PlayerLayout.keys(true, "info") + like, side - "like", bottom - "like")
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val size = wideCoverSide(maxWidth, maxHeight, UiPref.coverPct)
        val fade = remember(p.page) { immersiveCoverFade(p.page, wide = true) }
        val above = maxHeight * .1f // 当前句往下让一点，和封面的视觉重心对上
        // 矮窗口里队列和评论只剩一两行，打开时先把下面的歌名和控制键收起来，整栏都给它们
        val controls = maxHeight >= 520.dp || nav.wideView() == WideView.MAIN
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(size).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Box(Modifier.requiredSize(size)
                    .heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true, coverStyle = HeroCoverStyle.Immersive)
                    .drawWithContent { drawContent(); fade.forEach { drawRect(it) } }) { Cover(t.cover, size, t.title, border = false, useThumbnail = true) }
            }
            // 右边就是手机的歌词页：上面歌词，下面歌名和控制键
            Column(Modifier.weight(1f).fillMaxHeight().padding(end = 24.dp)) {
                WidePane(Modifier.weight(1f).fillMaxWidth(), p.page, Modifier.padding(bottom = 8.dp)) { v ->
                    if (v == WideView.QUEUE) WideQueue(st, transition.currentState == EnterExitState.PreEnter)
                    else Box(Modifier.fillMaxSize().fadeBottom(28.dp)) { Lyrics(t, x.showTr, extraAbove = above) }
                }
                AnimatedVisibility(controls, enter = expandVertically(Motion.standard(), Alignment.Top) + fadeIn(Motion.standard()),
                    exit = shrinkVertically(Motion.standard(), Alignment.Top) + fadeOut(Motion.quick())) {
                    Column {
                        Row(Modifier.widthIn(max = CTRL_MAX).fillMaxWidth().padding(start = CTRL_PAD, end = 10.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) { CoverInfo(t, st, sl, x) }
                        // 自动隐藏控件时往下收，空出来的地方给歌词，歌名留着
                        val chrome = LocalLyricChrome.current
                        val keep = with(LocalDensity.current) { 32.dp.roundToPx() } + WindowInsets.navigationBars.getBottom(LocalDensity.current)
                        Column(Modifier.widthIn(max = CTRL_MAX).fillMaxWidth().lyricChromeCollapse({ chrome?.hide() ?: 0f }, keep).lyricChromeGuard(chrome)) { CoverControls(t, st, sl, x, CTRL_PAD) }
                    }
                }
            }
        }
        Row(Modifier.width(size).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            WideClose()
            T(coverTitle(st), 15, p.k.copy(alpha = .85f), 700, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
        }
    }
}

@Composable internal fun WideYtmBody(t: Track, st: PlayState, x: BtnCtx) = CompositionLocalProvider(LocalPal provides ytmPal(c)) {
    val nav = LocalNav.current
    val p = c
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(ytmGradient(p.page)) }) {
        val at = ytmLeft(maxWidth / 2, maxHeight, UiPref.coverPct)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding(), Arrangement.Center, Alignment.CenterHorizontally) {
                val more: @Composable () -> Unit = {
                    VolumeBtn()
                    DeviceBtn(44.dp)
                    Box(Modifier.size(44.dp).press(haptic = true) { playerMore(nav, t) }, contentAlignment = Alignment.Center) { NIcon(NIcons.more, 22.dp) }
                }
                if (at.beside) CoverSlot(at.cover) { cover ->
                    Row(Modifier.width(at.col), verticalAlignment = Alignment.CenterVertically) {
                        WideSquare(t, cover, 10.dp, HeroCoverStyle.Ytm)
                        Column(Modifier.weight(1f).padding(start = 18.dp)) { YtmInfo(t, st); Row(Modifier.offset(x = (-11).dp)) { more() } }
                    }
                } else {
                    CoverSlot(at.cover) { WideSquare(t, it, 10.dp, HeroCoverStyle.Ytm) }
                    Row(Modifier.width(at.col).padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { YtmInfo(t, st) }; more() }
                }
                Column(Modifier.width(at.col).lyricChromeFade(LocalLyricChrome.current)) {
                    YtmChipsWrap(t, st, Modifier.padding(vertical = 8.dp))
                    Column(Modifier.fillMaxWidth().height(YTM_PROG.dp), verticalArrangement = Arrangement.Center) { YtmProgress(t) }
                    Box(Modifier.fillMaxWidth().height(YTM_CTRL.dp)) { YtmControls(st, 0.dp) }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(end = 24.dp)) {
                YtmTabs(listOf(tr("歌词"), tr("接下来播放")), when (nav.wideView()) { WideView.QUEUE -> 1; WideView.COMMENTS -> -1; else -> 0 }) { i ->
                    nav.comments = null
                    if (i == 1) nav.side = 2 else if (nav.side == 2) nav.side = 0
                }
                WidePane(Modifier.weight(1f).fillMaxWidth(), p.page, Modifier.padding(top = 12.dp, bottom = 16.dp).clip(RoundedCornerShape(12.dp))) { v ->
                    if (v == WideView.QUEUE) YtmQueue(st)
                    else Box(Modifier.fillMaxSize()) {
                        Lyrics(t, x.showTr)
                        YtmTrPill(t, x.showTr, x.toggleTr)
                    }
                }
            }
        }
        WideClose(Modifier.padding(8.dp))
    }
}

@Composable internal fun WideSpBody(t: Track, st: PlayState, x: BtnCtx) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val lines by rememberLyricLines(t.id)
    val sung = remember(lines) { spSungLines(lines) }
    val index = rememberLyricIndex(sung, LyricOffset.of(t.id))
    if (LocalStill.current == null) DisposableEffect(Unit) { onDispose { SpPanel.dismiss() } }
    BoxWithConstraints(Modifier.fillMaxSize().background(sp.base).drawBehind { drawRect(spGradient(p.page, sp.base)) }) {
        val halfW = maxWidth / 2
        val at = spLeft(halfW, maxHeight, UiPref.coverPct)
        val cardH = (maxHeight * .5f).coerceIn(200.dp, 440.dp)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                SpTopBar(t, st)
                // 歌名、进度条这些零件左右各自留了 24dp，这一列比封面宽 48dp 才和封面对齐
                Column(Modifier.weight(1f).width(minOf(at.col + 48.dp, halfW)), Arrangement.Center, Alignment.CenterHorizontally) {
                    if (at.beside) Row(Modifier.padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                        WideSquare(t, at.cover, 8.dp, HeroCoverStyle.Spotify)
                        Box(Modifier.weight(1f)) { SpInfo(t, st) }
                    } else {
                        WideSquare(t, at.cover, 8.dp, HeroCoverStyle.Spotify)
                        Spacer(Modifier.height(8.dp))
                        SpInfo(t, st)
                    }
                    Column(Modifier.lyricChromeFade(LocalLyricChrome.current)) { SpProgress(t); SpControls(st); SpActions(t) }
                }
            }
            val panel = Modifier.padding(top = 16.dp, bottom = 16.dp).clip(RoundedCornerShape(12.dp))
            WidePane(Modifier.weight(1f).fillMaxHeight().padding(end = 24.dp), spCard(sp), panel) { v ->
                when (v) {
                    WideView.QUEUE -> {
                        val ls = rememberLazyListState()
                        val kit = rememberQueueKit(st, ls, st.index + 1)
                        SpSidePanel(tr("队列"), panel.background(spCard(sp)), close = { nav.side = 0 },
                            tail = { QueueHeadTools(kit, st, playerSource(st)?.displayName() ?: tr("播放列表")) }) { SpQueueBody(st, ls, kit) }
                    }
                    WideView.LYRICS -> SpSidePanel(tr("歌词"), panel.background(spLyricBg(sp)), close = { nav.lyrics = false }, tail = {
                        if (hasLyricTr(t.id)) LyricTrBtn(x.showTr, x.toggleTr)
                    }) { Box(Modifier.weight(1f).fillMaxWidth()) { Lyrics(t, x.showTr) } }
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp).navigationBarsPadding(),
                        Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                        val card = Modifier.widthIn(max = 680.dp)
                        Box(card) { SpLyricsCard(t.id, sung, index, cardH) }
                        Box(card) { SpArtistCard(t) }
                        Box(card) { SpCreditsCard(t) }
                    }
                }
            }
        }
        AnimatedVisibility(SpPanel.share, Modifier.fillMaxSize(),
            enter = slideInVertically(Motion.standard()) { it } + fadeIn(Motion.standard()), exit = slideOutVertically(Motion.quick()) { it } + fadeOut(Motion.quick())) {
            key(t.id) { SpSharePanel(t, 0.dp, 0.dp) }
        }
    }
}

/** 右边的一整块圆角面板：标题一行（右上角关闭）+ 内容 */
@Composable private fun SpSidePanel(title: String, modifier: Modifier, close: () -> Unit, tail: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            T(title, 20, c.k, 800, modifier = Modifier.weight(1f))
            tail()
            CloseBtn(onClick = close)
        }
        content()
    }
