package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// ======================= 迷你播放条 =======================
@Composable fun MiniBar() {
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    val t = st.current ?: return
    if (AppTheme.spotify) { SpotifyMiniBar(t, st); return }
    if (AppTheme.ytm) { YtmMiniBar(t, st); return }
    val p = c; var barW by remember { mutableFloatStateOf(1f) }
    val dens = LocalDensity.current
    // 皮肤：悬浮底栏留出边距，背景 / 边框 / 形状按皮肤画
    val sh = SkinStore.active()?.shell; val mm = if (sh?.miniBarPos == "floatBottom") sh.miniBarMarginDp else 0f
    val outerMod = Modifier.fillMaxWidth().then(if (mm > 0f) Modifier.padding(horizontal = mm.dp, vertical = (mm * 0.4f).dp) else Modifier).height(60.dp)
        .then(if (sh != null) Modifier.skinNode("bar.mini") else Modifier).onSizeChanged { barW = it.width.toFloat().coerceAtLeast(1f) }
    val rowBgMod = if (sh != null) Modifier.skinSurface(sh.miniBarSurface, sh.miniBarBorder, sh.miniBarShape, p, fallbackBg = barBg())
        else Modifier.background(barBg()).drawBehind { if (!Look.flat) drawRect(p.l2, size = Size(size.width, 1.dp.toPx())) }
    val open = { SharedHero.capture("now:${t.id}", t.cover, t.title, tag = "mini"); nav.lyrics = false; nav.player = true }
    val swipe = rememberMiniSwipe()
    Box(outerMod.miniSwipe(swipe, st.fm, open)) {
        Row(Modifier.fillMaxSize().then(rowBgMod)
            .press(hover = Hov.FILL, onClick = open).padding(start = 14.dp, end = 6.dp, top = 4.dp).miniSwipeShift(swipe), verticalAlignment = Alignment.CenterVertically) {
            if (LayoutTheme.disc) { DiscMiniContent(t, st); return@Row }
            Cover(t.cover, 40.dp, t.title, modifier = Modifier.heroAnchor("now:${t.id}", t.cover, t.title, tag = "mini", priority = 2, unclipped = true).geomReveal(t.id))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { T(t.title, 15, w = 700, lh = 1.3f); T(playbackArtist(t.artist, st.playbackBadge), 12, p.s, lh = 1.3f) }; DeviceBtn(40.dp, mini = true)
            Box(Modifier.size(40.dp, 48.dp).holdScrub(-1, enabled = !st.fm, haptic = true) { if (st.fm) FmTrash.trashCurrent() else Ctl.prev() }, contentAlignment = Alignment.Center) {
                NIcon(if (st.fm) NIcons.trash else NIcons.prev, 19.dp, if (ScrubController.dir < 0) p.p else p.k) }
            Box(Modifier.size(44.dp, 48.dp).press(haptic = true) { Ctl.toggle() }, contentAlignment = Alignment.Center) { NIcon(if (st.playing) NIcons.pause else NIcons.play, 21.dp) }
            Box(Modifier.size(40.dp, 48.dp).holdScrub(1, haptic = true) { Ctl.next() }, contentAlignment = Alignment.Center) { NIcon(NIcons.next, 19.dp, if (ScrubController.dir > 0) p.p else p.k) }
        }
        var scrub by remember { mutableStateOf<Float?>(null) }
        val floatInset = if (sh?.miniBarPos == "floatBottom") ((sh.miniBarShape?.tl ?: 14f) * 0.65f).coerceIn(8f, 20f).dp else null // 悬浮底栏：进度条缩进到圆角里、贴底
        if (!LayoutTheme.disc) Box(if (floatInset == null) Modifier.offset(y = (-7).dp) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = floatInset).offset(y = 2.dp)) {
            ScrubBar(t.durationMs) { scrub = it } }
        if (MeterBar.miniWaveOn()) MiniWaveLine(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(14.dp).graphicsLayer { alpha = .4f }) // 底部细波形；拖动时时间气泡跟着手指
        scrub?.let { f ->
            val bubbleW = with(dens) { 52.dp.toPx() }
            val pad = with(dens) { 4.dp.toPx() }
            val xPx = (barW * f - bubbleW / 2f).coerceIn(pad, (barW - bubbleW - pad).coerceAtLeast(pad))
            Box(Modifier.graphicsLayer { translationX = xPx; translationY = -38.dp.toPx() }.size(52.dp, 26.dp).background(p.k), contentAlignment = Alignment.Center) {
                T(fmt((f * t.durationMs).toLong()), 12, p.tagFg, mono = true)
            }
        }
    }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
@Composable fun PlayerOverlay() = PlayerOverlay(rememberPlayerMotion(LocalNav.current))

@Composable internal fun PlayerOverlay(motion: PlayerMotion) {
    val nav = LocalNav.current
    val copy = rememberCopy()
    var wasOpen by remember { mutableStateOf(nav.player) }
    // 跟手下拉开启时，整页不再叠加插件的容器过渡。
    val sheet = PlayerSheet.on
    val transition = MotionEffects.effectiveCoverTransition
    val zoom = transition == CoverTransition.ZOOM
    val originExp = zoom && !sheet && MotionEffects.originExpand
    val geomExp = zoom && !sheet && MotionEffects.geomContainer
    val customExp = originExp || geomExp
    val heroEnter = zoom && SharedHero.hasPendingOrFlight("now:")
    // 手势只负责决定是否收起。真正关闭时从松手处的封面位置回到底栏。
    val heroExit = heroEnter || (zoom && !nav.player && wasOpen &&
        Now.state.value.current?.let { SharedHero.canFlyBack("now:${it.id}") } == true)
    val originProg = remember { Animatable(if (nav.player) 1f else 0f) }
    LaunchedEffect(nav.player, customExp, motion) {
        motion.show(nav.player)
        if (zoom && wasOpen != nav.player) OriginBus.onPlayerToggle(nav.player)
        if (zoom && wasOpen && !nav.player) {
            Now.state.value.current?.let { cur ->
                val key = "now:${cur.id}"
                val lyrics = nav.lyrics && !Screen.wide // 宽屏的封面一直露着，不用从歌词里淡入
                // 收起播放页同时跳到别的页面（点歌手、专辑）时，旧页面在退场，新页面的迷你条下一帧才排好位置。
                // 这一帧找不到终点就等一帧再试，而不是飞去旧页面留下残影。
                if (!SharedHero.flyBack(key, lyrics = lyrics) && !customExp) launch {
                    androidx.compose.runtime.withFrameNanos { }
                    if (!nav.player && SharedHero.flight == null) SharedHero.flyBack(key, lyrics = lyrics)
                }
            }
        } else if (zoom && !wasOpen && nav.player) {
            SharedHero.reopenPlayer()
        }
        wasOpen = nav.player
        if (customExp) originProg.animateTo(if (nav.player) 1f else 0f, if (geomExp) tween(Motion.pageMs,
            easing = androidx.compose.animation.core.LinearEasing) else if (nav.player) Motion.page() else Motion.standard())
        else originProg.snapTo(if (nav.player) 1f else 0f)
    }
    val showOriginPlayer by remember(customExp) { derivedStateOf { customExp && (nav.player || originProg.value > 0.002f) } }
    val showPush by remember(motion) { derivedStateOf { motion.push && (nav.player || !motion.closed) } }
    AnimatedVisibility(
        if (customExp) showOriginPlayer else nav.player || showPush,
        enter = PlayerSheet.enter(transition, heroEnter, customExp),
        exit = PlayerSheet.exit(transition, heroExit, customExp),
    ) { CoverTheme {
        val st by Now.state.collectAsState()
        val t = st.current
        val ltState = animateFloatAsState(if (nav.lyrics) 1f else 0f, spF, label = "ly")
        val showBigTitle by remember { derivedStateOf { ltState.value < .45f } }
        val showSmallTitle by remember { derivedStateOf { ltState.value > .75f } }
        val lyrics = rememberPlayerLyrics(t?.id, ltState)
        var showTr by remember { mutableStateOf(true) }
        val p = c
        val visibility = this@AnimatedVisibility.transition
        val opaque = nav.player && !motion.push && !customExp && p.page.alpha == 1f &&
            visibility.currentState == EnterExitState.Visible && visibility.targetState == EnterExitState.Visible && !visibility.isRunning
        DisposableEffect(motion, opaque) {
            motion.opaque = opaque
            onDispose { motion.opaque = false }
        }
        val barDrag = remember { RootDrag() }; val coverDrag = remember { RootDrag() }
        fun release(vy: Float) {
            if (PlayerSheet.shouldClose(motion.dragPx, motion.height, vy)) nav.player = false
            else motion.rebound()
        }
        val wideP = Screen.wide; val coverOn = PlayerLayout.cover && !wideP; val ytmOn = PlayerLayout.ytm && !wideP; val spOn = PlayerLayout.spotify && !wideP
        // 歌词页自动隐藏控件（设置 → 歌词，默认关）：手机在歌词页、宽屏右边正显示歌词时，播放中几秒没碰就淡出控件（LyricChrome.kt）
        val chrome = rememberLyricChrome(UiPref.lyricAutoHide && nav.player && t != null && st.playing && nav.comments == null && (if (wideP) nav.wideLyrics() else nav.lyrics))
        val spScroll = if (spOn && t != null) rememberScrollState() else null
        // 封面页往上划打开评论区（设置里可关）；歌词页不响应，歌词要上下滚动；YT Music 样式上划是拉开播放队列
        val swipeCm = UiPref.swipeComments && !wideP && !nav.lyrics && !ytmOn && !spOn
        val openCm: () -> Unit = { if (nav.player) Now.state.value.current?.let { nav.comments = it } }
        // 播放页整块吃掉点击：启用源点插件时直接从点击的播放条/封面位置撑开并原路缩回；下拉联动微缩与速度甩关
        Box(Modifier.fillMaxSize().playerExitGhost(nav, motion).lyricChromePoke(chrome).onSizeChanged { motion.height = it.height.toFloat().coerceAtLeast(1f) }.drawBehind {
            val dv = if (zoom && !sheet) motion.dragPx else 0f
            if (dv > 0.5f) {
                val remain = (1f - dv / (size.height * 0.7f)).coerceIn(0f, 1f)
                drawRect(Color.Black.copy(alpha = 0.22f * remain))
            } else if (customExp && originProg.value < 0.999f) {
                drawRect(Color.Black.copy(alpha = 0.20f * originProg.value))
            }
        }) {
        // 下拉收起的手势挂在平移层外面，手指坐标不跟着页面挪
        Box(Modifier.fillMaxSize().swipeUpOpen(swipeCm, onOpen = openCm).pullToClose(sheet && !wideP && !nav.lyrics && !(ytmOn && YtmPanel.open) && !spOn,
            motion::moveBy, ::release)
            .then(if (spScroll != null) Modifier.spPull(nav, spScroll, motion, ::release) else Modifier)
            .then(when { geomExp -> Modifier.geomContainerReveal { originProg.value }; originExp -> Modifier.originContainerExpand({ originProg.value }, { OriginBus.activePlayerOrigin() })
            else -> Modifier }).graphicsLayer {
            val dv = motion.topPx(size.height)
            translationY = dv
            if (dv > 0.5f && zoom && MotionEffects.pageScale && !sheet) {
                val sc = 1f - 0.04f * (dv / size.height).coerceIn(0f, 1f)
                scaleX = sc; scaleY = sc
            }
        }.background(p.page).pointerInput(Unit) { detectTapGestures { } }) {
            if (!PlayerLayout.tinted) BgLayer()
            val artwork = if (zoom) t?.cover?.let { remember(it) { PlayerArtwork(it) } } else null
            val aside = remember(motion) { { motion.aside.toFloat() } }
            CompositionLocalProvider(
                LocalPlayerArtwork provides artwork, LocalPlayerLyrics provides lyrics, LocalLyricChrome provides chrome, LocalPlayerAside provides aside,
            ) {
            // 矮屏时顶栏收起了、宽屏时播放页盖住整屏，播放页自己躲开状态栏
            Column(Modifier.fillMaxSize().then(if (Screen.short || wideP) Modifier.statusBarsPadding() else Modifier)) {
                // 顶栏：按住下拉可跟手收起，快速向下甩动直接收起
                // YT Music 样式自己画顶栏（拉开队列时封面要铺到顶栏后面）
                if (!wideP && (!(ytmOn || spOn) || t == null)) TopRow(Modifier.fillMaxWidth().height(if (Screen.short) 40.dp else 48.dp).then(barDrag.modifier).pointerInput(Unit) {
                    val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { vt.resetTracking(); barDrag.reset() },
                        onDragEnd = {
                            val vy = vt.calculateVelocity().y
                            release(vy)
                        },
                        onDragCancel = motion::rebound,
                    ) { ch, dy ->
                        ch.consume(); val d = barDrag.delta(ch.position, dy); vt.addPosition(ch.uptimeMillis, Offset(0f, barDrag.rootY(ch.position)))
                        motion.moveBy(d)
                    }
                }.drawBehind { if (!Look.flat && !coverOn) drawRect(p.l2, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }.padding(horizontal = 6.dp), start = {
                    Box(Modifier.size(44.dp).press { nav.playerBack() }, contentAlignment = Alignment.Center) { NIcon(NIcons.chevronDown, 20.dp) }
                }, title = {
                    // 矮屏不显示 NOW PLAYING / LYRICS 标题，省出高度给封面
                    if (coverOn) CoverTopTitle(coverTitle(st)) { ltState.value } else if (!Screen.short) TopTitle(if (st.fm) "PERSONAL FM" else "NOW PLAYING", !wideP) { ltState.value }
                }, end = {
                    // 顶栏右侧槽位（默认放「译」，只在歌词页显示），长按能换（TopBtns.kt）
                    if (t != null) TopBtns(BtnCtx(t, st, showTr) { showTr = !showTr }) { ltState.value }
                    else Spacer(Modifier.width(44.dp))
                })
                if (t == null) { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { StatusText("NO TRACK") }; return@Column }
                // 宽窗口（PC / 平板横屏）：左边封面和控制键，右边歌词，五种样式都在 WidePlayer.kt
                if (wideP) {
                    val safeMod = if (Plat.isDesktop) Modifier else Modifier.navigationBarsPadding()
                    Box(Modifier.weight(1f).fillMaxWidth().then(safeMod)) { WidePlayerBody(t, st, showTr) { showTr = !showTr } }
                    return@Column
                }
                if (coverOn) { Box(Modifier.weight(1f).fillMaxWidth()) { CoverPlayerBody(t, st, showTr, { ltState.value }) { showTr = !showTr } }; return@Column }
                if (ytmOn || spScroll != null) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (spScroll != null) SpPlayerBody(t, st, showTr, { ltState.value }, spScroll) { showTr = !showTr }
                        else YtmPlayerBody(t, st, showTr, { ltState.value }, motion::moveBy, ::release) { showTr = !showTr }
                    }
                    return@Column
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    val d = LocalDensity.current
                    val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f); val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    val w = boxW
                    val bottomPad = with(d) { WindowInsets.navigationBars.getBottom(d).toFloat() }
                    val ctrlH = with(d) { classicCtrlH(PlayerLayout.disc).toPx() } + bottomPad; val stripH = with(d) { playerMeterStripH().toPx() } // 仪表带开着时封面让出它的高度
                    val free = boxH - ctrlH - stripH
                    val dp = with(d) { 1.dp.toPx() }
                    val coverNow = classicCover(w, free, dp)
                    val nowTop = classicTop(free, coverNow, dp)
                    val coverDp = with(d) { coverNow.toDp() }
                    val discAngle = if (PlayerLayout.disc) rememberDiscAngle(st.playing) else null
                    // 歌词列
                    // 保留整块上划热区，切到歌词时才排版正文
                    // 控件自动隐藏时歌词往下长到控件原来的位置（只在布局阶段读进度）
                    val lyExtra = ctrlH + stripH - bottomPad
                    Box(Modifier.fillMaxWidth().layout { m, c ->
                        val h = (free - 68 * dp + lyExtra * chrome.hide()).coerceAtLeast(0f).toInt()
                        val pl = m.measure(c.copy(minHeight = h, maxHeight = h))
                        layout(pl.width, h) { pl.place(0, 0) }
                    }.offset(y = 68.dp).skinNode("player.lyrics")
                        .graphicsLayer { alpha = ((ltState.value - .7f) / .3f).coerceIn(0f, 1f).let { it * it } }
                        .then(if (nav.lyrics) Modifier else Modifier.swipeUpOpen(swipeCm, catchAll = true, onOpen = openCm))) {
                        Lyrics(t, showTr, active = nav.lyrics) { nav.lyrics = false }
                    }
                    // 封面：始终按大尺寸解码，切换封面/歌词全程仅在 graphicsLayer 做位移与缩放，0 重组；接入 heroAnchor 支持开合直飞
                    Box(Modifier.skinNode("player.cover").graphicsLayer {
                        val lt = ltState.value
                        val cs = lerp(coverNow, 48 * dp, lt)
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = lerp((w - coverNow) / 2, 18 * dp, lt)
                        translationY = lerp(nowTop, 8 * dp, lt)
                        scaleX = cs / coverNow; scaleY = cs / coverNow
                    }.heroAnchor(
                        "now:${t.id}", t.cover, t.title, isTarget = true,
                        coverStyle = if (discAngle != null) HeroCoverStyle.Disc else HeroCoverStyle.Plain, discAngle = discAngle,
                    )
                        .then(coverDrag.modifier).pointerInput(nav.lyrics, swipeCm) {
                        // 封面视图下往下拖封面或快速向下甩动 = 收起播放页；歌词模式不拦，留给歌词滚动
                        // 这里竖直拖动整个被接走，外层认不到上划，所以往上划打开评论区也在这里一起认
                        if (!nav.lyrics && !sheet) {
                            val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                            var net = 0f
                            detectVerticalDragGestures(
                                onDragStart = { vt.resetTracking(); coverDrag.reset(); net = 0f },
                                onDragEnd = {
                                    val vy = vt.calculateVelocity().y
                                    if (swipeCm && motion.dragPx < 1f && PlayerSheet.shouldOpenComments(-net, PlayerSheet.OPEN_DP * density, vy)) openCm()
                                    else release(vy)
                                },
                                onDragCancel = motion::rebound,
                            ) { ch, dy ->
                                ch.consume(); val d = coverDrag.delta(ch.position, dy); net += d
                                vt.addPosition(ch.uptimeMillis, Offset(0f, coverDrag.rootY(ch.position)))
                                motion.moveBy(d)
                            }
                        }
                    }.then(Modifier.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { nav.lyrics = !nav.lyrics })) {
                        if (discAngle != null) DiscCover(t, coverDp, discAngle)
                        else { CoverRevealSwitch(t.cover, coverDp, t.title, revealKey = t.id); MotionCover(t.id) }
                    }
                    // 标题：两套各在自己的位置淡入淡出
                    // 信息块：和封面左边对齐，宽度等于封面；爱心在歌名同一行最右，对齐封面右边缘
                    if (showBigTitle) Column(Modifier.width(coverDp).skinNode("player.title").graphicsLayer {
                        val lt = ltState.value
                        translationX = (w - coverNow) / 2; translationY = nowTop + coverNow + 18 * dp - 12 * dp * lt; alpha = (1 - lt / .45f).coerceIn(0f, 1f)
                    }) { ClassicInfo(t, st, BtnCtx(t, st, showTr) { showTr = !showTr }) }
                    if (showSmallTitle) Column(Modifier.width(with(d) { (w - 96 * dp).coerceAtLeast(40 * dp).toDp() }).graphicsLayer {
                        val lt = ltState.value
                        val cs = lerp(coverNow, 48 * dp, lt)
                        val cl = lerp((w - coverNow) / 2, 18 * dp, lt)
                        val ct = lerp(nowTop, 8 * dp, lt)
                        translationX = cl + cs + 12 * dp; translationY = ct + (cs - 38 * dp) / 2; alpha = ((lt - .75f) / .25f).coerceIn(0f, 1f)
                    }) { T(t.title, 16, w = 800, lh = 1.25f, lines = 2, modifier = Modifier.press(onLong = { copy(t.title, "歌名") }) { playerMore(nav, t) })
                    T(t.artist, 13, p.s, lh = 1.3f, modifier = Modifier.press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) }) }
                    PlayerMeterStrip(Modifier.align(Alignment.BottomCenter), ctrlH, free - nowTop - coverNow) { ltState.value } // 仪表带：在歌名和控制组之间居中
                    val bx = BtnCtx(t, st, showTr) { showTr = !showTr }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(with(d) { ctrlH.toDp() }).skinNode("player.controls")
                        .graphicsLayer { val h = chrome.hide(); alpha = 1f - h; translationY = h * 24.dp.toPx() }.lyricChromeGuard(chrome)) { ClassicControls(t, st, bx, PlayerLayout.disc) }
                }
            }
            }
            SkinLayersOverlay("player", 0f..399f)
        }
        }
    } }
}

/** 经典 / 唱片控制区的高度：播放键一排默认 48dp，换成别的样式的播放键（更高的圆键）时控制区跟着长高 */
internal fun classicCtrlH(disc: Boolean): Dp = 156.dp + if (disc) 0.dp else (playTrioHeight(PlayerLayout.ctrlFor(0)) - 48.dp).coerceAtLeast(0.dp)

/** 封面边长：[w] 是宽，[free] 是控制区以上的高度。下面要留给歌名、歌手、音质三行；矮屏这三行各只占一行，封面左右只留 12dp */
internal fun classicCover(w: Float, free: Float, dp: Float): Float {
    val short = Screen.short
    return (free - (if (short) 106 else 150) * dp).coerceIn(120 * dp, (w - (if (short) 24 else 56) * dp).coerceAtLeast(120 * dp))
}
internal fun classicTop(free: Float, cover: Float, dp: Float): Float = ((free - cover - 84 * dp) / 2).coerceIn(8 * dp, 40 * dp)

/** 经典 / 唱片封面下面的歌名、歌手和音质；爱心在歌名同一行最右，对齐封面右边缘 */
@Composable internal fun ClassicInfo(t: Track, st: PlayState, bx: BtnCtx) {
    val nav = LocalNav.current
    val copy = rememberCopy()
    val p = c
    val sh = Screen.short
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(t.title, if (sh) 21 else 24, w = 800, lh = 1.25f, lines = if (sh) 1 else 2, modifier = Modifier.weight(1f).press(onLong = { copy(t.title, "歌名") }) { playerMore(nav, t) })
        Row(Modifier.offset(x = 10.dp)) { SlotRow(false, "title", bx, 0.dp) }
    }
    T(playbackArtist(t.artist, st.playbackBadge), if (sh) 14 else 15, p.s, lh = 1.3f, lines = if (sh) 1 else 2,
        modifier = Modifier.press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) })
    // 点音质这一行可以换音质
    val ainfo by Engine.info.collectAsState()
    T(AudioQuality.playerLine(st, ainfo, Engine.quality) + " ▾", 11, p.s, mono = true, ls = .06f, modifier = Modifier.padding(top = 6.dp).press { qualitySheet(nav) })
}

@Composable internal fun ClassicControls(t: Track, st: PlayState, bx: BtnCtx, disc: Boolean) {
    if (disc) DiscControls(t, st, bx)
    else Controls(t, st) {
        SlotRow(false, "left", bx)
        Box(Modifier.weight(1f), Alignment.Center) { VolumeLine(Modifier.padding(horizontal = 10.dp).widthIn(max = 160.dp)) }
        SlotRow(false, "right", bx)
    }
}

/** 顶栏标题：跟着封面 / 歌词切换的进度在「NOW PLAYING」和「LYRICS」之间交叉淡入，旧的往上、新的从下面上来（只在绘制层读进度） */
@Composable internal fun TopTitle(base: String, lyrics: Boolean, lt: () -> Float) {
    val col = c.k.copy(alpha = .5f)
    if (!lyrics) { NavLabel(base, col); return }
    Box(contentAlignment = Alignment.Center) {
        NavLabel(base, col, Modifier.swapOut(lt))
        NavLabel("LYRICS", col, Modifier.swapIn(lt))
    }
}
