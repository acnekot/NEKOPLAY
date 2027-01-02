package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * PC 宽屏布局（窗口 ≥ 900dp）：
 * ┌──────────┬──────────────────────────┬─────────────┐
 * │ 侧边栏    │ 内容区（主页 / 曲库 / 子页面） │ 歌词 / 队列  │
 * ├──────────┴──────────────────────────┴─────────────┤
 * │ 底部播放条：封面 · 歌名 | 控制 + 进度 | 喜欢 评论 歌词 队列 音量 │
 * └────────────────────────────────────────────────────┘
 * 页面组件和手机版是同一套，只是摆放方式不同。
 */
/** 桌面端可拖动调节并持久化的侧栏 / 右侧面板宽度 */
internal object WidePanePref {
    var sideW by mutableFloatStateOf(232f)
    var panelW by mutableFloatStateOf(380f)
    private var loaded = false
    fun load() {
        if (loaded) return
        loaded = true
        val kv = Plat.prefs("ui")
        sideW = kv.getFloat("sideW", 232f).coerceIn(180f, 360f)
        panelW = kv.getFloat("panelW", 380f).coerceIn(280f, 560f)
    }
    fun setSide(dp: Float) {
        sideW = dp.coerceIn(180f, 360f)
        Plat.prefs("ui").edit().putFloat("sideW", sideW).apply()
    }
    fun setPanel(dp: Float) {
        panelW = dp.coerceIn(280f, 560f)
        Plat.prefs("ui").edit().putFloat("panelW", panelW).apply()
    }
}

@Composable private fun PaneSplitter(onDeltaDp: (Float) -> Unit) {
    if (!Plat.isDesktop) return
    val dens = LocalDensity.current
    val p = c
    val src = remember { MutableInteractionSource() }
    val hov by src.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val lineA by animateFloatAsState(if (dragging) .85f else if (hov) .45f else 0f, Motion.quick(), label = "splitA")
    Box(
        Modifier.width(5.dp).fillMaxHeight()
            .hoverable(src)
            .pointerHoverIcon(PointerIcon.Hand)
            .drawBehind {
                if (lineA > 0.01f) {
                    val w = 2.dp.toPx()
                    drawRect(p.p.copy(alpha = lineA), Offset((size.width - w) / 2f, 0f), Size(w, size.height))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { _, dragPx ->
                    onDeltaDp(dragPx / dens.density.coerceAtLeast(0.5f))
                }
            },
    )
}

@Composable fun WideLayout() {
    remember { WidePanePref.load() }
    CompositionLocalProvider(LocalRoom provides Room.of(UiPref.room, Plat.isDesktop, Screen.roomy)) { WideFrame() }
}

@Composable private fun WideFrame() {
    val nav = LocalNav.current
    val hasTrack by remember { Now.state.map { it.current != null }.distinctUntilChanged() }.collectAsState(Now.state.value.current != null)
    // 手机版里「打开队列」的操作，在宽屏上改为打开右侧队列面板
    LaunchedEffect(nav.queue) { if (nav.queue) { nav.flipSide(2); nav.queue = false } }
    val motion = rememberPlayerMotion(nav)
    val playerDepth = animateFloatAsState(if (!motion.push && nav.player && MotionEffects.pageScale && !AnimStyle.off) 1f else 0f, Motion.page(), label = "wpDepth")
    // 播放页完全覆盖后跳过底层重绘，且用单层遮罩替代整棵树 alpha<1 离屏 saveLayer，大幅降低桌面 GPU 填充率
    val covered by remember(motion) { derivedStateOf {
        nav.player && if (motion.push) motion.atTop else !MotionEffects.pageScale || AnimStyle.off || playerDepth.value >= 0.995f
    } }
    val scrim by remember(motion) { derivedStateOf { !motion.push && !covered && playerDepth.value > .005f } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().layout { m, cs -> val pl = m.measure(cs); layout(pl.width, pl.height) { if (!covered) pl.place(0, 0) } }.graphicsLayer {
            val d = playerDepth.value
            if (motion.push) translationY = motion.topPx(size.height) - size.height
            else if (d > 0.001f) {
                val sc = 1f - 0.025f * d
                scaleX = sc; scaleY = sc
            }
        }) {
            // 平板（iPad、安卓平板）横竖屏都把内容放到状态栏下面；背景层在外面，照样铺到状态栏底下（#135）
            Row(Modifier.weight(1f).fillMaxWidth().then(if (nav.videoFull) Modifier else Modifier.statusBarsPadding())) {
                val skinShell = SkinStore.active()?.shell
                val sidePos = skinShell?.sidebarPos ?: "left"
                val showSidebar = !nav.videoFull && sidePos != "hidden" && !(nav.stack.lastOrNull() == Page.CoverFlow && nav.hideSidebar)
                if (sidePos == "left") AnimatedVisibility(showSidebar,
                    enter = expandHorizontally(Motion.page()) + fadeIn(Motion.standard()),
                    exit = shrinkHorizontally(Motion.page()) + fadeOut(Motion.quick())) {
                    Row(Modifier.fillMaxHeight()) {
                        Sidebar()
                        PaneSplitter { dx -> WidePanePref.setSide(WidePanePref.sideW + dx) }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().onSizeChanged { Room.contentPx = it.width }) {
                    WideContent()
                    if (!Plat.isDesktop && !nav.videoFull) WideSidePanel(covered, hasTrack)
                }
                if (Plat.isDesktop) {
                    val panelOpen = !nav.videoFull && (nav.side != 0 || nav.comments != null) && hasTrack && !covered
                    AnimatedVisibility(panelOpen,
                        enter = expandHorizontally(Motion.page(), expandFrom = Alignment.Start) + fadeIn(Motion.standard()),
                        exit = shrinkHorizontally(Motion.standard(), shrinkTowards = Alignment.Start) + fadeOut(Motion.quick())) {
                        Row(Modifier.fillMaxHeight()) {
                            PaneSplitter { dx -> WidePanePref.setPanel(WidePanePref.panelW - dx) }
                            CompositionLocalProvider(LocalRoom provides Room.TIGHT) { SidePanel(returning = false) }
                        }
                    }
                }
                if (sidePos == "right") AnimatedVisibility(showSidebar,
                    enter = expandHorizontally(Motion.page()) + fadeIn(Motion.standard()),
                    exit = shrinkHorizontally(Motion.page()) + fadeOut(Motion.quick())) {
                    Row(Modifier.fillMaxHeight()) {
                        PaneSplitter { dx -> WidePanePref.setSide(WidePanePref.sideW - dx) }
                        Sidebar()
                    }
                }
            }
            // 手机 / 平板设置页与看视频时不留底部播放条；桌面宽屏进设置保持常驻，方便调音效、VST 与外观时随时控制播放
            AnimatedVisibility((Plat.isDesktop || !nav.inSettings) && !nav.videoFull && !nav.stack.lastOrNull().isVideo()) { HeroLeavingScope(this) { PlayerBar() } }
        }
        if (scrim) Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.22f * playerDepth.value)) })
        CompositionLocalProvider(LocalRoom provides Room.TIGHT) { PlayerOverlay(motion) }
    }
}

/** 内容区：主页 / 曲库常驻保活；osu! 模式下采用强连贯的空间视差推拉（前进右进左退、返回左回右出、Tab 双画板横滑） */
@Composable private fun WideContent() {
    val nav = LocalNav.current
    val top = nav.stack.lastOrNull()
    // 宽屏没有手机底栏的第三个标签（搜索 / 探索走侧栏），从手机布局切过来时回到主页
    if (nav.tab == 2) SideEffect { nav.tab = 0 }
    val showHome = top == null && nav.tab == 0
    val showLib = top == null && nav.tab == 1
    var libBuilt by remember { mutableStateOf(false) }
    if (showLib) libBuilt = true
    val spatial = MotionEffects.pageScale && !AnimStyle.off
    // 跟踪前进 / 后退方向，用于空间视差模式下子页面之间的连贯左右推拉
    var lastDepth by remember { mutableIntStateOf(0) }
    val forward = nav.stack.size >= lastDepth
    SideEffect { lastDepth = nav.stack.size }

    val spec: androidx.compose.animation.core.FiniteAnimationSpec<Float> = Motion.page()
    val fastOut: androidx.compose.animation.core.FiniteAnimationSpec<Float> = Motion.timed(85)
    val homeAlpha = animateFloatAsState(if (showHome) 1f else 0f, if (showHome) spec else fastOut, label = "wh")
    val libAlpha = animateFloatAsState(if (showLib) 1f else 0f, if (showLib) spec else fastOut, label = "wl")
    val tabSlide = if (spatial) animateFloatAsState(if (nav.tab == 1) 1f else 0f, spec, label = "wts") else null
    val subDepth = if (spatial) animateFloatAsState(if (top != null) 1f else 0f, spec, label = "wsd") else null

    // 按住私人 FM 的返回栏往下拉：拉开的那一截露出底下的主页 / 曲库（见 PagePull.kt）
    val pull = rememberPagePull()
    LaunchedEffect(top) {
        // 拉到底退出的，等底下那页自己的淡入走完再放手，中间不会闪一下；其余情况（换了页面、半路按返回）立刻回原位
        if (top == null && pull.closed) snapshotFlow { maxOf(homeAlpha.value, libAlpha.value) }.first { it >= .999f }
        pull.reset()
    }
    val peek by remember { derivedStateOf { if (pull.active) nav.tab else -1 } }
    if (peek == 1) libBuilt = true

    // 动画的透明度只在绘制时读取，放置阶段只关心显隐跨过阈值的那一帧。
    val placeHome by remember { derivedStateOf { homeAlpha.value > .01f || peek == 0 } }
    val placeLib by remember { derivedStateOf { libAlpha.value > .01f || peek == 1 } }
    var wPx by remember { mutableFloatStateOf(1f) }
    Box(Modifier.fillMaxSize().onSizeChanged { wPx = it.width.toFloat().coerceAtLeast(1f) }) {
        // 主页常驻：空间视差开启时切曲库向左顺滑推开，进子页面快速淡出避免透明重影叠字
        Box(Modifier.fillMaxSize().layout { m, cs -> val pl = m.measure(cs); layout(pl.width, pl.height) { if (placeHome) pl.place(0, 0) } }.peekUnder(pull).graphicsLayer {
            alpha = if (peek == 0) 1f else homeAlpha.value
            if (tabSlide != null && subDepth != null) {
                val depth = if (peek == 0) 0f else subDepth.value
                translationX = -wPx * .22f * tabSlide.value - wPx * .14f * depth
                val s = 1f - .025f * depth
                scaleX = s; scaleY = s
            }
        }) {
            HeroLeavingScope({ !showing(nav, 0) }) { Centered { HomePage() } }
        }
        if (libBuilt) {
            Box(Modifier.fillMaxSize().layout { m, cs -> val pl = m.measure(cs); layout(pl.width, pl.height) { if (placeLib) pl.place(0, 0) } }.peekUnder(pull).graphicsLayer {
                alpha = if (peek == 1) 1f else libAlpha.value
                if (tabSlide != null && subDepth != null) {
                    val depth = if (peek == 1) 0f else subDepth.value
                    translationX = wPx * .22f * (1f - tabSlide.value) - wPx * .14f * depth
                    val s = 1f - .025f * depth
                    scaleX = s; scaleY = s
                }
            }) {
                HeroLeavingScope({ !showing(nav, 1) }) { Centered { LibraryPage() } }
            }
        }
        val originExp = MotionEffects.originExpand
        val geomExp = MotionEffects.geomContainer
        AnimatedContent(top, Modifier.fillMaxSize().pagePull(pull, top.pullable()), transitionSpec = {
            if (AnimStyle.off || geomExp) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
            else if (dailyTabSwap(initialState, targetState)) fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quick())
            else if (originExp) {
                val to = OriginBus.originTransformOrigin(useClosing = !forward)
                if (forward) (scaleIn(Motion.page(), 0.88f, to) + fadeIn(Motion.standard())) togetherWith fadeOut(Motion.timed(80))
                else fadeIn(Motion.standard()) togetherWith (scaleOut(Motion.timed(150), 0.90f, to) + fadeOut(Motion.timed(110)))
            } else if (spatial) {
                val scIn = if (MotionEffects.pageScale) scaleIn(Motion.page(), initialScale = 0.985f) else fadeIn(Motion.page())
                if (forward) {
                    (slideInHorizontally(Motion.page()) { (it * .18f).toInt() } + fadeIn(Motion.standard()) + scIn) togetherWith fadeOut(Motion.timed(80))
                } else {
                    (slideInHorizontally(Motion.page()) { -(it * .10f).toInt() } + fadeIn(Motion.standard()) + scIn) togetherWith
                        (slideOutHorizontally(Motion.timed(140)) { (it * .16f).toInt() } + fadeOut(Motion.timed(90)))
                }
            } else fadeIn(Motion.standard()) togetherWith fadeOut(Motion.timed(80))
        }, label = "widePage") { k ->
            if (k != null) HeroLeavingScope(this) { Box(Modifier.fillMaxSize().then(if (geomExp) Modifier.geomReveal(k, innerScale = false) else Modifier)) { PageContent(k) } }
        }
    }
}

/** 主页 / 曲库常驻不拆，没显示的那个和被子页面盖住时，上面的封面都不能当播放页收起的终点 */
private fun showing(nav: Nav, tab: Int) = nav.stack.isEmpty() && nav.tab == tab

/** 宽屏的子页面没有自己的底色：只画拉开的那一截，不从页面后面透出来 */
private fun Modifier.peekUnder(pull: PagePull): Modifier = drawWithContent {
    if (pull.active) clipRect(bottom = pull.topPx(size.height)) { this@drawWithContent.drawContent() } else drawContent()
}

/** 主页 / 曲库在大屏上限制最大宽度并居中，避免一行拉得太长 */
@Composable private fun Centered(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = Room.MAX_W).fillMaxHeight()) { content() } }

@Composable internal fun BoxScope.WideSidePanel(covered: Boolean, hasTrack: Boolean) {
    val nav = LocalNav.current
    // 已经显示的侧栏保留滚动位置和评论草稿。覆盖期间新开的面板等底页露出再创建。
    var shown by remember(nav.comments?.id ?: nav.side, hasTrack) { mutableStateOf(!covered) }
    if (covered && !shown) return
    val returning = !shown && !nav.player && MotionEffects.effectiveCoverTransition != CoverTransition.CUT
    if (!shown) SideEffect { shown = true }
    // 侧栏只做平移和淡入淡出，不让主内容区跟着重排。
    AnimatedVisibility((nav.side != 0 || nav.comments != null) && hasTrack,
        Modifier.align(Alignment.CenterEnd),
        enter = slideInHorizontally(Motion.page()) { it } + fadeIn(Motion.standard()),
        exit = slideOutHorizontally(Motion.standard()) { it } + fadeOut(Motion.quick())) { CompositionLocalProvider(LocalRoom provides Room.TIGHT) { SidePanel(returning) } }
}

/** 右侧面板：歌词、播放队列与评论统一平滑切换 */
@Composable private fun SidePanel(returning: Boolean) {
    val st by Now.state.collectAsState()
    val nav = LocalNav.current
    val p = c
    val t = st.current ?: return
    val cm = nav.comments
    Column(Modifier.width(if (Plat.isDesktop) WidePanePref.panelW.dp else 380.dp).fillMaxHeight().background(p.page.copy(alpha = .94f)).drawBehind {
        if (!Look.flat) drawRect(p.k, Offset.Zero, Size(3.dp.toPx(), size.height))
    }.padding(start = 3.dp)) {
        val liveMode = if (cm != null) 3 else nav.side
        var lastMode by remember { mutableIntStateOf(if (liveMode != 0) liveMode else 1) }
        if (liveMode != 0) lastMode = liveMode
        var lastCm by remember { mutableStateOf(cm) }
        if (cm != null) lastCm = cm
        val mode = if (liveMode != 0) liveMode else lastMode
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            ChipBtn("LYRICS", mode == 1, Modifier.padding(end = 6.dp)) { nav.comments = null; nav.side = 1 }
            ChipBtn("QUEUE", mode == 2, Modifier.padding(end = 6.dp)) { nav.comments = null; nav.side = 2 }
            ChipBtn("COMMENTS", mode == 3) { nav.comments = cm ?: t }
            Spacer(Modifier.weight(1f))
            CloseBtn { nav.comments = null; nav.side = 0 }
        }
        AnimatedContent(mode, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            val ms = Motion.standardMs; val ease = AnimStyle.activeEasing
            if (AnimStyle.off) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
            else (slideInHorizontally(tween(ms, easing = ease)) { (it * .18f * dir).toInt() } + fadeIn(tween(ms, easing = ease))) togetherWith
                (slideOutHorizontally(tween(ms, easing = ease)) { (-it * .14f * dir).toInt() } + fadeOut(tween((ms * .7f).toInt())))
        }, label = "sideTab") { tab ->
            when (tab) {
                3 -> CommentsBody(lastCm ?: t, showHead = false) { nav.comments = null }
                1 -> Box(Modifier.fillMaxSize()) { Lyrics(t, true) }
                else -> Box(Modifier.fillMaxSize()) { QueueList(st, returning) }
            }
        }
    }
}

/** 播放队列列表（右栏 / 播放页第三栏共用） */
@Composable fun QueueList(st: PlayState, entering: Boolean = false) {
    // 动画初始帧仍不可见，先排好面板和标题，下一帧再测量队列行。关动效或已经可见时直接排版。
    var rowsReady by remember { mutableStateOf(!entering || AnimStyle.off) }
    if (!rowsReady) LaunchedEffect(Unit) { withFrameNanos { rowsReady = true } }
    val nav = LocalNav.current
    val p = c
    val tabs = rememberQueueTabs()
    Column(Modifier.fillMaxSize()) {
        QueueSwitch(tabs, st, 18.dp)
        if (!tabs.plain) { QueueSlotView(tabs, st, p.page, Modifier.weight(1f), 18.dp); return@Column }
        val ls = rememberLazyListState((st.index - 2).coerceAtLeast(0))
        val kit = rememberQueueKit(st, ls)
        val name = playerSource(st)?.name ?: tr("播放列表")
        Row(Modifier.padding(horizontal = 18.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            T(tr("${st.queue.size} 首"), 12, p.s, mono = true, modifier = Modifier.weight(1f))
            if (st.queue.isNotEmpty()) LinkBtn("存为歌单") { saveAsPlaylist(nav, st.queue, name) }
            if (kit.canClear) LinkBtn("清空待播") { clearUpcoming(nav) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!rowsReady) return@Box
            LazyColumn(Modifier.fillMaxSize().dragSort(kit.sort), ls, contentPadding = PaddingValues(start = 18.dp, end = 6.dp, bottom = LOCATE_CLEARANCE)) {
                sortItems(kit.sort, kit.keys, contentType = "track", bg = p.page) { _, i ->
                    val x = st.queue[i]
                    val cur = i == st.index
                    TrackRow(x, cur, onLong = { queueTrackMenu(nav, i, x, cur, kit) }, scrollState = ls, tail = { QueueTail(kit, i, x, cur) }) { Ctl.playAt(i) }
                }
            }
            ThinScrollbar(ls, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 2.dp, top = 4.dp, bottom = 4.dp))
            LocateBtn(ls, kit.locate(st.index), end = 6.dp)
        }
    }
}

/** 底部播放条（横跨整个窗口） */
