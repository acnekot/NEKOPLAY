package cc.catsuki.nekoplay

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ---------------- 配色：和 Flutter 版 tokens 完全一致 ----------------
data class Pal(
    val dark: Boolean, val k: Color, val p: Color, val s: Color, val s2: Color, val l1: Color, val l2: Color, val l3: Color,
    val bar: Color, val pop: Color, val tagBg: Color, val tagFg: Color, val hl: Color, val lyBg: Color, val lyFg: Color, val lyFg2: Color,
    val bad: Color, val ph: Color, val page: Color, val sheet: Color,
)
val Light = Pal(false, Color(0xFF0E1117), Color(0xFF1A4BE0), Color(0xFF46505E), Color(0xFF3D4350), Color(0x1F0E1117), Color(0x330E1117), Color(0x4D0E1117),
    Color(0xFFCBE0E7), Color(0xFFF1F7F8), Color(0xFF0E1117), Color.White, Color(0x80FFFFFF), Color(0x8CFFFFFF), Color(0xFF1A4BE0), Color(0xFF3D4350),
    Color(0xFFC42B2B), Color(0xFFB9D0D9), Color(0xFFD3E5EA), Color(0xFFE2EDEE))
val Dark = Pal(true, Color(0xFFE6EDF3), Color(0xFF5580F7), Color(0xFF9DA7B3), Color(0xFFB8C1CC), Color(0x1FE6EDF3), Color(0x33E6EDF3), Color(0x47E6EDF3),
    Color(0xFF2D333B), Color(0xFF373E47), Color(0xFFE6EDF3), Color(0xFF2D333B), Color(0x12FFFFFF), Color(0xFFF0F2F5), Color(0xFF0E1117), Color(0xFF0E1117),
    Color(0xFFF85149), Color(0xFF1B2027), Color(0xFF2D333B), Color(0xFF2D333B))
val LocalPal = compositionLocalOf { Light }
val c: Pal @Composable get() = LocalPal.current

/** 深浅色：0 跟随系统 / 1 浅色 / 2 深色 */
/**
 * 界面风格：只剩无边框（去掉所有框线和分隔线，控件改用浅色底块区分）。
 * 原来的 BenchLab 粗线框选项已删，存过 0 的老设置读进来也按无边框；style 留着给测试和皮肤预览临时切
 */
object Look {
    var style by mutableIntStateOf(1)
    val flat get() = style == 1
    fun load() { style = 1; if (Plat.prefs("ui").getInt("look", 1) != 1) Plat.prefs("ui").edit().putInt("look", 1).apply() }
}

/** 主题布局（跟着 设置 → 外观 → 外观主题 换）：迷你播放条和手机底栏的样式。0 NEKOPLAY（默认）/ 1 唱片（一行歌名 + 小唱片 + 圆环进度键，底栏只给选中项上色） */
object LayoutTheme {
    val NAMES = listOf("NEKOPLAY", "唱片")
    var style by mutableIntStateOf(0)
    val disc get() = style == 1
    fun load() { style = Plat.prefs("ui").getInt("layout_theme", 0).coerceIn(0, NAMES.lastIndex) }
    fun set(v: Int) { style = v; Plat.prefs("ui").edit().putInt("layout_theme", v).apply() }
}

/** 边框：有自定义皮肤时按皮肤默认边框与圆角绘制；否则无边框主题下不画 */
@Composable fun Modifier.nb(width: Dp, color: Color): Modifier {
    val sk = SkinStore.active()
    if (sk != null) {
        val sh = sk.defaultShape
        val bd = sk.defaultBorder ?: if (Look.flat) null else SkinBorder(SkinBorderMode.Solid, width.value, "\$ink")
        // 调用方给了特别的颜色（选中、报错等）就保留，只有默认墨色才换成皮肤的边框色
        val keep = if (color != c.k) color else null
        return this.then(if (sh != null) Modifier.skinSurface(null, bd, sh, c, borderColorValue = keep) else Modifier.skinBorder(bd, null, c, colorValue = keep))
    }
    return if (Look.flat) this else border(width, color)
}
/** 控件边框：有自定义皮肤时按皮肤边框/形状绘制；无边框主题下改成一块浅色底，按钮、输入框仍然看得出范围 */
@Composable fun Modifier.nbf(width: Dp, color: Color): Modifier {
    val sk = SkinStore.active()
    if (sk != null) {
        val sh = sk.defaultShape
        val bd = sk.defaultBorder
        val bg = if (bd == null || bd.mode == SkinBorderMode.None) c.k.copy(alpha = .07f) else Color.Transparent
        return this.skinSurface(null, bd, sh, c, fallbackBg = bg, borderColorValue = if (color != c.k) color else null)
    }
    return if (Look.flat) background(c.k.copy(alpha = .07f)) else border(width, color)
}
/** 分区粗线：无边框主题下只留间距 */
@Composable fun Rule() { if (Look.flat) Spacer(Modifier.height(3.dp)) else Box(Modifier.fillMaxWidth().height(3.dp).background(c.k)) }

object ThemePref {
    var mode by mutableIntStateOf(0)
    /** 界面现在用的主色，给不在界面里画的地方用（iOS 画中画歌词） */
    var accent by mutableStateOf(Light.p)
    fun load() { mode = Plat.prefs("ui").getInt("theme", 0) }
    fun set(m: Int) { mode = m; Plat.prefs("ui").edit().putInt("theme", m).apply() }
}

@Composable private fun MonetCoverWatcher() {
    val cover = if (Monet.mode == 3) Now.state.collectAsState().value.current?.cover else null
    LaunchedEffect(Monet.mode, Monet.hue, Monet.algo, cover, Bg.on, Bg.source) { Monet.refresh(cover) }
}

@Composable fun NekoTheme(content: @Composable () -> Unit) {
    val dark = when (ThemePref.mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    // 莫奈取色抽到独立节点，避免播放状态变化触发整个 NekoTheme 顶层重组
    MonetCoverWatcher()
    val customPal = SkinStore.activePal()
    // 设置里自定义的深色 / 浅色背景色在这一层换掉底色，所有页面和播放页样式都读这套配色
    // 外观主题（Spotify / YT Music）自带配色，完整皮肤的配色优先
    // 装扮开着时整套颜色从画里来，下面这些都不看
    val outfit = if (Outfit.on) Outfit.pal(dark) else null
    val base = outfit ?: remember(customPal, dark, BgColor.light, BgColor.dark, CustomBg.on, AppTheme.id) { BgColor.apply(customPal ?: AppTheme.pal(dark) ?: if (dark) Dark else Light) }
    // 全局缩放：拖窗期间通过 UiScalePreview 做纯 GPU 实时响应（0 重组），停手 180ms 后无缝原子落位到原生 LocalDensity
    val d = androidx.compose.ui.platform.LocalDensity.current
    val winInfo = androidx.compose.ui.platform.LocalWindowInfo.current
    var settledAuto by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(UiPref.autoScale, d.density) {
        if (!UiPref.autoScale || !Plat.isDesktop) {
            settledAuto = 1f
            UiScalePreview.liveAutoScale = null
            return@LaunchedEffect
        }
        var job: kotlinx.coroutines.Job? = null
        snapshotFlow { winInfo.containerSize.width }.collect { winPx ->
            if (winPx <= 0) return@collect
            val logicalW = winPx / d.density
            val target = if (logicalW < 760f) 1f else (((logicalW / 1280f).coerceIn(.85f, 1.25f) * 100f).roundToInt() / 100f)
            if (kotlin.math.abs(target - settledAuto) >= 0.005f) {
                UiScalePreview.liveAutoScale = target
                job?.cancel()
                job = launch {
                    kotlinx.coroutines.delay(180)
                    settledAuto = target
                    UiScalePreview.liveAutoScale = null
                }
            } else {
                job?.cancel()
                UiScalePreview.liveAutoScale = null
            }
        }
    }
    val userScale = UiPref.scale / 100f
    SideEffect {
        UiScalePreview.committedUserScale = userScale
        UiScalePreview.committedAutoScale = settledAuto
    }
    val finalScale = (userScale * settledAuto).coerceIn(.6f, 1.6f)
    val dens = remember(d, finalScale) { androidx.compose.ui.unit.Density(d.density * finalScale, d.fontScale) }
    val resolvedPal = if (customPal != null || outfit != null) base else if (Monet.on) Monet.apply(base) else base
    SideEffect { ThemePref.accent = resolvedPal.p }
    CompositionLocalProvider(LocalPal provides animPal(resolvedPal), androidx.compose.ui.platform.LocalDensity provides dens, content = content)
}

/** 配色切换（换歌跟封面变色）时背景层和主色做一个渐变；动效关闭时直接短路，零协程开销 */
@Composable private fun animPal(t: Pal): Pal {
    if (AnimStyle.off) return t
    val sp = Motion.crossfade<Color>()
    @Composable fun a(v: Color, l: String) = androidx.compose.animation.animateColorAsState(v, sp, label = l).value
    return t.copy(p = a(t.p, "p"), page = a(t.page, "pg"), bar = a(t.bar, "bar"), sheet = a(t.sheet, "sh"), pop = a(t.pop, "pop"), ph = a(t.ph, "ph"), lyBg = a(t.lyBg, "ly"), tagFg = a(t.tagFg, "tf"))
}

/** 背景：深色纯平，浅色 165° 渐变 + 两个淡光斑（缓存 Brush，避免每帧重算渐变；软件渲染时整块存成图，见 [paintOnce]） */
@Composable fun Modifier.backdrop(): Modifier {
    val p = c
    val soft = LocalSoftwareRendering.current
    if (Outfit.on || (AppTheme.custom && SkinStore.activePal() == null)) return background(p.page)
    if (SkinStore.activePal() != null || Monet.on || BgColor.active(p.dark) != null) return if (p.dark) background(p.page) else paintOnce(soft) {
        val bg = Brush.linearGradient(listOf(p.bar, p.page, p.sheet), Offset(size.width * .37f, 0f), Offset(size.width * .63f, size.height))
        return@paintOnce { drawRect(bg) }
    }
    return if (p.dark) background(p.page) else paintOnce(soft) {
        val bg = Brush.linearGradient(listOf(Color(0xFFC6DCE4), Color(0xFFD3E5EA), Color(0xFFE2EDEE)), Offset(size.width * .37f, 0f), Offset(size.width * .63f, size.height))
        val r1 = 130.dp.toPx(); val c1 = Offset(size.width + 80.dp.toPx() - r1, 120.dp.toPx() + r1)
        val b1 = Brush.radialGradient(listOf(Color(0x33FFD9B0), Color(0x00FFD9B0)), c1, r1)
        val r2 = 140.dp.toPx(); val c2 = Offset(-90.dp.toPx() + r2, size.height - 160.dp.toPx() - r2)
        val b2 = Brush.radialGradient(listOf(Color(0x33A8C8FF), Color(0x00A8C8FF)), c2, r2)
        return@paintOnce {
            drawRect(bg)
            drawCircle(b1, r1, c1)
            drawCircle(b2, r2, c2)
        }
    }
}

// ---------------- 字体：Inter（西文数字）+ JetBrains Mono（等宽），中文跟系统 ----------------
// 可变字体在安卓上按粗细切换不可靠，改为预先生成好的各粗细静态字体（只含西文和常用符号）
val Inter: FontFamily get() = Plat.impl.inter
val Mono: FontFamily get() = Plat.impl.mono

/**
 * 字号规范（全局只用这几档，T() 会把其它数值自动对齐到最近一档）：
 *   11 标签 / 12 时间与数字信息 / 13 次要说明 / 15 按钮与卡片标题 / 16 列表与设置标题
 *   20 小标题与歌词 / 24 页面标题 / 28 主标题 / 46 日期大数字
 */
object Fs {
    const val TAG = 11; const val META = 12; const val SUB = 13; const val BODY = 15; const val TITLE = 16
    const val HEAD = 20; const val PAGE = 24; const val HERO = 28; const val DISPLAY = 46
    private val scale = intArrayOf(TAG, META, SUB, BODY, TITLE, HEAD, PAGE, HERO, DISPLAY)
    fun snap(v: Int): Int = if (v < TAG) v else scale.minBy { kotlin.math.abs(it - v) }
}

/** 字体：1 Inter 无衬线（默认，英文数字用 Inter，中文跟系统）/ 0 系统字体 */
object Typo {
    /** 0 系统字体 / 1 Inter（默认）/ 2 导入的字体文件 */
    var sans by mutableIntStateOf(1)
    val family: FontFamily get() = when (sans) { 1 -> Inter; 2 -> CustomFont.family ?: Inter; else -> FontFamily.Default }
    fun load() {
        sans = Plat.prefs("ui").getInt("font2", 1)
        val fam = CustomFont.load()
        if (sans == 2 && fam == null) sans = 1
    }
    fun set(v: Int) { sans = v; Plat.prefs("ui").edit().putInt("font2", v).apply() }
}

/** 对应 Flutter 的 NText.sans / NText.mono。lh 为行高倍数（0 = 字体默认） */

object Screen {
    /** 保留 32dp 的迟滞区间，防止拖窗时在两个布局间反复跳动。 */
    internal fun useWide(widthDp: Float, wasWide: Boolean, phoneOnly: Boolean): Boolean =
        !phoneOnly && widthDp >= (if (wasWide) 868f else 900f)

    var wide by mutableStateOf(false)
    /** 窗口至少 1100 × 700dp：留白给足；更小的窗口只加左右和分区间距的一半 */
    var roomy by mutableStateOf(false)
    /** 矮屏（窗口高度 < 720dp，比如 4.7 寸以下的 iPhone）：打开播放页时收起顶栏，把高度让给封面 */
    var short by mutableStateOf(false)
    /** 窄屏（宽度 < 360dp，比如 iPhone SE 一代）：按钮文字缩小、少留边 */
    var narrow by mutableStateOf(false)
    /** 手机横屏（非桌面端且宽大于高、高度 < 560dp）：用于横屏自动触发 3D 封面墙 */
    var landscape by mutableStateOf(false)
}

/** 操作按钮行：手机占满一行；宽屏靠右，播放全部和随机播放一样大（和列表右侧的时长对齐） */

/** 装扮的画从顶栏、播放条和底栏后面透出来；字压在上面也够清楚，画那一层已经按次要文字算过 */
@Composable fun barBg(): Color = if (Outfit.on) c.bar.copy(alpha = .2f) else if (Bg.on) c.bar.copy(alpha = UiPref.barAlpha) else c.bar

/** 细节偏好（详细调整页） */
object UiPref {
    /** 是否在 macOS 上运行（窗口圆角只在 Mac 上提供） */
    val isMac: Boolean by lazy { Plat.isDesktop && (System.getProperty("os.name") ?: "").lowercase().contains("mac") }
    var showBuffer by mutableStateOf(true)      // 进度条上显示已缓存的部分
    var lyricBlur by mutableStateOf(true)       // 歌词远处轻微模糊
    var karaoke by mutableStateOf(true)         // 逐字高亮
    var barAlpha by mutableFloatStateOf(.5f)    // 有背景时栏位的不透明度
    var lowMem by mutableStateOf(false)         // 省内存模式
    var scale by mutableIntStateOf(100)        // 全局缩放（%）
    var desktopPhoneLayout by mutableStateOf(false)
    var autoScale by mutableStateOf(false)      // 桌面：按窗口宽度自适应缩放（默认关，避免拖窗松手后界面跳变）
    var round by mutableStateOf(true)          // macOS：窗口圆角
    var macTrafficLights by mutableStateOf(false) // macOS：左上角红黄绿窗口按钮（关掉时用右上角 - □ ×）
    var tray by mutableStateOf(true)            // 桌面：关闭窗口时留在托盘继续播放
    var autoHideSide by mutableStateOf(true)    // PC 播放页按钮竖栏：鼠标靠近才显示
    var autoHideSideTouch by mutableStateOf(false) // 平板宽屏播放页按钮竖栏：默认常驻，打开后点一下 / 划过才显示
    /** 当前设备用哪个开关：电脑看 autoHideSide，平板（触屏）看 autoHideSideTouch */
    val sideAutoHideHere: Boolean get() = if (Plat.isDesktop) autoHideSide else autoHideSideTouch
    var coverPct by mutableIntStateOf(80)       // 宽屏播放页封面大小（占可用空间的百分比）
    var swipeComments by mutableStateOf(true)   // 手机竖屏播放页：封面页往上划打开评论区（歌词页不响应）
    var lyricAutoHide by mutableStateOf(false)  // 歌词页播放时几秒没碰就淡出进度条和播放键，碰一下回来（LyricChrome.kt）
    var room by mutableIntStateOf(0)   // 电脑宽屏的留白档位（Room.kt）：0 紧凑 / 1 稍松 / 2 适中 / 3 宽松
    var showTopBar by mutableStateOf(true)   // 手机竖屏最上面的 NEKOPLAY 顶栏；关掉后曲库最底下出现设置和搜索入口
    var cornerMenu by mutableStateOf(false)   // 顶栏上进设置的按钮：false 头像 / true 菜单图标
    var playerCorner by mutableIntStateOf(0)   // 播放页开着时那个位置放什么：0 分享 / 1 隐藏
    var libProfile by mutableStateOf(true)   // 曲库最顶上的个人资料（关掉后曲库从标题开始，不再拉资料）
    var libProfileBg by mutableIntStateOf(0)   // 个人封面（曲库顶上）：0 主页图 / 1 自定义 / 2 关闭
    var libProfileBlur by mutableIntStateOf(0)   // 横幅模糊：0 不模糊 … 30 很模糊
    var libProfileFade by mutableIntStateOf(PROFILE_FADE_DEFAULT)   // 横幅下缘渐变占横幅高度的百分比（10 … 100）
    var libProfileH by mutableIntStateOf(PROFILE_H_DEFAULT)   // 横幅高度（dp，110 … 260）
    var libProfileZoom by mutableIntStateOf(100)   // 图片缩放（%，100 … 300）
    var libProfileX by mutableIntStateOf(0)   // 图片露出哪一块：-100 最左 … 100 最右（相对比例，换图也不露空边）
    var libProfileY by mutableIntStateOf(0)   // -100 最上 … 100 最下
    var bannerEdge by mutableIntStateOf(0)   // 横幅的下缘，曲库顶上和个人主页（自己和别人的）一起管：0 渐变 / 1 像素（用像素点消失）
    var homePlugin by mutableStateOf("")   // 首页内容来源：插件 id，或 "mix" 混合；空 = 第一个可用音源
    /** 歌曲行 VIP 小标放哪：0 歌名后、1 歌手前、2 行尾、3 不显示（所有歌曲列表统一生效） */
    var vipPos by mutableIntStateOf(VIP_AFTER_TITLE)
    var trackNum by mutableStateOf(false)    // 歌单 / 专辑的歌曲列表左边显示序号
    const val VIP_AFTER_TITLE = 0
    const val VIP_BEFORE_ARTIST = 1
    const val VIP_ROW_END = 2
    const val VIP_HIDDEN = 3
    private val k get() = Plat.prefs("ui")
    fun load() {
        showBuffer = k.getBoolean("buf", true); lyricBlur = k.getBoolean("lblur", true); karaoke = k.getBoolean("kara", true); barAlpha = k.getFloat("barA", .5f); lowMem = k.getBoolean("lowMem", false); tray = k.getBoolean("tray", true); coverPct = k.getInt("coverPct", 80); autoHideSide = k.getBoolean("sideAuto", true); autoHideSideTouch = k.getBoolean("sideAutoTouch", false); scale = k.getInt("scale", 100).coerceIn(60, 150); autoScale = k.getBoolean("autoScale", false); round = k.getBoolean("round", true); homePlugin = k.getString("homePlugin", null) ?: listOf("netease", "qqmusic", "kugou", "mix").getOrElse(k.getInt("homeSrc", -1)) { "" }
        macTrafficLights = k.getBoolean("macTrafficLights", false)
        swipeComments = k.getBoolean("swipeCmt", true)
        lyricAutoHide = k.getBoolean("lyricAutoHide", false)
        desktopPhoneLayout = Plat.isDesktop && k.getBoolean("desktopPhoneLayout", false)
        showTopBar = k.getBoolean("topBar", true)
        cornerMenu = k.getBoolean("cornerMenu", false)
        playerCorner = k.getInt("playerCorner", 0).coerceIn(0, 1)
        libProfile = k.getBoolean("libProfile", true)
        libProfileBg = k.getInt("libProfileBg", 0).coerceIn(0, 2)
        libProfileBlur = k.getInt("libProfileBlur", 0).coerceIn(0, 30)
        libProfileFade = k.getInt("libProfileFade", PROFILE_FADE_DEFAULT).coerceIn(10, 100)
        libProfileH = k.getInt("libProfileH", PROFILE_H_DEFAULT).coerceIn(110, 260)
        room = k.getInt("room", 0).coerceIn(0, Room.NAMES.lastIndex)
        libProfileZoom = k.getInt("libProfileZoom", 100).coerceIn(100, 300)
        libProfileX = k.getInt("libProfileX", 0).coerceIn(-100, 100)
        libProfileY = k.getInt("libProfileY", 0).coerceIn(-100, 100)
        bannerEdge = k.getInt("userEdge", 0).coerceIn(0, 1)
        // 曲库横幅以前另存一份 libProfileEdge，两份总是一起写、默认都是渐变，看不出渐变是不是自己选的：哪边选过像素就沿用像素，合成一份
        val old = k.getInt("libProfileEdge", -1)
        if (old >= 0) { bannerEdge = maxOf(bannerEdge, old.coerceAtMost(1)); k.edit().putInt("userEdge", bannerEdge).remove("libProfileEdge").apply() }
        vipPos = k.getInt("vipPos", VIP_AFTER_TITLE).coerceIn(VIP_AFTER_TITLE, VIP_HIDDEN)
        trackNum = k.getBoolean("trackNum", false)
        CommentBg.load()
    }
    fun save() {
        k.edit().putBoolean("buf", showBuffer).putBoolean("lblur", lyricBlur).putBoolean("kara", karaoke).putFloat("barA", barAlpha).putBoolean("lowMem", lowMem).putBoolean("tray", tray).putInt("coverPct", coverPct).putBoolean("sideAuto", autoHideSide).putBoolean("sideAutoTouch", autoHideSideTouch).putInt("scale", scale).putBoolean("autoScale", autoScale).putBoolean("round", round).putBoolean("macTrafficLights", macTrafficLights).putString("homePlugin", homePlugin)
            .putBoolean("swipeCmt", swipeComments).putBoolean("topBar", showTopBar).putBoolean("libProfile", libProfile).putInt("libProfileBg", libProfileBg)
            .putInt("libProfileBlur", libProfileBlur).putInt("libProfileFade", libProfileFade).putInt("libProfileH", libProfileH)
            .putInt("libProfileZoom", libProfileZoom).putInt("libProfileX", libProfileX).putInt("libProfileY", libProfileY)
            .putBoolean("lyricAutoHide", lyricAutoHide).putInt("room", room)
            .putInt("userEdge", bannerEdge).putBoolean("cornerMenu", cornerMenu).putInt("playerCorner", playerCorner)
            .putInt("vipPos", vipPos).putBoolean("trackNum", trackNum)
            .apply { if (Plat.isDesktop) putBoolean("desktopPhoneLayout", desktopPhoneLayout) }.apply()
    }
}

/** 歌词样式与字号（支持预设切换及 JSON 导入导出；歌词页 / 右栏 / 播放页共用） */
object LyricPref {
    val STYLES = listOf("大字流动", "平滑跟进", "居中经典", "逐字浮光")
    val ANCHORS = listOf("顶部", "保留上一句", "偏上", "居中")
    val ALIGNS = listOf("左对齐", "居中")
    var style by mutableIntStateOf(0)
    var size by mutableIntStateOf(24)
    /** 当前句停在哪：0 顶部 / 1 第二行（上面保留上一句）/ 2 偏上三分之一 / 3 居中。
     *  独立设置：换滚动样式、导入样式 JSON 都不会改它（当前句指示条 accentBar 同样不随预设变） */
    var anchor by mutableIntStateOf(1)
    /** 对齐：0 左对齐 / 1 居中 */
    var align by mutableIntStateOf(0)
    var gap by mutableIntStateOf(26)
    var scrollMs by mutableIntStateOf(580)
    var staggerMs by mutableIntStateOf(35)
    var activeScale by mutableFloatStateOf(1.08f)
    var idleBackMs by mutableIntStateOf(3000)
    var accentBar by mutableStateOf(false)
    var customName by mutableStateOf("")
    /** 译文字号（#111）：0 = 跟原来一样按歌词字号自动算，其余是固定字号，只改译文 */
    var trSize by mutableIntStateOf(0)
    const val TR_MIN = 10; const val TR_MAX = 32
    /** 译文实际用的字号：没单独设时用各歌词样式原来的 [auto] */
    fun trSp(auto: Float): Float = if (trSize > 0) trSize.toFloat() else auto

    /** 选一种样式时一起换掉的几项 */
    class Preset(val align: Int, val gap: Int, val scrollMs: Int, val staggerMs: Int, val scale: Float, val idleMs: Int)
    val PRESETS = listOf(
        Preset(0, 26, 520, 35, 1.08f, 3000), Preset(0, 28, 580, 0, 1.06f, 1000),
        Preset(1, 22, 460, 0, 1.08f, 2000), Preset(0, 30, 540, 50, 1.04f, 2600),
    )

    private val k get() = Plat.prefs("ui")
    fun applyPreset(idx: Int) {
        style = idx.coerceIn(0, STYLES.lastIndex); customName = ""
        PRESETS[style].let { align = it.align; gap = it.gap; scrollMs = it.scrollMs; staggerMs = it.staggerMs; activeScale = it.scale; idleBackMs = it.idleMs }
        save()
    }
    fun changeAnchor(v: Int) { anchor = v.coerceIn(0, 3); save() }
    fun changeAlign(v: Int) { align = v.coerceIn(0, 1); save() }
    fun set(v: Int) { size = v.coerceIn(16, 40); save() }
    fun save() {
        k.edit().putInt("lyricStyle", style).putInt("lyricSize", size).putInt("lyricAnchor", anchor)
            .putInt("lyricAlign", align).putInt("lyricGap", gap).putInt("lyricScrollMs", scrollMs)
            .putInt("lyricStaggerMs", staggerMs).putFloat("lyricScale", activeScale)
            .putInt("lyricIdleMs", idleBackMs).putBoolean("lyricBar", accentBar)
            .putString("lyricCustomName", customName).putInt("lyricTrSize", trSize).apply()
    }
    fun load() {
        style = k.getInt("lyricStyle", 0).coerceIn(0, STYLES.lastIndex)
        size = k.getInt("lyricSize", 24).coerceIn(16, 40)
        anchor = k.getInt("lyricAnchor", 1).coerceIn(0, 3)
        align = k.getInt("lyricAlign", if (style == 2) 1 else 0).coerceIn(0, 1)
        gap = k.getInt("lyricGap", if (style == 1) 28 else 26).coerceIn(10, 60)
        scrollMs = k.getInt("lyricScrollMs", 580).coerceIn(120, 1500)
        staggerMs = k.getInt("lyricStaggerMs", if (style == 0) 35 else 0).coerceIn(0, 120)
        activeScale = k.getFloat("lyricScale", 1.08f).coerceIn(1f, 1.35f)
        idleBackMs = k.getInt("lyricIdleMs", if (style == 1) 1000 else 3000).coerceIn(500, 8000)
        accentBar = k.getBoolean("lyricBar", style == 1)
        customName = k.getString("lyricCustomName", "") ?: ""
        trSize = k.getInt("lyricTrSize", 0).let { if (it <= 0) 0 else it.coerceIn(TR_MIN, TR_MAX) }
    }
    fun exportJson(): String = org.json.JSONObject()
        .put("format", "nekoplay-lyric-style-v1")
        .put("name", customName.ifBlank { STYLES.getOrElse(style) { "自定义" } })
        .put("style", style).put("size", size).put("align", align)
        .put("gap", gap).put("scrollMs", scrollMs).put("staggerMs", staggerMs)
        .put("activeScale", activeScale.toDouble()).put("idleBackMs", idleBackMs)
        .put("accentBar", accentBar).put("trSize", trSize).put("karaoke", UiPref.karaoke).put("blur", UiPref.lyricBlur)
        .toString(2)
    fun importJson(raw: String): String {
        val o = org.json.JSONObject(raw.trim())
        if (o.has("style")) style = o.optInt("style", style).coerceIn(0, STYLES.lastIndex)
        if (o.has("size")) size = o.optInt("size", size).coerceIn(16, 40)
        // 旧样式 JSON 里的 anchor 字段忽略：当前句位置是独立设置，不跟样式走
        if (o.has("align")) align = o.optInt("align", align).coerceIn(0, 1)
        if (o.has("gap")) gap = o.optInt("gap", gap).coerceIn(10, 60)
        if (o.has("scrollMs")) scrollMs = o.optInt("scrollMs", scrollMs).coerceIn(120, 1500)
        if (o.has("staggerMs")) staggerMs = o.optInt("staggerMs", staggerMs).coerceIn(0, 120)
        if (o.has("activeScale")) activeScale = o.optDouble("activeScale", activeScale.toDouble()).toFloat().coerceIn(1f, 1.35f)
        if (o.has("idleBackMs")) idleBackMs = o.optInt("idleBackMs", idleBackMs).coerceIn(500, 8000)
        if (o.has("accentBar")) accentBar = o.optBoolean("accentBar", accentBar)
        if (o.has("trSize")) trSize = o.optInt("trSize", trSize).let { if (it <= 0) 0 else it.coerceIn(TR_MIN, TR_MAX) }
        if (o.has("karaoke") || o.has("blur")) {
            if (o.has("karaoke")) UiPref.karaoke = o.optBoolean("karaoke", UiPref.karaoke)
            if (o.has("blur")) UiPref.lyricBlur = o.optBoolean("blur", UiPref.lyricBlur)
            UiPref.save()
        }
        customName = o.optString("name", "").trim().take(24)
        save()
        return customName.ifBlank { STYLES.getOrElse(style) { "自定义样式" } }
    }
}

/** 带角标的封面：封面图 + 右下角蓝底白色图标；没有封面时退回图标块 */

/** 横幅下缘渐变默认占 60%，用缓动曲线过渡，看不出分界线 */
const val PROFILE_FADE_DEFAULT = 60
const val PROFILE_H_DEFAULT = 150
