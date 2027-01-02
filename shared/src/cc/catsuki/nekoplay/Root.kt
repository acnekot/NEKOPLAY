package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.BackupPage
import cc.catsuki.nekoplay.ui.settings.DavMusicPage
import cc.catsuki.nekoplay.ui.settings.DebugPage
import cc.catsuki.nekoplay.ui.settings.DownloadsPage
import cc.catsuki.nekoplay.ui.settings.FeaturesPage
import cc.catsuki.nekoplay.ui.settings.FxPage
import cc.catsuki.nekoplay.ui.settings.LocalMusicPage
import cc.catsuki.nekoplay.ui.settings.StatsPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

sealed interface Page {
    data class Detail(val kind: String, val id: String, val title: String, val cover: String? = null) : Page
    data object Search : Page
    data object Settings : Page
    /** 登录主插件（首页来源）的账号 */
    data object Login : Page
    data class Artist(val id: String, val name: String) : Page
    data class Album(val id: String, val name: String, val cover: String? = null) : Page
    data class User(val uid: String, val name: String = "") : Page
    /** 用户的关注（[fans] 为 false）或粉丝列表；[total] 是主页上显示的人数 */
    data class Follows(val uid: String, val name: String, val fans: Boolean, val total: Int = 0) : Page
    data class Playlists(val kind: String, val arg: String, val title: String) : Page
    data object Square : Page
    data object NewAlbums : Page
    data object History : Page
    /** 风格日推 */
    data object DailyStyle : Page
    data class Subs(val kind: String) : Page
    data class Rank(val uid: String, val name: String) : Page
    data class Mv(val id: String, val name: String, val artist: String = "") : Page
    data object Mvs : Page
    data object Radios : Page
    data object Background : Page
    data object HomeLayout : Page
    data object Effects : Page
    data object VolumeNorm : Page
    data object Vst : Page
    data object Fm : Page
    data object Tuning : Page
    data object KeyMap : Page
    data object DlList : Page
    data object TaskbarLyric : Page
    data object StorageMgr : Page
    data object ListenSave : Page
    data object Local : Page
    /** 把本机的歌传到音源账号的云盘 */
    data object CloudUp : Page
    data object Dav : Page
    /** 电脑版：光驱里的音乐 CD */
    data object Cd : Page
    data object Backup : Page
    data object CrossResume : Page
    data object DebugLog : Page
    /** 开发者选项（关于页连点版本号解锁） */
    data object DevTools : Page
    /** 崩溃记录（开发者选项里，或上次闪退后的提示直接进） */
    data object Crashes : Page
    data class ArtistAlbums(val id: String, val name: String) : Page
    data object Stats : Page
    /** 年度总结：一页一页翻的听歌回顾 */
    data class Recap(val year: Int) : Page
    data object Recognize : Page
    /** 设置的二级分类页 */
    data class SetSub(val sec: String) : Page
    data object Feats : Page
    data object PluginMgr : Page
    data class PluginLogin(val pid: String, val slot: String? = null, val mode: String? = null) : Page
    data object BtnLayout : Page
    /** 看图挑样式：kind 是 player（播放页）或 ctrl（播放控件） */
    data class StylePick(val kind: String) : Page
    /** 播放页样式的大图，左右滑着看；index 是先看哪一种 */
    data class StyleZoom(val index: Int) : Page
    /** 个人封面：来源、模糊、渐变、大小和位置 */
    data object ProfileBg : Page
    /** 底栏放哪些入口、怎么排 */
    data object NavBar : Page
    data class SongWiki(val t: Track) : Page
    data object Meters : Page
    data class Mix(val index: Int = -1) : Page
    data object CoverFlow : Page
    data object SkinStudio : Page
    data class PluginPage(val id: String, val route: String = "") : Page
    data class PluginDetail(val id: String) : Page
    /** 音源账号的私信：[pid] 是音源插件 id；[folder] 是点开的那个文件夹（官方号消息这类），null 是全部 */
    data class Inbox(val pid: String, val folder: DmThread? = null) : Page
    /** 和一个人的对话；从会话列表进来时 [at] 是最后一条的时间、[had] 是标着几条没看 */
    data class Chat(val peer: DmPeer, val at: Long = 0, val had: Int = 0) : Page
    /** 私信里的一张图，能放大 */
    data class ChatPic(val pic: DmPic) : Page
    /** 私信里 [uid] 那段对话的一个视频 */
    data class ChatVideo(val uid: String, val video: DmCard.Video) : Page
}

/** 侧边栏跨根跳转的历史快照：切歌单或切标签后按后退 / 前进能无缝回到刚才看的页面 */
internal data class NavSnap(val tab: Int, val stack: List<Page>)

/** 全局界面状态 */
class Nav {
    var tab by mutableIntStateOf(0)
    val stack = mutableStateListOf<Page>()
    /** 前进历史：后退时记下退掉的页，按前进键或 Alt+→ 再回去；新打开页面时清空 */
    private val forwardStack = mutableStateListOf<Page>()
    private val backSnaps = mutableStateListOf<NavSnap>()
    private val forwardSnaps = mutableStateListOf<NavSnap>()
    internal val hasBackSnap: Boolean get() = backSnaps.isNotEmpty()
    val canForward: Boolean get() = forwardStack.isNotEmpty() || forwardSnaps.isNotEmpty()
    val canPageBack: Boolean get() = pageStep() != null
    fun goForward(): Boolean {
        val next = forwardStack.removeLastOrNull()
        if (next != null) {
            clearPageFilter(); queue = false; share = null; stack.add(next)
            return true
        }
        val snap = forwardSnaps.removeLastOrNull() ?: return false
        backSnaps.add(NavSnap(tab, stack.toList()))
        if (backSnaps.size > 32) backSnaps.removeAt(0)
        clearPageFilter(); queue = false; share = null
        tab = snap.tab
        stack.clear(); stack.addAll(snap.stack)
        return true
    }
    /** 侧边栏切换主入口或歌单：保留当前视图快照到历史栈，后退 / 前进不再断链 */
    fun switchRoot(targetTab: Int = tab, page: Page? = null) {
        player = false
        val same = tab == targetTab && ((page == null && stack.isEmpty()) || (page != null && stack.size == 1 && stack[0] == page))
        if (same) return
        backSnaps.add(NavSnap(tab, stack.toList()))
        if (backSnaps.size > 32) backSnaps.removeAt(0)
        forwardStack.clear(); forwardSnaps.clear()
        clearPageFilter(); queue = false; share = null
        tab = targetTab
        stack.clear()
        if (page != null) stack.add(page)
    }
    internal fun restoreBackSnap(): Boolean {
        val prev = backSnaps.removeLastOrNull() ?: return false
        forwardStack.clear()
        forwardSnaps.add(NavSnap(tab, stack.toList()))
        if (forwardSnaps.size > 32) forwardSnaps.removeAt(0)
        clearPageFilter(); queue = false; share = null
        tab = prev.tab
        stack.clear(); stack.addAll(prev.stack)
        return true
    }
    var player by mutableStateOf(false)
    var lyrics by mutableStateOf(false)
    var queue by mutableStateOf(false)
    /** 播放设备面板（#107） */
    var devices by mutableStateOf(false)
    private var toastState by mutableStateOf<String?>(null)
    /** 全局提示：设成文字就弹出，2.2 秒后自动收起；设成 null 立刻收起 */
    var toast: String?
        get() = toastState
        set(v) { toastState = v; if (v != null) { lastToast = v; toastSeq++ } }
    /** 最后一条提示文字：退场动画期间继续显示它，避免弹窗先缩成空块 */
    var lastToast by mutableStateOf(""); private set
    /** 每弹一次 +1：同一句话连弹也会重新计时、重新闪烁 */
    var toastSeq by mutableIntStateOf(0); private set
    var sheet by mutableStateOf<SheetSpec?>(null)
    var comments by mutableStateOf<Track?>(null)
    /** 正在给哪首歌做分享图片（LyricCard.kt） */
    var share by mutableStateOf<Track?>(null)
    /** 评论区里弹出来看的那一楼回复，只在评论区开着时有 */
    var floor by mutableStateOf<CommentFloor?>(null)
    /** 宽屏右侧面板：0 关 / 1 歌词 / 2 播放队列 */
    var side by mutableIntStateOf(0) // 默认不打开
    /** 封面墙宽屏模式下是否收起左侧边栏 */
    var hideSidebar by mutableStateOf(false)
    /** MV / 视频真全屏：藏起标题栏、侧边栏、底栏与迷你播放条，且横竖屏切换时不丢失状态 */
    var videoFull by mutableStateOf(false)
    /** 当前子页的自适应页内搜索开关与关键词（切页时自动重置） */
    var pageFilterOn by mutableStateOf(false)
    var pageFilterQuery by mutableStateOf("")
    var input by mutableStateOf<InputSpec?>(null)
    fun clearPageFilter() { pageFilterOn = false; pageFilterQuery = "" }
    fun togglePageFilter() { if (pageFilterOn) clearPageFilter() else pageFilterOn = true }
    fun push(p: Page) { clearPageFilter(); queue = false; share = null; forwardStack.clear(); forwardSnaps.clear(); stack.add(p) } // 手机的播放列表盖在页面上面，不收起就看不到新开的这页
    /** 顶栏上的头像 / 菜单图标：进设置。已经在设置里就回到设置首页，连着点不会叠出好几层 */
    fun openSettings() {
        player = false
        val at = stack.indexOf(Page.Settings)
        if (at < 0) { push(Page.Settings); return }
        clearPageFilter()
        while (stack.lastIndex > at) stack.removeAt(stack.lastIndex)
    }
    /** 页面里要先收起来的层（多选、编辑、子文件夹……），由 [PageLayer] 登记，后开的排在后面 */
    internal val layers = mutableStateListOf<NavLayer>()
    /** 返回键、Esc、边缘滑返：只退最上面的一层，顺序见 ui/NavBack.kt；没有可退的返回 false */
    fun back(): Boolean = perform(backStep())
    /** 页面左上角的返回：只在这一页里退，不去动旁边开着的歌词 / 队列侧栏 */
    fun pageBack(): Boolean = perform(pageStep())
    /** 播放页左上角的 ∨：先退歌词或队列，再收起播放页 */
    fun playerBack(): Boolean = perform(playerStep())
    /** 直接离开当前页：页面自己办完事要走（登录成功、关掉开发者选项），不管页里还开着什么 */
    fun pop() { clearPageFilter(); if (stack.isNotEmpty()) forwardStack.add(stack.removeAt(stack.lastIndex)) }
    /**
     * 关掉某些页面，比如删掉了的歌单：在最上面就退出去，压在别的页下面就抽走，已经离开了就什么都不动。
     * 联网办的事等到结果时，用户可能早就按了返回或打开了别的页，这时用 [pop] 会关错页。
     */
    fun close(which: (Page) -> Boolean) { if (stack.lastOrNull()?.let(which) == true) clearPageFilter(); stack.removeAll(which) }
    private fun perform(step: (() -> Unit)?): Boolean { step?.invoke(); return step != null }
}
val LocalNav = staticCompositionLocalOf { Nav() }

/** 两端共用的启动初始化（在 Plat.impl 赋值之后调用） */
object Boot {
    /** 快速首屏初始化：只加载界面渲染必需的轻量偏好与本地队列 */
    fun initFast() {
        Onboard.decide()
        AppGraph.current.playerConfig = PlayerConfig(preferredHomePlugin = { UiPref.homePlugin })
        AppGraph.current.initFast { Bg.init(); HomeLayout.init(); reloadPrefs() }
    }
    /** 延后后台初始化：首帧画完后再加载插件、WebDAV、更新检查、本地库与统计 */
    fun initDeferred() = AppGraph.current.initDeferred()
    fun init() { initFast(); initDeferred() }
    /** 重新读一遍设置（启动时、从备份恢复后） */
    fun reloadPrefs() {
        I18n.load(); ThemePref.load(); BgColor.load(); SkinStore.load(); Typo.load(); Look.load(); LayoutTheme.load(); LyricPref.load(); AnimStyle.load(); UiPref.load(); Vol.load(); Monet.load()
        Sleep.load(); DeskLyric.load(); DiscordPref.load(); Debug.load(); Features.load(); Labs.load(); PlayerLayout.load(); FmDockLayout.load(); SidePref.load(); DlPref.load()
        NavItems.load(); NotifyButtons.load(); Onboard.onPrefsReloaded()
        Perf.overlay.value = Plat.prefs("ui").getBoolean("perf", false)
        AppTheme.load()
        Store.reloadLiked(); FxStore.init(); HomeLayout.init()
    }
}

/** 动效速度：0 慢 / 1 标准 / 2 快 / 3 很快。弹簧的时长约与 1/√刚度 成正比，所以刚度按速度的平方缩放 */
/** chrome：桌面版的自绘标题栏（放在最上面，能用 LocalNav）；手机传 null */
@Composable fun Root(chrome: (@Composable () -> Unit)? = null) {
    val nav = remember { Nav() }
    QueueHistory.nav = nav
    LaunchedEffect(Unit) { Downloads.onMessage = { nav.toast = it } }
    PluginUiBus(nav)
    // 启动自动检查更新：首页渲染稳定后静默请求，有新版本弹出带动效的更新提示框
    LaunchedEffect(Unit) { if (Edition.selfUpdate) { delay(2500); Updater.autoCheck() } }
    SideEffect { Keys.nav = nav }
    LaunchedEffect(Unit) { withFrameNanos { Perf.markHomeReady() } }
    // 上次闪退过就提示一次；界面撑过 STABLE_MS 算启动成功，「连续打不开」清零（见 CrashLog）
    LaunchedEffect(Unit) { cc.catsuki.nekoplay.ui.settings.crashNotice(nav); delay(CrashLog.STABLE_MS); CrashLog.stable() }
    // 只关心「有没有歌」：播放 / 暂停 / 缓冲切换不再让整个 Root 重组
    val hasTrack by remember { Now.state.map { it.current != null }.distinctUntilChanged() }.collectAsState(Now.state.value.current != null)
    val err by Engine.error.collectAsState()
    val openPlayer by PlayerBus.openSeq.collectAsState()
    LaunchedEffect(openPlayer) { if (openPlayer > 0 && Now.state.value.current != null) nav.player = true }
    val openRecog by RecognizeBus.openSeq.collectAsState()
    LaunchedEffect(openRecog) {
        if (openRecog > 0 && Features.on("recog") && Plat.impl.mic != null) { nav.player = false; if (nav.stack.lastOrNull() != Page.Recognize) nav.push(Page.Recognize) }
    }
    // 手机横屏且已启用 3D 封面墙功能插件时自动进入封面墙；转回竖屏自动退出
    val allPlugs by Plugins.list.collectAsState()
    LaunchedEffect(Plugins.rev, Features.off) { AnimStyle.applyPlugin(if (Features.on("motion")) Plugins.activeMotionProfile() else null) }
    val cfEnabled = remember(allPlugs, Plugins.off) { Plugins.hasFeature("coverflow") }
    var autoCf by remember { mutableStateOf(false) }
    LaunchedEffect(Screen.landscape, cfEnabled, nav.videoFull) {
        if (nav.videoFull) return@LaunchedEffect
        if (Screen.landscape && cfEnabled) {
            if (nav.stack.lastOrNull() != Page.CoverFlow) { nav.player = false; nav.push(Page.CoverFlow); autoCf = true }
        } else if (!Screen.landscape && autoCf) {
            if (nav.stack.lastOrNull() == Page.CoverFlow) nav.stack.removeAt(nav.stack.lastIndex)
            autoCf = false
        }
    }
    LaunchedEffect(nav.stack.lastOrNull()) {
        val top = nav.stack.lastOrNull()
        if (nav.videoFull && top !is Page.Mv && top !is Page.ChatVideo) nav.videoFull = false
    }
    LaunchedEffect(err) { if (err != null) { nav.toast = err; Engine.error.value = null } }
    val engineNote by Engine.notice.collectAsState()
    LaunchedEffect(engineNote) { engineNote?.let { nav.toast = it; Engine.notice.value = null } }
    val remoteNote by Remote.notice.collectAsState()
    LaunchedEffect(remoteNote) { remoteNote?.let { nav.toast = it; Remote.notice.value = null } }
    LaunchedEffect(nav.toastSeq) { if (nav.toast != null) { delay(2200); nav.toast = null } }
    // 有没有歌不是快照状态，变了就重新算一次「能不能退」；其余的只在结果翻转时重组
    val canBack by remember(hasTrack) { derivedStateOf { nav.backStep() != null } }
    Plat.impl.BackHandler(canBack) { nav.back() }

    // 各页的界面状态（设置里返回停在原位，#365）放在宽窄屏两套布局外面
    CompositionLocalProvider(LocalNav provides nav) { ProvidePageStates(nav) {
        val dens = LocalDensity.current
        var showSplash by remember { mutableStateOf(LaunchSplashState.shouldPlay()) }
        val splashReveal = remember { Animatable(if (showSplash) 0f else 1f) }
        var rootPx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val phoneOnly = Plat.isDesktop && UiPref.desktopPhoneLayout
        fun updateBreakpoints(sz: androidx.compose.ui.unit.IntSize, d: Float) {
            if (sz.width <= 0 || sz.height <= 0 || UiScalePreview.freezeBreakpoint) return
            val wDp = sz.width / d
            val hDp = sz.height / d
            // 900dp 宽窄屏切换迟滞区间（868dp / 900dp）：拖窗掠过临界线时不再反复销毁重建布局树
            // 视频全屏转横屏后手机可能宽过 900dp：这时切到宽屏布局会重建视频页，进度和播放状态全丢，全屏期间先不切
            val w = if (nav.videoFull) Screen.wide else Screen.useWide(wDp, Screen.wide, phoneOnly)
            val sh = hDp < 720f; val nr = wDp < 360f; val ls = !Plat.isDesktop && wDp > hDp && hDp < 560f
            if (Screen.wide != w) Screen.wide = w
            val rm = wDp >= 1100f && hDp >= 700f; if (Screen.roomy != rm) Screen.roomy = rm
            if (Screen.short != sh) Screen.short = sh
            if (Screen.narrow != nr) Screen.narrow = nr
            if (Screen.landscape != ls) Screen.landscape = ls
        }
        LaunchedEffect(dens.density, UiScalePreview.freezeBreakpoint, phoneOnly) { updateBreakpoints(rootPx, dens.density) }
        // 退出视频全屏后屏幕会转回去，等转完再补算一次，免得按横屏的宽度切了布局又切回来
        LaunchedEffect(nav.videoFull) { if (!nav.videoFull) { delay(800); updateBreakpoints(rootPx, dens.density) } }
        LaunchedEffect(nav.stack.size, nav.stack.lastOrNull(), MotionEffects.originActive) { OriginBus.syncStack(nav.stack.toList()) }
        // 用普通 Box + onSizeChanged + liveScaleContainer 代替顶层 BoxWithConstraints：
        // 拖动缩放滑块或窗口时全程纯 GPU 实时响应、0 Subcompose、0 整树重组
        Box(Modifier.fillMaxSize().backdrop().liveScaleContainer().onPlaced { OriginBus.updateHost(it) }.onSizeChanged { sz ->
            rootPx = sz
            updateBreakpoints(sz, dens.density)
        }) {
            val wide = Screen.wide
            Box(Modifier.fillMaxSize().then(if (showSplash) Modifier.graphicsLayer {
                val rv = splashReveal.value
                if (rv < 0.999f) {
                    val s = 0.935f + 0.065f * rv
                    scaleX = s; scaleY = s
                    translationY = (1f - rv) * 18.dp.toPx()
                }
            } else Modifier)) {
            BgLayer()
            SkinLayersOverlay("global", 0f..99f)
            Column(Modifier.fillMaxSize()) {
            if (chrome != null && !nav.videoFull) ChromeTint(chrome)
            Box(Modifier.weight(1f).fillMaxWidth()) {
            // 宽窄屏切换直接切树（取消双树并发 AnimatedContent 淡入淡出，避免拖窗越过 900dp 断点时同时渲染两套播放页/评论页导致卡顿与花屏）
            val phonePane = if (phoneOnly) Modifier.align(Alignment.TopCenter).widthIn(max = PHONE_PANE).clipToBounds() else Modifier
            if (wide) WideLayout() else PhonePlayerFrame(nav, phonePane, appBar = chrome == null) {
                var subW by remember { mutableFloatStateOf(1f) }
                Box(Modifier.fillMaxSize().onSizeChanged { subW = it.width.toFloat().coerceAtLeast(1f) }) {
                    val sub = remember { Animatable(0f) }
                    val inSub = nav.stack.isNotEmpty()
                    // 往下拉退出后主页已经在原位露出来了，横向的退场直接跳到头
                    val pull = rememberPagePull { if (nav.stack.isEmpty()) sub.snapTo(0f); reset() }
                    LaunchedEffect(nav.stack.lastOrNull()) { pull.reset() }
                    LaunchedEffect(inSub) {
                        val spec = if (MotionEffects.geomContainer) tween(Motion.pageMs, easing = androidx.compose.animation.core.LinearEasing) else spF
                        sub.animateTo(if (inSub) 1f else 0f, spec)
                    }
                    // 首页 / 曲库：源点模式下就地景深微缩，常规模式下往左退 28% 形成视差，全程纯 graphicsLayer/drawBehind 0 重组
                    val originExp = MotionEffects.originExpand
                    Column(Modifier.fillMaxSize().graphicsLayer {
                        val sv = if (pull.active) 0f else sub.value
                        if (sv > 0.001f) {
                            if (originExp) {
                                val sc = 1f - .04f * sv; scaleX = sc; scaleY = sc
                            } else {
                                translationX = -size.width * .28f * sv
                                if (MotionEffects.pageScale) { val sc = 1f - .025f * sv; scaleX = sc; scaleY = sc }
                            }
                        }
                    }) {
                        // 开着子页面时主页和它的迷你条被盖住了，收起播放页不能飞过来
                        HeroLeavingScope({ nav.stack.isNotEmpty() }) {
                            Box(Modifier.weight(1f).fillMaxWidth()) { Tabs() }
                            if (hasTrack) MiniBar()
                        }
                        BottomNav()
                    }
                    val showSubScrim by remember { derivedStateOf { sub.value > 0.001f } }
                    if (showSubScrim) Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = .18f * sub.value * (1f - pull.progress))) })
                    SubLayer(sub, subW, pull)
                }
            }
            }
            }
            }
            SharedHeroHost()
            SkinLayersOverlay("global", 100f..399f)
            // 手机：顶栏加返回栏、迷你条加底栏都让开；宽屏：标题栏、底部播放条；全屏视频时全部隐去
            if (!nav.videoFull) {
                if (wide) PluginFloatHost((if (chrome != null) 60.dp else 0.dp) + 48.dp, 112.dp)
                else PluginFloatHost(108.dp, if (hasTrack) 138.dp else 70.dp, if (phoneOnly) Modifier.align(Alignment.TopCenter).widthIn(max = PHONE_PANE) else Modifier)
            }
            OnboardLayer(if (chrome != null) 60.dp else 0.dp)
            if (!wide) QueueSheet()
            if (!wide) CommentSheet() // PC 宽屏：评论放在右栏
            CommentFloorSheet(wide)
            SharePanel(wide)
            ActionSheet(wide)
            DevicePanel(wide)
            InputDialog()
            PluginConsentDialog()
            HostAskDialog()
            UpdateDialog(wide)
            LaunchedEffect(Unit) { CrossResume.start() }
            if (!nav.videoFull) {
                cc.catsuki.nekoplay.ui.settings.CrossResumeBanner(Modifier.align(Alignment.BottomCenter).padding(bottom = if (hasTrack) 144.dp else 84.dp).navigationBarsPadding().background(c.sheet))
                FmUndoHost(wide, chrome != null)
                UndoBar(Modifier.align(Alignment.BottomCenter).padding(bottom = if (hasTrack) 150.dp else 90.dp, start = 18.dp, end = 18.dp).navigationBarsPadding())
            }
            ToastHost(Modifier.align(Alignment.BottomCenter), hasTrack)
            PerfOverlay(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 6.dp, bottom = 140.dp))
            if (showSplash) MobileLaunchCover(splashReveal) { showSplash = false }
        }
    } }
}

/** 全局提示弹窗：闪两下进场、常亮停留，到时间缩小淡出；连弹时文字平滑切换并重新计时，底部高度随迷你播放条平滑移动 */
@Composable
private fun ToastHost(modifier: Modifier, hasTrack: Boolean) {
    val nav = LocalNav.current
    val base by animateDpAsState(if (hasTrack) 150.dp else 90.dp, Motion.standard(), label = "toastBottom")
    val undo by Undo.pending.collectAsState()
    // 撤销条占着这个位置时，提示让到它上面
    val bottom = if (undo != null) base + UNDO_BAR + 10.dp else base
    val flash = remember { Animatable(1f) }
    // 每弹一次（含同一句话连弹）都闪两下；关闭动效时不闪
    LaunchedEffect(nav.toastSeq) {
        if (nav.toast == null) return@LaunchedEffect
        flash.snapTo(1f)
        if (AnimStyle.off) return@LaunchedEffect
        // 入场就是闪两下：明暗硬切、不做渐变（亮 50ms → 灭 40ms → 亮 50ms → 灭 35ms → 常亮），之后一直亮到时间再缩小消失
        delay(50)
        flash.snapTo(0f); delay(40)
        flash.snapTo(1f); delay(50)
        flash.snapTo(0f); delay(35)
        flash.snapTo(1f)
    }
    AnimatedVisibility(nav.toast != null, modifier.padding(bottom = bottom, start = 24.dp, end = 24.dp).navigationBarsPadding(),
        enter = EnterTransition.None, // 入场靠上面的硬切闪烁，不再淡入 / 滑入
        exit = fadeOut(Motion.standard()) + scaleOut(Motion.standard(), targetScale = .6f)) {
        Box(Modifier.graphicsLayer { alpha = flash.value }.background(c.k)) {
            AnimatedContent(nav.lastToast, contentAlignment = Alignment.Center,
                transitionSpec = { (fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quick())) using SizeTransform(clip = false) { _, _ -> Motion.standard() } },
                label = "toastText") { text ->
                Box(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) { T(trKnown(text), 14, c.tagFg, lines = 3, lh = 1.4f, align = TextAlign.Center) }
            }
        }
    }
}

/** 独立作用域：每秒刷新性能数据只重组这个小浮窗，不牵连整个 Root */
@Composable private fun PerfOverlay(modifier: Modifier) {
    val active by Perf.active.collectAsState(false)
    if (active && Plat.impl.name != "android" && !Perf.fed) PerfFrameCounter()
    val po by Perf.overlay.collectAsState()
    if (!po) return
    val ps by Perf.stat.collectAsState()
    val text = Perf.overlayText(ps)
    if (text.isEmpty()) return
    Box(modifier.background(Color(0xCC000000)).padding(horizontal = 6.dp, vertical = 4.dp)) {
        T(text, 10, Color.White, mono = true, lines = 3, lh = 1.3f)
    }
}

/**
 * iOS 没有系统帧统计：性能浮窗或设置页性能区开着时自己数帧（安卓用系统 FrameMetrics，桌面版数窗口真正画了几次）。
 * 等帧会让界面每帧都重画，所以这里数到的是屏幕刷新率，不是平时真正重画的次数。
 * 刷新周期取最近 120 帧的中位数（60Hz 稳在 16.7ms，120Hz 稳在 8.3ms，不会被单次提前提交的短帧带偏误报掉帧），
 * 间隔超过 1.5 倍算掉帧；超过 0.5 秒的空档是窗口在后台 / 被系统节流，不算
 */
@Composable private fun PerfFrameCounter() = LaunchedEffect(Unit) {
    var last = 0L
    val win = ArrayDeque<Long>()
    while (true) androidx.compose.runtime.withFrameNanos { t ->
        val d = t - last
        if (last != 0L && d < 500_000_000L) {
            win.addLast(d); if (win.size > 120) win.removeFirst()
            val period = if (win.size >= 10) win.sorted()[win.size / 2].coerceIn(7_000_000L, 18_000_000L) else 16_666_667L
            Perf.frame(d, 0, win.size >= 10 && d > period * 3 / 2)
        }
        last = t
    }
}

@Composable fun TopBar() {
    if (AppTheme.custom) ThemedTopBar() else NekoTopBar()
}

@Composable private fun NekoTopBar() = CoverBarTint { bg ->
    val nav = LocalNav.current
    val p = c
    Row(Modifier.fillMaxWidth().background(bg).statusBarsPadding().height(56.dp).drawBehind {
        if (!Look.flat) drawRect(p.k, Offset(0f, size.height - 3.dp.toPx()), androidx.compose.ui.geometry.Size(size.width, 3.dp.toPx()))
    }.padding(start = 18.dp, end = 6.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        T("NEKOPLAY", Fs.PAGE, w = 900, ls = .02f, modifier = Modifier.press { nav.player = false; nav.stack.clear(); nav.tab = 0 })
        Spacer(Modifier.weight(1f))
        TopActions(44.dp, 22.dp, 34.dp)
        Spacer(Modifier.width(6.dp))
    }
}
