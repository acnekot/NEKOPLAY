package cc.catsuki.nekoplay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// ======================= 封面沉浸式播放页（手机竖屏） =======================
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

/** 播放页套一层封面主色配色（只在开了封面沉浸 / YT Music / Spotify、并且是手机竖屏布局时） */
@Composable fun CoverTheme(content: @Composable () -> Unit) {
    if (!PlayerLayout.tinted || Screen.wide) { content(); return }
    val url by remember { Now.state.map { it.current?.cover }.distinctUntilChanged() }.collectAsState(Now.state.value.current?.cover)
    var seed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(url, Monet.algo) { seed = url?.let { Monet.fromCover(it) } }
    val ytm = PlayerLayout.ytm
    // Spotify 样式：深浅跟全局主题，深色版用近黑底色，歌词卡从封面取色
    val outer = c; val sp = PlayerLayout.spotify
    val fallback = Color(if (sp) (if (outer.dark) 0xFF3A3A3A else 0xFFE4E4E4) else if (ytm) 0xFF242424 else 0xFF1C2030)
    val dark = outer.dark
    val target = remember(seed, Monet.algo, sp, ytm, dark) {
        seed?.let { if (sp) spTop(it, dark) else if (ytm) ytmBg(it) else coverBg(it) } ?: fallback
    }
    val bg by animateColorAsState(target, tween(700), label = "coverBg")
    SideEffect { CoverTint.bg = bg }
    if (sp) {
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
        else androidx.compose.animation.core.animateFloatAsState(target, tween(380), label = "barTint").value
    val base = c; val bar = barBg()
    if (f <= 0f || tint == null) { content(bar); return }
    val k = androidx.compose.ui.graphics.lerp(base.k, Color.White, f)
    CompositionLocalProvider(LocalPal provides base.copy(k = k)) { content(androidx.compose.ui.graphics.lerp(bar, tint, f)) }
}

internal fun QueueSrc.displayName(): String = when (kind) {
    "d" -> if (sub == "daily") tr("每日推荐") else name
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
    Box(Modifier.press(onLong = onCopy, onClick = onMore)) { T(title, 21, c.k, 800, modifier = Modifier.basicMarquee()) }

internal fun immersiveCoverGradient(bg: Color) = Brush.verticalGradient(0f to bg, .14f to bg.copy(alpha = 0f), .6f to bg.copy(alpha = 0f), 1f to bg)

@Composable fun CoverPlayerBody(t: Track, st: PlayState, showTr: Boolean, lt: () -> Float, toggleTr: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val copy = rememberCopy()
    val x = BtnCtx(t, st, showTr, toggleTr)
    val sl = coverSlots(PlayerLayout.keys(false, "title"), PlayerLayout.keys(false, "left"), PlayerLayout.keys(false, "right"))
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val side = maxWidth
            // 居中时封面看着偏低，往上提一点：最多 24dp，且不超过上方留白，矮屏没留白时不动
            val lift = ((maxHeight - side) / 2).coerceIn(0.dp, COVER_LIFT)
            // 封面：铺满宽度，上下渐隐进背景色；点一下切歌词
            // 封面状态下封面在最上层，点得到；歌词状态下歌词在上面
            Box(Modifier.align(Alignment.Center).offset(y = -lift).requiredSize(side).zIndex(if (nav.lyrics) 0f else 1f).graphicsLayer {
                val f = coverFx(lt()); alpha = f.alpha; scaleX = f.scale; scaleY = f.scale; translationY = f.dy * size.height
            }
                .heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true, coverStyle = HeroCoverStyle.Immersive)
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { nav.lyrics = !nav.lyrics }
                .drawWithContent {
                    drawContent()
                    drawRect(immersiveCoverGradient(p.page))
                }) {
                Cover(t.cover, side, t.title, border = false, useThumbnail = true)
            }
            // 封面状态下保留上划热区，淡出结束后卸载歌词
            Box(Modifier.fillMaxSize().graphicsLayer { val (a, rest) = lyricsFx(lt()); alpha = a; translationY = 24.dp.toPx() * rest }
                .then(if (nav.lyrics) Modifier else Modifier.swipeUpOpen(UiPref.swipeComments, catchAll = true) {
                    // 封面页往上划打开评论区：这层吞掉了落在歌词上的触摸，所以由它自己认上划（PlayerSheet.kt）
                    Now.state.value.current?.let { nav.comments = it }
                })) {
                Lyrics(t, showTr, active = nav.lyrics) { nav.lyrics = false }
            }
        }
        // 歌名 + 歌手，右边喜欢 / 评论
        Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CoverMarqueeTitle(t.title, { playerMore(nav, t) }) { copy(t.title, "歌名") }
                Row(Modifier.padding(top = 4.dp).press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) }, verticalAlignment = Alignment.CenterVertically) {
                    T(playbackArtist(t.artist, st.playbackBadge), 15, p.s, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 14.dp, p.s)
                }
            }
            sl.info.forEach { PBtn(it, x) }
        }
        // 歌词页自动隐藏控件：往下收、淡出，歌词区跟着变高；收起后歌名底下还留 32dp 再加手势条那一截，歌名不贴底
        val chrome = LocalLyricChrome.current
        val dens = LocalDensity.current
        val navKeep = WindowInsets.navigationBars.getBottom(dens) + with(dens) { 32.dp.roundToPx() }
        Column(Modifier.fillMaxWidth().lyricChromeCollapse({ chrome?.hide() ?: 0f }, navKeep).lyricChromeGuard(chrome).padding(horizontal = Sz.PAGE).navigationBarsPadding()) {
            Spacer(Modifier.height(18.dp))
            var scrub by remember { mutableStateOf<Float?>(null) }
            CompositionLocalProvider(LocalPal provides p.copy(p = Color.White.copy(alpha = .9f), l3 = Color.White.copy(alpha = .2f))) { ScrubBar(t.durationMs) { scrub = it } }
            CoverTimeRow(t.durationMs, scrub, st)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().height(72.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (sl.mode) PBtn("mode", x) else Spacer(Modifier.width(44.dp))
                if (st.fm) CtlIcon(NIcons.trash, 26) { Ctl.fmTrash(); nav.toast = tr("不再推荐这首") } else CtlIcon(NIcons.prevFill, 30) { Ctl.prev() }
                Box(Modifier.size(72.dp).press(.92f, true) { Ctl.toggle() }, contentAlignment = Alignment.Center) {
                    if (st.loading && st.want && !st.playing) LoadingDots() else NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 44.dp, p.k)
                }
                CtlIcon(NIcons.nextFill, 30) { Ctl.next() }
                if (sl.queue) PBtn("queue", x) else Spacer(Modifier.width(44.dp))
            }
            if (sl.extra.isNotEmpty()) Row(Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                CompositionLocalProvider(LocalPal provides p.copy(k = Color.White.copy(alpha = .7f))) { sl.extra.forEach { PBtn(it, x) } }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable private fun CtlIcon(icon: String, size: Int, onClick: () -> Unit) =
    Box(Modifier.size(56.dp).press(.88f, true, onClick = onClick), contentAlignment = Alignment.Center) { NIcon(icon, size.dp, c.k) }

/** 进度条下面：左边当前时间，中间音质（点了换音质），右边总时长 */
@Composable private fun CoverTimeRow(durMs: Long, scrub: Float?, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val sec by remember { Now.position.map { it / 1000L }.distinctUntilChanged() }.collectAsState(Now.position.value / 1000L)
    val known by Now.posKnown.collectAsState()
    val info by Engine.info.collectAsState()
    val q = AudioQuality.shortLabel(st, info, Engine.quality)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        T(posText(if (scrub != null) (scrub * durMs).toLong() else sec * 1000L, known || scrub != null), 12, p.s, mono = true, modifier = Modifier.weight(1f))
        T(q, 12, p.s, 700, modifier = Modifier.press { qualitySheet(nav) }.padding(horizontal = 10.dp, vertical = 4.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { T(fmt(durMs), 12, p.s, mono = true) }
    }
}

@Composable internal fun Controls(t: Track, st: PlayState, row: (@Composable RowScope.() -> Unit)? = null) {
    val nav = LocalNav.current
    var scrub by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE).navigationBarsPadding()) {
        ScrubBar(t.durationMs) { scrub = it }
        Spacer(Modifier.height(2.dp)); TimeRow(t.durationMs, scrub)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (st.fm) SquareBtn(NIcons.trash) { Ctl.fmTrash(); nav.toast = "不再推荐这首" } else SquareBtn(NIcons.prev, scrubDir = -1) { Ctl.prev() }
            Spacer(Modifier.width(10.dp))
            // 长条播放键跟随皮肤的 primary 按钮（圆角 / 渐变 / 阴影）；没开皮肤时仍是纯色直角
            val wideSb = rememberSkinButton("btn.playwide", "primary", active = st.playing, defaultBg = c.p, defaultFg = Color.White)
            Row(Modifier.weight(1f).fillMaxHeight().press(.98f, true) { Ctl.toggle() }
                .then(if (SkinStore.active() != null) wideSb.modifier else Modifier.background(c.p)).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val lbl = when {
                    ScrubController.dir > 0 -> "快进 >> %.1f×".format(ScrubController.rate)
                    ScrubController.dir < 0 -> "快退 << %.1f×".format(ScrubController.rate)
                    st.loading && st.want && !st.playing -> tr("加载中")
                    st.playing -> tr("暂停")
                    else -> tr("播放")
                }
                T(lbl, 15, Color.White, 700, modifier = Modifier.weight(1f))
                if (st.loading && st.want && !st.playing) LoadingDots() else NIcon(if (st.playing) NIcons.pause else NIcons.play, 20.dp, Color.White)
            }
            Spacer(Modifier.width(10.dp))
            SquareBtn(NIcons.next, scrubDir = 1) { Ctl.next() }
        }
        if (row != null) { Spacer(Modifier.height(10.dp)); Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, content = row) }
    }
}

/** 缓冲超过 0.4 秒才显示加载点（仅在 graphicsLayer 读动画值，0 重组） */
@Composable internal fun LoadingDots() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(400); show = true }
    if (!show) NIcon(NIcons.play, 22.dp, Color.White)
    else {
        val a = androidx.compose.animation.core.rememberInfiniteTransition(label = "ld")
            .animateFloat(.3f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(500), androidx.compose.animation.core.RepeatMode.Reverse), label = "a")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { Box(Modifier.size(5.dp).graphicsLayer { val v = a.value; alpha = if (it == 1) 1.3f - v else v }.background(Color.White)) }
        }
    }
}
