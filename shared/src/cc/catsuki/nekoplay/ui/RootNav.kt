package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.BackupPage
import cc.catsuki.nekoplay.ui.settings.CdPage
import cc.catsuki.nekoplay.ui.settings.DavMusicPage
import cc.catsuki.nekoplay.ui.settings.DebugPage
import cc.catsuki.nekoplay.ui.settings.DownloadsPage
import cc.catsuki.nekoplay.ui.settings.FeaturesPage
import cc.catsuki.nekoplay.ui.settings.FxPage
import cc.catsuki.nekoplay.ui.settings.LocalMusicPage
import cc.catsuki.nekoplay.ui.settings.StatsPage
import cc.catsuki.nekoplay.ui.settings.VstPage
import kotlinx.coroutines.launch

@Composable fun Tabs() {
    val nav = LocalNav.current
    var libBuilt by remember { mutableStateOf(false) }
    var thirdBuilt by remember { mutableStateOf(false) }
    // 换回没有第三个标签的主题时回到主页
    if (nav.tab == 2 && !AppTheme.thirdTab) SideEffect { nav.tab = 0 }
    if (nav.tab == 1) libBuilt = true
    if (nav.tab == 2) thirdBuilt = true
    // 按底栏上的视觉位置横移：Spotify / YT Music 的第三个标签排在主页和曲库中间
    val x = animateFloatAsState(tabPos(nav.tab).toFloat(), spF, label = "tab")
    // 去掉 BoxWithConstraints：直接在 graphicsLayer 读 size.width，缩放/切 Tab 全程 0 Subcompose、0 重组
    val homePos = tabPos(0).toFloat(); val libPos = tabPos(1).toFloat(); val thirdPos = tabPos(2).toFloat()
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (homePos - x.value) }) { HomePage() }
        if (libBuilt) Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (libPos - x.value) }) { LibraryPage() }
        if (thirdBuilt && AppTheme.thirdTab) Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (thirdPos - x.value) }) {
            if (AppTheme.spotify) SearchPage() else YtmExplore()
        }
    }
}

/** 手机底栏：放哪些入口、按什么顺序看 [NavItems]。[preview] 是编辑页里的样子，点了没反应，主页当选中 */
@Composable fun BottomNav(preview: Boolean = false) {
    if (AppTheme.custom) { ThemedBottomNav(preview); return }
    val nav = LocalNav.current
    val p = c
    val items = NavItems.shown
    val tab = if (preview) 0 else nav.tab
    // 正在看的标签没放进底栏时（比如把曲库拿掉、从主页点进去），高亮块收起来
    val at = items.indexOfFirst { it.tab() == tab }
    val active = (preview || nav.stack.isEmpty()) && at >= 0
    val indX = animateFloatAsState(at.coerceAtLeast(0).toFloat(), spF, label = "bnx")
    val indA = animateFloatAsState(if (active) 1f else 0f, Motion.quick(), label = "bna")
    val disc = LayoutTheme.disc // 唱片布局：不铺色块，顶上一条细线，选中项染成主题色
    Box(Modifier.fillMaxWidth().background(barBg()).drawBehind {
        if (disc) drawRect(p.l1, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
        else if (!Look.flat) drawRect(p.k, size = androidx.compose.ui.geometry.Size(size.width, 3.dp.toPx()))
    }.then(if (preview) Modifier else Modifier.navigationBarsPadding()).padding(top = 3.dp).height(56.dp)) {
        // 与桌面 Sidebar 统一的连续滑动高亮块：切 Tab 时顺滑横移，0 重组
        if (!disc) Box(Modifier.fillMaxWidth(1f / items.size).fillMaxHeight().graphicsLayer {
            translationX = size.width * indX.value
            alpha = indA.value
        }.background(p.p))
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { k, e ->
                val on = k == at && active
                val selA = animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "bns${e.id}")
                val fg = if (disc) (if (on) p.p else p.s) else if (on) Color.White else p.k
                Column(Modifier.weight(1f).fillMaxHeight().press { if (!preview) NavItems.open(nav, e) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    val cGain = (MotionEffects.selectCoverScale - 1f).coerceAtLeast(0f)
                    val fGain = (MotionEffects.selectFontScale - 1f).coerceAtLeast(0f)
                    Box(Modifier.graphicsLayer { val s = 1f + cGain * selA.value; scaleX = s; scaleY = s }) { NIcon(e.icon, 22.dp, fg) }
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.graphicsLayer { val s = 1f + fGain * selA.value; scaleX = s; scaleY = s }) { T(tr(e.name), 11, fg, 700, lines = 1) }
                }
            }
        }
    }
}

/** 子页面层：整页从右侧推入；多级页面按前进/返回双向推拉；左边缘 22dp 支持跟手滑返与速度甩动返回；私人 FM 还能按住返回栏往下拉退出（见 PagePull.kt） */
@Composable internal fun SubLayer(sub: Animatable<Float, AnimationVector1D>, w: Float, pull: PagePull = rememberPagePull()) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf<Page?>(null) }
    nav.stack.lastOrNull()?.let { shown = it }
    val pg = shown ?: return
    val visible by remember { derivedStateOf { sub.value > 0.001f || nav.stack.isNotEmpty() } }
    if (!visible) return
    var lastDepth by remember { mutableIntStateOf(nav.stack.size) }
    val forward = nav.stack.size >= lastDepth
    SideEffect { lastDepth = nav.stack.size }
    val p = c
    val widthState by rememberUpdatedState(w.coerceAtLeast(1f))
    val originExp = MotionEffects.originExpand
    val geomExp = MotionEffects.geomContainer
    val containerMod = when {
        geomExp -> Modifier.fillMaxSize().geomContainerReveal { sub.value }
        originExp -> Modifier.fillMaxSize().originContainerExpand({ sub.value }, { OriginBus.activePageOrigin() })
        else -> Modifier.fillMaxSize().graphicsLayer { translationX = size.width * pushRest(sub.value) }.drawBehind {
            val edgeW = 14.dp.toPx()
            drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .14f * sub.value)), -edgeW, 0f),
                Offset(-edgeW, 0f), androidx.compose.ui.geometry.Size(edgeW, size.height))
        }
    }
    Box(Modifier.pagePull(pull, pg.pullable()).then(containerMod).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        Box(Modifier.fillMaxSize().background(p.page)) { BgLayer() }
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(pg, Modifier.weight(1f), transitionSpec = {
                if (AnimStyle.off || geomExp) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
                else if (dailyTabSwap(initialState, targetState)) fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quick())
                else if (originExp) {
                    val to = OriginBus.originTransformOrigin(useClosing = !forward)
                    if (forward) (androidx.compose.animation.scaleIn(Motion.page(), 0.84f, to) + fadeIn(Motion.page())) togetherWith
                        (androidx.compose.animation.scaleOut(Motion.standard(), 0.95f) + fadeOut(Motion.quick()))
                    else (androidx.compose.animation.scaleIn(Motion.page(), 0.95f) + fadeIn(Motion.page())) togetherWith
                        (androidx.compose.animation.scaleOut(Motion.standard(), 0.84f, to) + fadeOut(Motion.quick()))
                } else if (forward) {
                    (androidx.compose.animation.slideInHorizontally(Motion.page()) { (it * .20f).toInt() } + fadeIn(Motion.page())) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(Motion.standard()) { -(it * .12f).toInt() } + fadeOut(Motion.quick()))
                } else {
                    (androidx.compose.animation.slideInHorizontally(Motion.page()) { -(it * .12f).toInt() } + fadeIn(Motion.page())) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(Motion.standard()) { (it * .20f).toInt() } + fadeOut(Motion.quick()))
                }
            }, label = "sub") { page ->
                HeroLeavingScope(this) {
                    Box(Modifier.fillMaxSize().then(if (geomExp) Modifier.geomReveal(page, innerScale = false) else Modifier)) { PageContent(page) }
                }
            }
            // 看 MV / 视频时音乐已经暂停，迷你条的播放键会和视频同时出声，也收起来
            // 私人 FM 自己就是一整块播放控制，迷你条收起来；离开 FM 时再从底下滑出来。年度总结整屏翻页，也收起来
            // 整层往右退走时（回到主页），封面改飞主页的迷你条
            HeroLeavingScope({ nav.stack.isEmpty() }) {
                SubMiniBarHost(!(Screen.landscape && pg == Page.CoverFlow) && pg != Page.Fm && pg !is Page.Recap && !pg.isVideo() && !nav.inSettings && !nav.videoFull)
            }
            if (!nav.videoFull) Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
        }
        Box(Modifier.fillMaxHeight().width(24.dp).pointerInput(Unit) {
            val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
            // 页面里还有要先退的层（多选、页内搜索……）时整页不跟着手指走，松手只退那一层
            var leaves = true
            var pull = 0f
            detectHorizontalDragGestures(
                onDragStart = { vt.resetTracking(); leaves = nav.leavesPage(); pull = 0f },
                onDragEnd = {
                    val vx = vt.calculateVelocity().x
                    val go = vx > 900f || if (leaves) sub.value < .62f else pull > 56.dp.toPx()
                    scope.launch {
                        if (go) if (leaves) nav.pop() else nav.pageBack()
                        // 退到最底下那一页时由外层把整层推走，其余情况回到原位
                        if (nav.stack.isNotEmpty()) sub.animateTo(1f, spF)
                    }
                },
                onDragCancel = { scope.launch { sub.animateTo(1f, spF) } },
            ) { ch, dx ->
                vt.addPosition(ch.uptimeMillis, ch.position)
                pull += dx
                if (leaves) scope.launch { sub.snapTo((sub.value - dx / widthState).coerceIn(0f, 1f)) }
            }
        })
    }
}

/** 独立作用域：避免播放状态变动牵连整个 SubLayer 重组 */
@Composable private fun SubMiniBarHost(allow: Boolean) {
    val hasTrack by remember { Now.state }.collectAsState().let { s -> remember { derivedStateOf { s.value.current != null } } }
    AnimatedVisibility(allow && hasTrack, enter = expandVertically(Motion.standard()) + fadeIn(Motion.quick()), exit = shrinkVertically(Motion.standard()) + fadeOut(Motion.quick())) {
        HeroLeavingScope(this) { MiniBar() } }
}

/** 子页面：顶部返回栏 + 页面内容（手机子页面层和宽屏内容区共用） */
@Composable fun PageContent(page: Page) = CompositionLocalProvider(LocalPage provides page, LocalRoom provides roomOf(page)) {
    // 设置里点进下一级再返回，上一级停在原来的位置（#365），见 PageStates.kt
    KeepPageState(page) {
    val nav = LocalNav.current
    val p = c
    Column(Modifier.fillMaxSize()) {
        if (page !is Page.Search && !(Screen.landscape && page == Page.CoverFlow) && !nav.videoFull) Row(
            Modifier.foldWhen { nav.layers.any { it.ownBar && it.page == page } }.fillMaxWidth().height(48.dp)
                .drawBehind { if (!Look.flat) drawRect(p.l2, Offset(0f, size.height - 1.dp.toPx()), androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx())) }
                .padding(start = 6.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).fillMaxHeight().press { nav.pageBack() }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { NIcon(NIcons.back, 20.dp) }
                NavLabel(when (page) { is Page.Detail -> "LIST"; Page.Settings -> "SETTINGS"; Page.Login -> "LOGIN"; is Page.Artist -> "ARTIST"; is Page.Album -> "ALBUM"; is Page.User -> "USER"
                is Page.Follows -> if (page.fans) "FOLLOWERS" else "FOLLOWING"; is Page.Playlists -> "PLAYLISTS"; Page.Square -> "PLAYLISTS"; Page.NewAlbums -> "ALBUMS"; Page.History -> "HISTORY"
                Page.DailyStyle -> "STYLE MIX"; is Page.Subs -> if (page.kind == "album") "ALBUMS" else "ARTISTS"; is Page.Rank -> "RANKING"; is Page.Mv -> "MV"; Page.Mvs -> "MV"
                Page.Radios -> "PODCAST"; Page.Background -> "BACKGROUND"; Page.HomeLayout -> "LAYOUT"; Page.Effects -> "EFFECTS"; Page.Vst -> "VST · BETA"; Page.Fm -> "FM"
                Page.Tuning -> "MOTION"; Page.KeyMap -> "KEYS"; Page.DlList -> "DOWNLOADS"; Page.TaskbarLyric -> "TASKBAR LYRIC"; Page.CrossResume -> "HANDOFF"; Page.VolumeNorm -> "LOUDNESS"
                Page.StorageMgr -> "STORAGE"; Page.ListenSave -> "LISTEN & SAVE"; Page.Local -> "LOCAL"; Page.CloudUp -> "UPLOAD"; Page.Dav -> "WEBDAV"; Page.Cd -> "CD"; Page.Backup -> "BACKUP"
                Page.DebugLog -> "DEBUG"; Page.DevTools -> "DEVELOPER"; Page.Crashes -> "CRASH LOG"; is Page.ArtistAlbums -> "ALBUMS"; Page.Stats -> "STATS"; is Page.Recap -> "RECAP"
                Page.Recognize -> "LISTEN"; is Page.SetSub -> "SETTINGS / " + when (page.sec) { "desklyric" -> "DESK LYRIC"; "layout" -> "PLAYER"; "labs" -> "LABS"; "bgcolor" -> "BACKGROUND COLOR"
                "monet" -> "DYNAMIC COLOR"; "notify" -> "NOTIFICATION"; else -> page.sec.uppercase() }; Page.Feats -> "FEATURES"; Page.PluginMgr -> "PLUGINS"; is Page.PluginLogin -> "LOGIN"
                Page.BtnLayout -> "PLAYER LAYOUT"; is Page.StylePick -> if (page.kind == "ctrl") "CONTROLS" else "PLAYER STYLE"; is Page.StyleZoom -> "PREVIEW"; Page.ProfileBg -> "PROFILE"
                Page.NavBar -> "TAB BAR"; is Page.SongWiki -> "WIKI"; Page.Meters -> "METERS"; is Page.Mix -> "MIX"; Page.CoverFlow -> "COVER FLOW"; Page.SkinStudio -> "SKIN STUDIO"
                is Page.PluginPage -> (Plugins.get(page.id)?.name ?: page.id).uppercase(); is Page.PluginDetail -> "PLUGIN"; is Page.Inbox -> "MESSAGES"; is Page.Chat -> "CHAT"
                is Page.ChatPic -> "IMAGE"; is Page.ChatVideo -> "VIDEO" })
            }
            // 平板宽屏无全局顶栏、手机关掉了顶栏：在支持页内搜索的子页右上角提供自适应搜索按钮
            if (!Plat.isDesktop && (Screen.wide || !UiPref.showTopBar || AppTheme.custom) && page.supportsPageSearch()) {
                val active = nav.pageFilterOn
                Box(Modifier.size(40.dp).press(.92f, true) { nav.togglePageFilter() }, contentAlignment = Alignment.Center) {
                    NIcon(if (active) NIcons.close else NIcons.search, if (active) 16.dp else 19.dp, if (active) c.p else c.k)
                }
            }
        }
        Box(Modifier.weight(1f)) {
            when (page) {
                is Page.Detail -> DetailPage(page)
                Page.Search -> SearchPage()
                Page.Settings -> SettingsPage()
                Page.Login -> Plugins.main()?.let { PluginLoginPage(it.id) } ?: PluginsPage()
                is Page.Artist -> ArtistPage(page)
                is Page.Album -> AlbumPage(page)
                is Page.User -> UserPage(page)
                is Page.Follows -> FollowsPage(page)
                is Page.Playlists -> if (page.kind == "user") UserPlaylistsPage(page) else PlaylistsPage(page)
                Page.Square -> SquarePage()
                Page.NewAlbums -> NewAlbumsPage()
                Page.History -> HistoryPage()
                Page.DailyStyle -> DailyStylePage()
                is Page.Subs -> SubsPage(page)
                is Page.Rank -> RankPage(page)
                is Page.Mv -> MvPage(page)
                Page.Mvs -> MvsPage()
                Page.Radios -> RadiosPage()
                Page.Background -> BgEditorPage()
                Page.HomeLayout -> HomeLayoutPage()
                Page.Effects -> FxPage()
                Page.VolumeNorm -> cc.catsuki.nekoplay.ui.settings.VolumeNormPage()
                Page.Vst -> VstPage()
                Page.Fm -> FmPage()
                Page.Tuning -> TuningPage()
                Page.KeyMap -> KeysPage()
                Page.DlList -> DownloadsPage()
                Page.TaskbarLyric -> cc.catsuki.nekoplay.ui.settings.TaskbarLyricPage()
                Page.StorageMgr -> cc.catsuki.nekoplay.ui.settings.StoragePage()
                Page.ListenSave -> cc.catsuki.nekoplay.ui.settings.ListenSavePage()
                Page.Local -> LocalMusicPage()
                Page.Dav -> DavMusicPage()
                Page.Cd -> CdPage()
                Page.Backup -> BackupPage()
                Page.CrossResume -> cc.catsuki.nekoplay.ui.settings.CrossResumePage()
                Page.DebugLog -> DebugPage()
                Page.DevTools -> cc.catsuki.nekoplay.ui.settings.DevPage()
                Page.Crashes -> cc.catsuki.nekoplay.ui.settings.CrashPage()
                is Page.ArtistAlbums -> ArtistAlbumsPage(page)
                Page.Stats -> StatsPage()
                is Page.Recap -> RecapPage(page.year)
                Page.Recognize -> RecognizePage()
                is Page.SetSub -> SettingsPage(page.sec)
                Page.Feats -> FeaturesPage()
                Page.PluginMgr -> PluginsPage()
                is Page.PluginLogin -> key(page) { PluginLoginPage(page.pid, page.slot, page.mode) }
                Page.BtnLayout -> PlayerLayoutPage()
                is Page.StylePick -> if (page.kind == "ctrl") CtrlStylePage() else PlayerStylePage()
                is Page.StyleZoom -> StyleZoomPage(page.index)
                Page.ProfileBg -> ProfileBgPage()
                Page.NavBar -> NavItemsPage()
                is Page.SongWiki -> SongWikiPage(page.t)
                Page.CloudUp -> CloudUploadPage()
                Page.Meters -> MetersPage()
                is Page.Mix -> if (page.index < 0) cc.catsuki.nekoplay.ui.screens.MixSetPage() else cc.catsuki.nekoplay.ui.screens.MixEditorPage(page)
                Page.CoverFlow -> CoverFlowPage()
                Page.SkinStudio -> SkinStudioPage()
                is Page.PluginPage -> PluginPageScreen(page.id, page.route)
                is Page.PluginDetail -> PluginDetailScreen(page.id)
                is Page.Inbox -> InboxPage(page)
                is Page.Chat -> ChatPage(page)
                is Page.ChatPic -> ChatPicPage(page.pic)
                is Page.ChatVideo -> ChatVideoPage(page)
            }
        }
    }
    }
}

/**
 * 条件成立时不占高度也不画（多选、编辑页自己带一条返回栏，外面这条就让开，免得叠两条）。
 * 条件放到布局阶段才读：层是在组合之后登记的，这样收起和盖上来落在同一帧，内容不会先往下跳一下。
 */
private fun Modifier.foldWhen(folded: () -> Boolean): Modifier = layout { m, cs ->
    val pl = m.measure(cs)
    if (folded()) layout(pl.width, 0) { } else layout(pl.width, pl.height) { pl.place(0, 0) }
}

/** 全屏播放页覆盖顶栏。下拉时露出原位的首页，标题、头像和底栏不会被压缩或裁切。 */
@Composable internal fun PhonePlayerFrame(
    nav: Nav,
    modifier: Modifier = Modifier,
    appBar: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    // Spotify / YT Music 主题的播放页盖住整屏（连顶栏一起），和它们的交互一致
    val full = Screen.short || YtmPanel.hidesTop() || AppTheme.custom
    val motion = rememberPlayerMotion(nav)
    Box(modifier.fillMaxSize().then(if (motion.push && full) Modifier.clipToBounds() else Modifier)) {
        Column(Modifier.fillMaxSize().playerBackground(motion, full)) {
            // 视频真全屏连顶栏一起收掉，不做收起动画：转横屏那一下画面直接铺满
            if (appBar && !nav.videoFull) {
                val hiddenByWall = Screen.landscape && nav.stack.lastOrNull() == Page.CoverFlow
                AnimatedVisibility(!hiddenByWall, enter = expandVertically(Motion.hero()), exit = shrinkVertically(Motion.hero())) {
                    if (UiPref.showTopBar || AppTheme.custom) TopBar() else Spacer(Modifier.fillMaxWidth().statusBarsPadding())
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                // clipToBounds 会单独缓存内容层，全屏时也在这一层跳过重绘。推拉只平移一次。
                Box(Modifier.fillMaxSize().playerBackground(motion, !full || !motion.push), content = content)
                if (!full) PlayerOverlay(motion)
            }
        }
        if (full) PlayerOverlay(motion)
    }
}

/** 顶栏右边的搜索 + 最边上那一格（CornerBtn.kt）：在歌单/歌手/专辑页自适应切换为页内搜索，其余页面进全站搜索。两端共用。 */
@Composable fun TopActions(box: Dp, icon: Dp, avatar: Dp) {
    val nav = LocalNav.current
    val top = nav.stack.lastOrNull()
    // 多选、编辑盖住整页时页内搜索也被盖住了，按了看不到反应，先收起来
    val hideSearch = nav.player || top is Page.Search || nav.topLayer()?.ownBar == true
    val inPage = top.supportsPageSearch()
    val active = inPage && nav.pageFilterOn
    AnimatedVisibility(!hideSearch, enter = fadeIn(Motion.standard()) + expandHorizontally(Motion.standard()), exit = fadeOut(Motion.quick()) + shrinkHorizontally(Motion.quick())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(box).press(.92f, inPage) {
                    nav.player = false; nav.comments = null
                    if (inPage) nav.togglePageFilter()
                    else if (top !is Page.Search) nav.push(Page.Search)
                },
                contentAlignment = Alignment.Center,
            ) {
                NIcon(if (active) NIcons.close else NIcons.search, if (active) icon * 0.82f else icon, if (active) c.p else c.k)
            }
            Spacer(Modifier.width(6.dp))
        }
    }
    CornerBtn(box, icon, avatar)
}

/** 放视频的页：进来暂停音乐，底下不放迷你播放条 */
internal fun Page?.isVideo() = this is Page.Mv || this is Page.ChatVideo
