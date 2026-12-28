package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

// ======================= 封面沉浸式播放页（手机竖屏；宽屏版面在 WideStyles.kt，用同一套零件） =======================
// 封面铺满宽度、上下渐隐进封面主色；歌名歌手靠左，喜欢 / 评论在右；进度条下面一行时间和音质；
// 主控制一行（模式、上一首、播放、下一首、列表），其余按钮排在最下面一行。

/** 封面主色压暗成背景 */
internal fun coverBg(argb: Int): Color = Monet.coverDark(argb)

/** 背景是封面主色时用的配色：文字一律浅色 */
internal fun coverPal(bg: Color) = Dark.copy(
    k = Color.White, p = Color(0xFFFF4E6B), s = Color.White.copy(alpha = .6f), s2 = Color.White.copy(alpha = .75f),
    l1 = Color.White.copy(alpha = .1f), l2 = Color.White.copy(alpha = .18f), l3 = Color.White.copy(alpha = .26f),
    bar = bg, tagBg = Color.White, tagFg = bg, hl = Color.White.copy(alpha = .12f), ph = Color.White.copy(alpha = .08f), page = bg, sheet = bg,
)

/** 播放页套一层封面主色配色（封面沉浸 / YT Music / Spotify 样式） */
@Composable fun CoverTheme(content: @Composable () -> Unit) {
    val style = PlayerLayout.style
    if (!PlayerLayout.tints(style)) { content(); return }
    val url by remember { Now.state.map { it.current?.cover }.distinctUntilChanged() }.collectAsState(Now.state.value.current?.cover)
    var seed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(url, Monet.algo) { seed = url?.let { Monet.fromCover(it) } }
    val bg by animateColorAsState(playerTint(style, seed), Motion.timed(700), label = "coverBg")
    SideEffect { CoverTint.bg = bg }
    TintedTheme(style, seed, bg, content)
}

/** 播放页样式 [style] 用封面主色 [seed] 调出来的底色；还没取到色时各有一个备用色 */
@Composable internal fun playerTint(style: Int, seed: Int?): Color {
    val dark = c.dark
    val sp = style == 4; val ytm = style == 3
    val fallback = Color(if (sp) (if (dark) 0xFF3A3A3A else 0xFFE4E4E4) else if (ytm) 0xFF242424 else 0xFF1C2030)
    return remember(seed, Monet.algo, sp, ytm, dark) {
        seed?.let { if (sp) spTop(it, dark) else if (ytm) ytmBg(it) else coverBg(it) } ?: fallback
    }
}

/** 底色定下来以后，这种样式的文字、按钮用什么颜色；播放页和样式预览共用 */
@Composable internal fun TintedTheme(style: Int, seed: Int?, bg: Color, content: @Composable () -> Unit) {
    // Spotify 样式：深浅跟全局主题，深色版用近黑底色，歌词卡从封面取色
    val outer = c
    val dark = outer.dark
    if (style == 4) {
        val base = if (outer.dark) Color(0xFF101010) else outer.page
        val accent = if (outer.dark) Color(0xFF1ED760) else Color(0xFF087638)
        val lyric = remember(seed, dark) {
            seed?.let { Color(ColorPick.tone(it, if (dark) .37 else .87, 1.35, maxC = .16)) }
        }
        val colors = SpColors(base, accent, bg, outer.dark, lyric)
        CompositionLocalProvider(LocalPal provides spPal(bg, outer.dark), LocalSp provides colors, content = content)
    } else CompositionLocalProvider(LocalPal provides coverPal(bg), content = content)
}

/** 封面主色：封面沉浸开着时由 CoverTheme 写入，主界面顶栏跟着过渡过去 */
object CoverTint { var bg by mutableStateOf<Color?>(null) }

/** 主界面顶栏：播放页是封面沉浸时，背景和文字颜色跟着播放页开合渐变到封面主色 */
@Composable fun CoverBarTint(content: @Composable (bg: Color) -> Unit) {
    val nav = LocalNav.current
    val tint = CoverTint.bg
    val target = if (nav.player && PlayerLayout.tinted && !Screen.wide && !Screen.short && !YtmPanel.hidesTop() && tint != null) 1f else 0f
    val f = if (MotionEffects.effectiveCoverTransition == CoverTransition.CUT) target
        else androidx.compose.animation.core.animateFloatAsState(target, Motion.timed(380), label = "barTint").value
    // 只换配色，顶栏一直是同一份：分两个分支写，开合播放页时整条会重建，搜索按钮收起的动画也断了
    val on = f > 0f && tint != null
    val pal = if (on) c.copy(k = androidx.compose.ui.graphics.lerp(c.k, Color.White, f)) else c
    val bg = barBg().let { if (on) androidx.compose.ui.graphics.lerp(it, tint, f) else it }
    CompositionLocalProvider(LocalPal provides pal) { content(bg) }
}

/**
 * 电脑的标题栏在播放页上面一直露着：播放页用封面主色当背景时，标题栏跟着铺成同一个颜色，字按底色深浅取白或深。
 * 「始终使用手机布局」时播放页只占中间一条，窗口比它宽就不染，免得标题栏单独横着一条颜色。
 */
@Composable internal fun ChromeTint(content: @Composable () -> Unit) {
    val nav = LocalNav.current
    val tint = CoverTint.bg
    var fits by remember { mutableStateOf(true) }
    val paneW = with(LocalDensity.current) { PHONE_PANE.toPx() }
    val framed = Plat.isDesktop && UiPref.desktopPhoneLayout && !fits
    val target = if (nav.player && PlayerLayout.tinted && !framed && tint != null) 1f else 0f
    val f = if (MotionEffects.effectiveCoverTransition == CoverTransition.CUT) target
        else androidx.compose.animation.core.animateFloatAsState(target, tween(380), label = "chromeTint").value
    // 只换配色，标题栏一直是同一份：分两个分支写会整条重建，搜索按钮的收起动画断掉，头像闪一下
    val pal = if (f <= 0f || tint == null) c
        else c.copy(k = androidx.compose.ui.graphics.lerp(c.k, if (tint.luminance() > .4f) Color(0xFF121212) else Color.White, f))
    Box(Modifier.fillMaxWidth().onSizeChanged { fits = it.width <= paneW }.drawBehind { if (f > 0f && tint != null) drawRect(tint, alpha = f) }) {
        CompositionLocalProvider(LocalPal provides pal, content = content)
    }
}

/** 电脑「始终使用手机布局」时中间那一条的最大宽度 */
internal val PHONE_PANE = 600.dp

internal fun QueueSrc.displayName(): String = when (kind) {
    "d" -> if (sub == "daily") tr("每日推荐") else name
    "recap" -> trf("%s 年度总结", id)
    "home", "style", "local", "dl", "stats", "history", "other" -> tr(name)
    else -> name
}

@Composable internal fun playerSource(st: PlayState): QueueSrc? {
    if (st.fm || st.mode == Mode.HEARTBEAT) return null
    val remote by remember { Remote.active.map { it != null }.distinctUntilChanged() }.collectAsState(Now.remote)
    if (remote) return null
    val src by QueueHistory.current.collectAsState()
    return src?.takeIf { it.name.isNotBlank() && QueueHistory.owns(st) }
}

/** 顶栏标题：心动模式显示「我喜欢的音乐 · 心动推荐」 */
@Composable fun coverTitle(st: PlayState): String {
    if (st.mode == Mode.HEARTBEAT) {
        val pls by Store.playlists.collectAsState()
        return Heartbeat.likedFor(st.current).let { id -> pls.firstOrNull { it.id == id }?.name?.let { "$it · " }.orEmpty() } + tr("心动推荐")
    }
    if (st.fm) return tr("私人 FM")
    return playerSource(st)?.displayName() ?: tr("正在播放")
}

/** 顶栏标题换字：旧的往上淡出、新的从下面淡入（只在绘制层读进度） */
internal fun Modifier.swapOut(lt: () -> Float) = graphicsLayer { val v = lt(); alpha = (1f - v / .6f).coerceIn(0f, 1f); translationY = -6.dp.toPx() * v }
internal fun Modifier.swapIn(lt: () -> Float) = graphicsLayer { val v = lt(); alpha = ((v - .4f) / .6f).coerceIn(0f, 1f); translationY = 6.dp.toPx() * (1f - v) }

/** 封面沉浸的顶栏：「正在播放」和「歌词」跟着切换进度交叉淡入 */
@Composable internal fun CoverTopTitle(base: String, lt: () -> Float) {
    val col = c.k.copy(alpha = .85f)
    Box(contentAlignment = Alignment.Center) {
        T(base, 15, col, 700, modifier = Modifier.swapOut(lt))
        T(tr("歌词"), 15, col, 700, modifier = Modifier.swapIn(lt))
    }
}

/** 封面换成歌词时封面的样子：缩小一点、往上收、淡出（v 是切换进度 0..1） */
internal data class CoverFx(val alpha: Float, val scale: Float, val dy: Float)
internal fun coverFx(v: Float) = CoverFx((1f - v / .7f).coerceIn(0f, 1f), 1f - .1f * v, -.06f * v)

/** 歌词进来的样子：后半段淡入，从下面 24dp 滑上来 */
internal fun lyricsFx(v: Float) = ((v - .35f) / .65f).coerceIn(0f, 1f).let { a -> a to (1f - a) }

/** 封面沉浸布局里各槽位的按钮怎么摆 */
internal data class CoverSlots(val info: List<String>, val mode: Boolean, val queue: Boolean, val extra: List<String>)
internal fun coverSlots(title: List<String>, left: List<String>, right: List<String>): CoverSlots {
    val bottom = left + right
    return CoverSlots(title + listOf("comment").filter { it in bottom }, "mode" in bottom, "queue" in bottom, bottom.filter { it != "mode" && it != "queue" && it != "comment" })
}

/** 封面沉浸布局里封面相对居中位置往上提的最大距离 */
internal val COVER_LIFT = 24.dp

/**
 * 封面沉浸布局的歌名：太长时跑马灯滚动，长按复制。
 * 长按挂在跑马灯外层：press 按下时会往自己的修饰链里插一层 graphicsLayer，
 * 以前 press 挂在 basicMarquee 里面，按下（长按复制）时整个进程栈溢出闪退（桌面测试里复现过：Linux SIGSEGV、Windows 0xC00000FD）。
 */
@Composable internal fun CoverMarqueeTitle(title: String, onMore: () -> Unit, onCopy: () -> Unit) =
    Box(Modifier.press(onLong = onCopy, onClick = onMore)) { T(title, 21, c.k, 800, modifier = if (LocalStill.current != null) Modifier else Modifier.basicMarquee()) }

/**
 * 封面渐隐进背景色的蒙层，播放页和开合直飞的浮层共用，落地时才不会变样。
 * 手机上下渐隐；宽屏封面贴着左边，右边一大段渐隐进歌词那一侧，上下各收一小段接住标题栏和窗口底边。
 */
internal fun immersiveCoverFade(bg: Color, wide: Boolean): List<Brush> {
    val clear = bg.copy(alpha = 0f)
    if (!wide) return listOf(Brush.verticalGradient(0f to bg, .14f to clear, .6f to clear, 1f to bg))
    return listOf(
        Brush.horizontalGradient(.55f to clear, .72f to bg.copy(alpha = .3f), .87f to bg.copy(alpha = .74f), 1f to bg),
        Brush.verticalGradient(0f to bg, .14f to clear, .88f to clear, 1f to bg),
    )
}

/**
 * 歌词页底部歌名左边的小封面：切到歌词时大封面缩小飞到这里，切回封面时从这里飞回去。
 * 小封面那一格自己不画东西，只占位置、接点击；画的始终是大封面那一层，所以开合直飞也从这里起飞。
 */
internal class CoverDock {
    /** 封面区（歌词 + 大封面那一块）的坐标，小封面和大封面的位置都相对它算 */
    var area: LayoutCoordinates? = null
    /** 小封面那一格在封面区里的位置；还没排好时是 null，封面按老样子淡出 */
    var slot by mutableStateOf<Rect?>(null)
    /** 大封面没变换时左上角在封面区里的位置 */
    var cover by mutableStateOf(Offset.Zero)
}

/** 歌词页底部小封面的边长和它跟歌名的间距 */
internal val COVER_DOCK = 48.dp
internal val COVER_DOCK_GAP = 12.dp

/** 大封面飞向小封面：dx / dy 是相对原位置的平移，scale 以左上角为原点；mask 是封面上下渐隐蒙层的浓度 */
internal data class CoverDockFx(val dx: Float, val dy: Float, val scale: Float, val mask: Float)
internal fun coverDockFx(v: Float, from: Offset, side: Float, to: Rect): CoverDockFx {
    val e = v.coerceIn(0f, 1f)
    val scale = 1f + (to.width / side.coerceAtLeast(1f) - 1f) * e
    return CoverDockFx((to.left - from.x) * e, (to.top - from.y) * e, scale, 1f - e)
}

@Composable internal fun CoverPlayerBody(t: Track, st: PlayState, showTr: Boolean, lt: () -> Float, dock: CoverDock = remember { CoverDock() }, toggleTr: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val x = BtnCtx(t, st, showTr, toggleTr)
    val sl = coverSlots(PlayerLayout.keys(false, "title"), PlayerLayout.keys(false, "left"), PlayerLayout.keys(false, "right"))
    val docked = dock.slot != null
    val toCover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(Modifier.fillMaxSize()) {
        // 封面区排在歌名那一行上面画（zIndex），封面才能飞到下面的小封面上；
        // 平时裁到封面区，切歌词时裁剪范围跟着往下放开到小封面底边
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().zIndex(1f).onPlaced { dock.area = it }.graphicsLayer {
            val e = lt().coerceIn(0f, 1f)
            val s = dock.slot
            clip = true
            shape = if (e <= 0f || s == null) RectangleShape else {
                val bottom = size.height + (s.bottom - size.height).coerceAtLeast(0f) * e
                GenericShape { sz, _ -> addRect(Rect(0f, 0f, sz.width, maxOf(sz.height, bottom))) }
            }
        }) {
            val side = maxWidth
            // 居中时封面看着偏低，往上提一点：最多 24dp，且不超过上方留白，矮屏没留白时不动
            val lift = ((maxHeight - side) / 2).coerceIn(0.dp, COVER_LIFT)
            // 封面：铺满宽度，上下渐隐进背景色；点一下切歌词。切到歌词时缩小飞到底部歌名左边（CoverDock）
            // 封面状态下封面在最上层，点得到；歌词状态下封面已经在小封面那格（点击按变换后的位置算），歌词照样点得到
            Box(Modifier.align(Alignment.Center).offset(y = -lift).requiredSize(side).zIndex(if (nav.lyrics && !docked) 0f else 1f)
                .onPlaced { lc -> dock.area?.takeIf { it.isAttached && lc.isAttached }?.let { dock.cover = it.localPositionOf(lc, Offset.Zero) } }
                .graphicsLayer {
                    val v = lt(); val s = dock.slot
                    if (s == null) {
                        val f = coverFx(v); alpha = f.alpha; scaleX = f.scale; scaleY = f.scale; translationY = f.dy * size.height
                    } else {
                        val f = coverDockFx(v, dock.cover, size.width, s)
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = f.dx; translationY = f.dy; scaleX = f.scale; scaleY = f.scale
                    }
                }
                // 歌词页收起播放页时封面从小封面飞回底栏：按普通方块封面飞，不再从看不见的大封面位置淡入
                .heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true,
                    coverStyle = if (nav.lyrics && docked) HeroCoverStyle.Plain else HeroCoverStyle.Immersive)
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { nav.lyrics = !nav.lyrics }
                .drawWithContent {
                    drawContent()
                    val m = if (dock.slot == null) 1f else 1f - lt().coerceIn(0f, 1f)
                    if (m > 0f) immersiveCoverFade(p.page, wide = false).forEach { drawRect(it, alpha = m) }
                }) {
                Cover(t.cover, side, t.title, border = false, useThumbnail = true)
                MotionCover(t.id)
            }
            // 封面状态下保留上划热区，淡出结束后卸载歌词
            Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { val (a, rest) = lyricsFx(lt()); alpha = a; translationY = 24.dp.toPx() * rest }
                .then(if (nav.lyrics) Modifier else Modifier.swipeUpOpen(UiPref.swipeComments, catchAll = true) {
                    // 封面页往上划打开评论区：这层吞掉了落在歌词上的触摸，所以由它自己认上划（PlayerSheet.kt）
                    if (nav.player) Now.state.value.current?.let { nav.comments = it }
                })) {
                Lyrics(t, showTr, active = nav.lyrics) { nav.lyrics = false }
            }
        }
        // 小封面（歌词页才露出来）+ 歌名 + 歌手，右边喜欢 / 评论
        Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // 只占位置：宽度跟着切换进度从 0 长到 48 + 12，歌名跟着往右让；格子本身固定在最左边，封面飞过来落在这里
            Box(Modifier.layout { m, cs ->
                val pl = m.measure(cs)
                val w = ((pl.width + COVER_DOCK_GAP.roundToPx()) * lt().coerceIn(0f, 1f)).roundToInt()
                layout(w, pl.height) { pl.place(0, 0) }
            }.onPlaced { lc -> dock.area?.takeIf { it.isAttached && lc.isAttached }?.let { dock.slot = it.localBoundingBoxOf(lc, clipBounds = false) } }
                .size(COVER_DOCK)
                .then(if (nav.lyrics) Modifier.clickable(toCover, null) { nav.lyrics = false } else Modifier))
            CoverInfo(t, st, sl, x)
        }
        // 歌词页自动隐藏控件：往下收、淡出，歌词区跟着变高；收起后歌名底下还留 32dp 再加手势条那一截，歌名不贴底
        val chrome = LocalLyricChrome.current
        val dens = LocalDensity.current
        val navKeep = WindowInsets.navigationBars.getBottom(dens) + with(dens) { 32.dp.roundToPx() }
        Column(Modifier.fillMaxWidth().lyricChromeCollapse({ chrome?.hide() ?: 0f }, navKeep).lyricChromeGuard(chrome)) { CoverControls(t, st, sl, x) }
    }
}

/** 歌名（点了打开「更多」）和歌手，右边是歌名旁的按钮；放进外面的 Row 里 */
@Composable internal fun RowScope.CoverInfo(t: Track, st: PlayState, sl: CoverSlots, x: BtnCtx) {
    val nav = LocalNav.current
    val p = c
    val copy = rememberCopy()
    Column(Modifier.weight(1f)) {
        CoverMarqueeTitle(t.title, { playerMore(nav, t) }) { copy(t.title, "歌名") }
        Row(Modifier.padding(top = 4.dp).press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) }, verticalAlignment = Alignment.CenterVertically) {
            T(playbackArtist(t.artist, st.playbackBadge), 15, p.s, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 14.dp, p.s)
        }
    }
    sl.info.forEach { PBtn(it, x) }
}

/** 进度条、时间和音质，主控制一行，其余按钮一行 */
@Composable internal fun CoverControls(t: Track, st: PlayState, sl: CoverSlots, x: BtnCtx, pad: Dp = Sz.PAGE) {
    val p = c
    Column(Modifier.fillMaxWidth().padding(horizontal = pad).navigationBarsPadding()) {
        Spacer(Modifier.height(18.dp))
        var scrub by remember { mutableStateOf<Float?>(null) }
        CompositionLocalProvider(LocalPal provides p.copy(p = Color.White.copy(alpha = .9f), l3 = Color.White.copy(alpha = .2f))) { ScrubBar(t.durationMs) { scrub = it } }
        CoverTimeRow(t.durationMs, scrub, st)
        Spacer(Modifier.height(12.dp))
        val ctl = PlayerLayout.ctrlFor(1)
        Row(Modifier.fillMaxWidth().height(maxOf(72.dp, playTrioHeight(ctl))), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (sl.mode) PBtn("mode", x) else Spacer(Modifier.width(44.dp))
            PlayTrio(ctl, st)
            if (sl.queue) PBtn("queue", x) else Spacer(Modifier.width(44.dp))
        }
        if (sl.extra.isNotEmpty() || Plat.isDesktop) Row(Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalPal provides p.copy(k = Color.White.copy(alpha = .7f))) {
                VolumeLine(Modifier.weight(1f, fill = false).widthIn(max = 150.dp))
                sl.extra.forEach { PBtn(it, x) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 进度条下面：左边当前时间，中间音质（点了换音质），右边总时长 */
@Composable private fun CoverTimeRow(durMs: Long, scrub: Float?, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val sec = playSec(durMs)
    val known by Now.posKnown.collectAsState()
    val info by Engine.info.collectAsState()
    val q = AudioQuality.shortLabel(st, info, Engine.quality)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        T(posText(if (scrub != null) (scrub * durMs).toLong() else sec * 1000L, known || scrub != null), 12, p.s, mono = true, modifier = Modifier.weight(1f))
        T(q, 12, p.s, 700, modifier = Modifier.press { qualitySheet(nav) }.padding(horizontal = 10.dp, vertical = 4.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { T(fmt(durMs), 12, p.s, mono = true) }
    }
}

/** 经典布局的控制区：进度条、时间、播放键一排（样式按 设置 → 播放页 → 播放控件样式，ctl 见 PlayerLayout.ctrlFor），row 是下面的按钮行 */
@Composable internal fun Controls(t: Track, st: PlayState, ctl: Int = PlayerLayout.ctrlFor(0), row: (@Composable RowScope.() -> Unit)? = null) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE).navigationBarsPadding()) {
        ScrubBar(t.durationMs) { scrub = it }
        Spacer(Modifier.height(2.dp)); TimeRow(t.durationMs, scrub)
        Spacer(Modifier.height(10.dp))
        // 经典那套撑满整行；别的样式三个键按等距摆开
        Row(Modifier.fillMaxWidth().height(playTrioHeight(ctl)), horizontalArrangement = if (ctl == 0) Arrangement.Start else Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) { PlayTrio(ctl, st, sides = false) }
        if (row != null) { Spacer(Modifier.height(10.dp)); Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, content = row) }
    }
}

/** 缓冲超过 0.4 秒才显示加载点（仅在 graphicsLayer 读动画值，0 重组） */
@Composable internal fun LoadingDots(color: Color = Color.White) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(400); show = true }
    if (!show) NIcon(NIcons.play, 22.dp, color)
    else {
        val a = androidx.compose.animation.core.rememberInfiniteTransition(label = "ld")
            .animateFloat(.3f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(500), androidx.compose.animation.core.RepeatMode.Reverse), label = "a")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { Box(Modifier.size(5.dp).graphicsLayer { val v = a.value; alpha = if (it == 1) 1.3f - v else v }.background(color)) }
        }
    }
}
