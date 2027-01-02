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
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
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
import coil3.compose.AsyncImagePainter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ---------------- 配色：和 Flutter 版 tokens 完全一致 ----------------
/** [fitMin] 不为空时：放不下先把字号往下缩（最小到 fitMin），缩到底还放不下才出省略号 */
@Composable fun T(text: String, size: Number = 15, color: Color = c.k, w: Int = 400, mono: Boolean = false, lines: Int = 1, modifier: Modifier = Modifier,
                  ls: Float = 0f, lh: Float = 0f, underline: Boolean = false, align: androidx.compose.ui.text.style.TextAlign? = null, fitMin: Number? = null, strike: Boolean = false) {
    val sz = if (size is Int) Fs.snap(size).toFloat() else size.toFloat()
    BasicText(text, modifier, TextStyle(color = color, fontSize = sz.sp, fontWeight = FontWeight(w), fontFamily = if (mono) Mono else Typo.family,
        letterSpacing = (ls * sz).sp, lineHeight = if (lh > 0) (sz * lh).sp else androidx.compose.ui.unit.TextUnit.Unspecified,
        textDecoration = if (strike) TextDecoration.LineThrough else if (underline) TextDecoration.Underline else null, textAlign = align ?: androidx.compose.ui.text.style.TextAlign.Unspecified),
        maxLines = lines, overflow = TextOverflow.Ellipsis,
        autoSize = fitMin?.let { androidx.compose.foundation.text.TextAutoSize.StepBased(it.toFloat().sp, sz.sp, .5f.sp) })
}

/** 按下：变淡到 0.7，按钮再缩到 0.96；松手弹回（和 Flutter 版 Tap 一致） */
/** 长按复制：返回一个函数，传要复制的文字和提示里的名字 */
@Composable fun rememberCopy(): (String, String) -> Unit {
    @Suppress("DEPRECATION") val cb = androidx.compose.ui.platform.LocalClipboardManager.current
    val nav = LocalNav.current
    return remember(cb, nav) { { text, what -> cb.setText(androidx.compose.ui.text.AnnotatedString(text)); nav.toast = "已复制$what" } }
}

/**
 * 电脑上鼠标移到能点的东西上的样子：[DIM] 整块淡一点（按钮、图标、卡片）；[ROW] 垫一层浅底、左右各出去一点（列表里没有内边距的整行）；
 * [FILL] 垫一层浅底、正好盖满（自己有内边距的行）；[OFF] 调用处自己画
 */
enum class Hov { DIM, ROW, FILL, OFF }

/** 电脑右键菜单的位置锚点：只在 rightClick 刚触发时生效，普通确认/选择弹窗仍居中 */
internal object ContextMenuAnchor {
    var pos: Offset? = null
    private var atNs: Long = 0L
    fun record(p: Offset) { pos = p; atNs = System.nanoTime() }
    fun takeFresh(): Offset? {
        val p = pos ?: return null
        val fresh = System.nanoTime() - atNs < 600_000_000L
        pos = null
        return if (fresh) p else null
    }
}

/** 电脑上鼠标移到可点击控件上变成手型光标 */
internal fun Modifier.handCursor(): Modifier = if (Plat.isDesktop) pointerHoverIcon(PointerIcon.Hand) else this

/** 桌面端轻量细滚动条（仅在内容超出容器时出现，零布局挤压） */
@Composable internal fun ThinScrollbar(state: androidx.compose.foundation.lazy.LazyListState, modifier: Modifier = Modifier) {
    if (!Plat.isDesktop) return
    val info by remember { derivedStateOf { state.layoutInfo } }
    val total = info.totalItemsCount
    val visible = info.visibleItemsInfo.size
    if (total <= 0 || visible <= 0 || visible >= total) return
    val frac = (visible.toFloat() / total.toFloat()).coerceIn(0.08f, 1f)
    val start = (state.firstVisibleItemIndex.toFloat() / (total - visible).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val p = c
    Box(modifier.width(5.dp).drawBehind {
        val th = size.height * frac
        val ty = (size.height - th) * start
        drawRect(p.k.copy(alpha = 0.22f), Offset(0f, ty), Size(size.width, th))
    })
}

/** 桌面端轻量悬停提示气泡；[below] 为 true 时画在控件下方（用于顶部标题栏，避免超出窗口上沿） */
@Composable internal fun TipBox(text: String, modifier: Modifier = Modifier, below: Boolean = false, content: @Composable () -> Unit) {
    if (!Plat.isDesktop || text.isEmpty()) { Box(modifier) { content() }; return }
    val src = remember { MutableInteractionSource() }
    val hov by src.collectIsHoveredAsState()
    val p = c
    Box(modifier.hoverable(src), contentAlignment = Alignment.Center) {
        content()
        if (hov) {
            Box(Modifier.align(if (below) Alignment.BottomCenter else Alignment.TopCenter).graphicsLayer {
                translationY = if (below) size.height + 6.dp.toPx() else -size.height - 6.dp.toPx()
            }.background(p.k).padding(horizontal = 6.dp, vertical = 2.dp)) {
                T(trKnown(text), 10, p.tagFg, lines = 1)
            }
        }
    }
}

/** 电脑右键：和长按做同一件事。接在点击的后面，先吃掉这次按下，外层能右键的行就不会再弹一次 */
@Composable internal fun Modifier.rightClick(act: () -> Unit): Modifier {
    val cur by rememberUpdatedState(act)
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onPlaced { coords = it }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                if (e.type != PointerEventType.Press || !e.buttons.isSecondaryPressed || e.changes.any { it.isConsumed }) continue
                e.changes.firstOrNull()?.let { ch ->
                    coords?.takeIf { it.isAttached }?.let { c -> ContextMenuAnchor.record(c.localToRoot(ch.position)) }
                }
                e.changes.forEach { it.consume() }
                cur()
            }
        }
    }
}

/** 自己处理手势、没走 [press] 的按钮用的悬停效果，样子和 [Hov.DIM] 一样 */
@Composable internal fun Modifier.hoverDim(): Modifier {
    if (!Plat.isDesktop || AnimStyle.off || !MotionEffects.hoverTint) return this
    val src = remember { MutableInteractionSource() }
    val on by src.collectIsHoveredAsState()
    val a = animateFloatAsState(if (on) .8f else 1f, Motion.quick(), label = "hoverDim")
    return hoverable(src).graphicsLayer { alpha = a.value }
}

/**
 * 所有能点的东西都走这里：按下变淡、松手弹回；[onLong] 是长按，电脑上右键等于长按；
 * [hover] 是电脑上鼠标移上去的样子，跟着 设置 → 动效 里的「悬停底色高亮」开关走
 */
@Composable fun Modifier.press(
    scale: Float = 1f,
    haptic: Boolean = false,
    onLong: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    /**
     * 按下变淡时逐笔乘透明度，不开离屏缓冲。离屏缓冲按控件原大小裁剪，套在放大层里面时放大出去的部分会被切掉
     * （歌词行：点一句跳过去，那句一边放大一边松手回弹，右边会少一截）。只适合里面没有叠在一起的内容
     */
    modulateAlpha: Boolean = false,
    hover: Hov = Hov.DIM,
    onClick: () -> Unit,
): Modifier {
    if (LocalStill.current != null) return this // 样式预览里的按钮只是画出来看的
    val src = interactionSource ?: remember { MutableInteractionSource() }
    val h = LocalHapticFeedback.current
    val trackOrigin = MotionEffects.originActive
    val tapRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val long: (() -> Unit)? = onLong?.let { { if (trackOrigin) OriginBus.recordTap(tapRef[0]); h.performHapticFeedback(HapticFeedbackType.LongPress); it() } }
    val clickMod = combinedClickable(src, null, onLongClick = long) {
        if (trackOrigin) OriginBus.recordTap(tapRef[0])
        if (haptic) h.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
    }.handCursor().then(if (long != null && Plat.isDesktop) Modifier.rightClick(long) else Modifier)
    val placedMod = if (trackOrigin) Modifier.onPlaced { tapRef[0] = it } else Modifier
    if (AnimStyle.off) return this.then(placedMod).then(clickMod)
    val effScale = if (scale != 1f) scale else MotionEffects.pressScale
    var prog by remember(src) { mutableStateOf<androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>?>(null) }
    // 悬停和按下一样，第一次碰到才分配动画，列表里没碰过的行不花开销
    val hoverOn = Plat.isDesktop && hover != Hov.OFF && MotionEffects.hoverTint
    var hov by remember(src) { mutableStateOf<androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>?>(null) }
    if (hoverOn) LaunchedEffect(src) {
        var job: kotlinx.coroutines.Job? = null
        src.interactions.collect { ev ->
            val enter = ev is HoverInteraction.Enter
            if (!enter && ev !is HoverInteraction.Exit) return@collect
            val a = hov ?: androidx.compose.animation.core.Animatable(0f).also { hov = it }
            job?.cancel()
            job = launch { a.animateTo(if (enter) 1f else 0f, if (enter) Motion.quick() else Motion.standard()) }
        }
    }
    LaunchedEffect(src) {
        var animJob: kotlinx.coroutines.Job? = null
        src.interactions.collect { ev ->
            when (ev) {
                is androidx.compose.foundation.interaction.PressInteraction.Press -> {
                    val p = prog ?: androidx.compose.animation.core.Animatable(0f).also { prog = it }
                    animJob?.cancel()
                    animJob = launch { p.animateTo(1f, tween(45, easing = AnimStyle.activeEasing)) }
                }
                is androidx.compose.foundation.interaction.PressInteraction.Release,
                is androidx.compose.foundation.interaction.PressInteraction.Cancel -> {
                    val p = prog ?: return@collect
                    animJob?.cancel()
                    animJob = launch {
                        val spec: androidx.compose.animation.core.AnimationSpec<Float> = if (effScale < 0.999f && AnimStyle.pluginProfile == null && AnimStyle.style == 0)
                            spring(AnimStyle.springDamping, Anim.stiff(AnimStyle.springStiffness))
                        else tween(Motion.standardMs, easing = AnimStyle.activeEasing)
                        p.animateTo(0f, spec)
                    }
                }
            }
        }
    }
    val dim = hov?.takeIf { hoverOn && hover == Hov.DIM }
    val tint = hov?.takeIf { hoverOn && hover != Hov.DIM }
    val ink = c.k
    return this.then(placedMod).then(if (prog != null || dim != null) Modifier.graphicsLayer {
        val v = prog?.value ?: 0f
        val hv = dim?.value ?: 0f
        if (v > 0.001f || hv > 0.001f) {
            // 大块的（整张卡片、整条播放条）只淡一点点，不然像被禁用了
            val most = if (size.minDimension > 96.dp.toPx()) .08f else .2f
            alpha = 1f - maxOf(0.28f * v, most * hv)
            if (modulateAlpha) compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            if (effScale < 0.999f && v > 0.001f) {
                val sc = 1f - (1f - effScale) * v
                scaleX = sc; scaleY = sc
            }
        }
    } else Modifier).then(if (tint != null) Modifier.drawBehind {
        val ext = if (hover == Hov.ROW) 10.dp.toPx() else 0f
        if (tint.value > 0.01f) drawRect(ink.copy(alpha = .05f * tint.value), Offset(-ext, 0f), Size(size.width + ext * 2, size.height))
    } else Modifier).then(clickMod)
}

// ---------------- 图标：直接用原型的 SVG 路径 ----------------
object NIcons {
    const val chevronDown = "s2.6|M5 9l7 7 7-7"
    const val chevronRight = "s|M9 5l7 7-7 7"
    const val back = "s|M15 5l-7 7 7 7"
    const val search = "s|M4 10a6 6 0 1 0 12 0a6 6 0 1 0 -12 0M15 15l6 6"
    const val pause = "s3|M8 4v16M16 4v16"
    const val play = "f|M7 4l13 8-13 8z"
    const val heart = "f|M12 20l-7.5-7.3A4.8 4.8 0 0 1 12 6.2a4.8 4.8 0 0 1 7.5 6.5z"
    const val heartLine = "s|M12 20l-7.5-7.3A4.8 4.8 0 0 1 12 6.2a4.8 4.8 0 0 1 7.5 6.5z"
    const val folder = "s|M3 6h7l2 2h9v11H3z"
    const val locate = "s|M12 2v4M12 18v4M2 12h4M18 12h4M7 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0"
    const val lock = "s|M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3"
    const val moon = "s|M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"
    const val clock = "s|M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0M12 8v4l3 2"
    const val clockSmall = "s|M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 7v5l3 2"
    const val prev = "s|M6 5v14M19 5l-10 7 10 7z"
    const val next = "s|M18 5v14M5 5l10 7-10 7z"
    // 沉浸式播放页用的实心版
    const val prevFill = "f|M5 5h2.6v14H5zM19.5 5v14L8.6 12z"
    const val nextFill = "f|M16.4 5H19v14h-2.6zM4.5 5v14l10.9-7z"
    const val pauseFill = "f|M6.5 4.5h3.8v15H6.5zM13.7 4.5h3.8v15h-3.8z"
    // 播放模式四个图标一套画法：方头线条、同样的箭头和留边
    const val modeSeq = "s|M4 11V9a3 3 0 0 1 3-3h13M17 3l3 3-3 3M20 13v2a3 3 0 0 1-3 3H4M7 21l-3-3 3-3"
    const val modeOne = "s|M4 11V9a3 3 0 0 1 3-3h13M17 3l3 3-3 3M20 13v2a3 3 0 0 1-3 3H4M7 21l-3-3 3-3M11.5 10l1-.5V15"
    const val modeShuffle = "s|M4 7h3l10 10h3M4 17h3l3-3M14 10l3-3h3M17 4l3 3-3 3M17 14l3 3-3 3"
    const val modeHeart = "s|M12 19.5l-7-6.8A4.4 4.4 0 0 1 12 6.8a4.4 4.4 0 0 1 7 5.9zM7.5 12.5h2.2l1.4-2.4 1.9 4.4 1.3-2H16.5"
    const val home = "s|M4 11l8-7 8 7v9h-5v-6H9v6H4z"
    const val library = "s|M5 4v16M10 4v16M15 5l4 15"
    const val queue = "s|M4 6h16M4 12h16M4 18h16"
    const val pinTop = "s|M12 19V5M6 11l6-6 6 6"
    const val close = "x|M3 3l18 18M21 3L3 21"
    const val download = "s|M12 4v11M7 10l5 5 5-5M5 20h14"
    const val cloud = "s|M7 18h11a4 4 0 0 0 0-8 6 6 0 0 0-11.5 1.5A3.3 3.3 0 0 0 7 18z"
    const val chart = "s|M5 20V11M12 20V4M19 20v-8"
    const val disc = "s|M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M10 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"
    const val user = "s|M8 8a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M4 21c0-4 4-6 8-6s8 2 8 6"
    // 登录：箭头进门
    const val plus = "s|M12 5v14M5 12h14"
    const val send = "f|M3 11l18-8-6 18-3-7z"
    // 设置：八齿齿轮外圈 + 中间圆孔。以前是圆心加八条短线，像亮度 / 深浅色的小太阳，测试者找不到设置
    const val gear = "s|M10.3 5.3L10.5 2.8H13.5L13.7 5.3L15.6 6.1L17.5 4.5L19.5 6.5L17.9 8.4L18.7 10.3L21.2 10.5V13.5L18.7 13.7L17.9 15.6L19.5 17.5" +
        "L17.5 19.5L15.6 17.9L13.7 18.7L13.5 21.2H10.5L10.3 18.7L8.4 17.9L6.5 19.5L4.5 17.5L6.1 15.6L5.3 13.7L2.8 13.5V10.5L5.3 10.3L6.1 8.4L4.5 6.5L6.5 4.5L8.4 6.1z" +
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"
    const val up = "s|M5 15l7-7 7 7"
    const val down = "s|M5 9l7 7 7-7"
    const val image = "s|M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15 9.5a1 1 0 1 0 0.01 0"
    const val shift = "s|M12 4v16M6 8l-3 4 3 4M18 8l3 4-3 4"
    /** 清空待播：三行列表，后两行短一截，右下一个叉 */
    const val queueClear = "s|M4 6h16M4 12h9M4 18h7M15 14l5 5M20 14l-5 5"
    const val trash = "s|M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"
    const val comment = "s|M4 5h16v11H10l-5 4v-4H4z"
    const val more = "f|M4 10.5h3.5v3.5H4zM10.25 10.5h3.5v3.5h-3.5zM16.5 10.5H20v3.5h-3.5z"
    const val radio = "s|M4 9h16v11H4zM8 5l8 4M8 14.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0 -3 0M14 13h3M14 16h3"
    const val code = "s|M8 7l-5 5 5 5M16 7l5 5-5 5"
    const val phone = "s|M7 3h10v18H7zM11 18h2"
    const val globe = "s|M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M3 12h18M12 3c2.5 2.5 4 5.6 4 9s-1.5 6.5-4 9c-2.5-2.5-4-5.6-4-9s1.5-6.5 4-9"
    const val github = "s|M9 19c-4 1.2-4-2-6-2.5M15 21v-3.5c0-1 .1-1.5-.5-2 2.5-.3 5-1.2 5-5.5 0-1.2-.4-2.2-1.2-3 .1-.3.5-1.5-.1-3 0 0-1-.3-3.2 1.2" +
        "a11 11 0 0 0-6 0C6.8 3.7 5.8 4 5.8 4c-.6 1.5-.2 2.7-.1 3-.8.8-1.2 1.8-1.2 3 0 4.3 2.5 5.2 5 5.5-.4.4-.5 1-.5 2V21"
    const val doc = "s|M6 3h9l4 4v14H6zM15 3v4h4M9 12h6M9 16h6"
    const val bird = "s|M3 20l5.5-5C7 8.5 10.5 4 15 4c2.6 0 4.4 1.7 4.5 4l3 1.5-3 1.2C19.3 16 15 20 9.5 20H3zM9 14.5c3 .8 5.5-.5 6.5-3.5M16 8v.01"
    const val shield = "s|M12 3l7 3v5c0 4.6-3 8.5-7 10-4-1.5-7-5.4-7-10V6l7-3z"
    const val mic = "s|M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1 -6 0zM5 11a7 7 0 0 0 14 0M12 18v3"
    // 设置首页分类入口：同一套 2px 方头线条
    const val palette = "s|M12 3a9 9 0 1 0 0 18c1.1 0 2-.9 2-2 0-.5-.2-1-.5-1.3-.3-.4-.5-.8-.5-1.2 0-1.1.9-2 2-2h2a4 4 0 0 0 4-4c0-4.1-4-7.5-9-7.5z" +
        "M7.5 11.5h.01M9.5 7.5h.01M14.5 7.5h.01"
    const val layout = "s|M4 4h16v16H4zM4 9h16M10 9v11"
    const val lyric = "s|M3 6h11M3 11h9M3 16h6M19 5v12M19 5l2.5 1.5M15 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"
    const val headphones = "s|M4 17v-4a8 8 0 0 1 16 0v4M4 14h3v6H4zM17 14h3v6h-3z"
    const val drive = "s|M3 13l3-8h12l3 8v6H3zM3 13h18M16 16h2"
    const val puzzle = "s|M3 8h5a2.5 2.5 0 1 1 5 0h5v5a2.5 2.5 0 1 1 0 5v3H3z"
    const val sliders = "s|M4 7h10M18 7h2M4 17h2M10 17h10M14 5h4v4h-4zM6 15h4v4H6z"
    const val monitor = "s|M3 4h18v12H3zM8 20h8M12 16v4"
    const val database = "s|M4 6c0-1.7 3.6-3 8-3s8 1.3 8 3-3.6 3-8 3-8-1.3-8-3zM4 6v12c0 1.7 3.6 3 8 3s8-1.3 8-3V6M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3"
    const val chip = "s|M7 7h10v10H7zM10 10h4v4h-4zM10 3v4M14 3v4M10 17v4M14 17v4M3 10h4M3 14h4M17 10h4M17 14h4"
    // 编辑：铅笔
    const val edit = "s|M4 20h4L19.5 8.5l-4-4L4 16zM13.5 6.5l4 4"
    // 本地音乐：手机 / 硬盘里放着一个音符
    const val localPhone = "s|M7 2.5h10v19H7zM10.5 18.5h3M13 7v5.6M13 7l2.5 1.2M13 12.6a1.6 1.6 0 1 1 -3.2 0a1.6 1.6 0 1 1 3.2 0"
    const val localDisk = "s|M3 13.5l3-8.5h12l3 8.5V19H3zM3 13.5h18M16 16.3h2M12 5.8v4.4M12 5.8l2.2 1M12 10.2a1.4 1.4 0 1 1 -2.8 0a1.4 1.4 0 1 1 2.8 0"
    // 尝鲜功能：烧瓶
    const val flask = "s|M8 3h8M10 3v6L4.5 18.5V21h15v-2.5L14 9V3M7.5 15h9"
    const val check = "s|M4 12.5l5.5 5.5L20 7"
    const val info = "s|M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 11v6M12 7v1"
}
private val iconCache = HashMap<String, ImageVector>()
/** 图标路径解析失败（皮肤 / 插件给了坏数据）时退回默认图标，不让界面崩掉 */
private fun vector(spec: String): ImageVector = iconCache.getOrPut(spec) { runCatching { parseVector(spec) }.getOrElse { parseVector(NIcons.disc) } }
private fun parseVector(spec: String): ImageVector {
    val (kind, d) = spec.split('|', limit = 2).let { if (it.size == 2) it else throw IllegalArgumentException("bad icon") }
    val b = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    val nodes = PathParser().parsePathString(d).toNodes()
    if (kind == "f") b.addPath(nodes, fill = SolidColor(Color.Black))
    else b.addPath(nodes, stroke = SolidColor(Color.Black),
        strokeLineWidth = when (kind) { "s2.6" -> 2.6f; "s3" -> 3f; "x" -> 3f; else -> 2f },
        strokeLineCap = if (kind == "r") StrokeCap.Round else StrokeCap.Square,
        strokeLineJoin = if (kind == "r") StrokeJoin.Round else StrokeJoin.Miter)
    return b.build()
}
@Composable fun NIcon(spec: String, size: Dp = 24.dp, color: Color = c.k) =
    Image(rememberVectorPainter(vector(spec)), null, Modifier.size(size), colorFilter = remember(color) { ColorFilter.tint(color) })

// ---------------- 组件 ----------------
@Composable fun Tag(text: String) =
    Box(Modifier.background(c.tagBg).padding(horizontal = 7.dp, vertical = 1.dp)) { T(text, 11, c.tagFg, 700, ls = .04f, lh = 1.6f) }

@Composable fun TagRow(text: String, lineEnd: Dp = 0.dp, trailing: (@Composable () -> Unit)? = null) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tag(text); Box(Modifier.weight(1f).padding(start = 10.dp, end = lineEnd).height(1.dp).background(if (Look.flat) Color.Transparent else c.l3)); trailing?.invoke()
    }

@Composable fun SquareBtn(icon: String, size: Dp = 44.dp, iconSize: Dp = 18.dp, filled: Boolean = false, scrubDir: Int = 0, onClick: () -> Unit) {
    val sb = rememberSkinButton(if (filled) "btn.play" else "btn.icon", if (filled) "primary" else "icon", defaultBg = if (filled) c.p else Color.Transparent,
        defaultFg = if (filled) Color.White else c.k, defaultBorder = if (filled) null else SkinStore.active()?.defaultBorder)
    val hasSkin = SkinStore.active() != null
    Box((if (scrubDir != 0) Modifier.holdScrub(scrubDir, haptic = true, scale = .96f, onClick = onClick) else Modifier.press(.96f, true, onClick = onClick)).size(size)
        .then(if (hasSkin) sb.modifier else Modifier.background(if (filled) c.p else Color.Transparent).then(if (filled) Modifier else Modifier.nbf(1.dp, c.k))),
        contentAlignment = Alignment.Center) { NIcon(sb.iconSpec ?: icon, sb.iconSizeDp?.dp ?: iconSize, sb.fg) }
}

@Composable fun PrimaryBar(label: String, icon: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // 宽屏按钮行里：和「随机播放」一样大的方块按钮
    val compact = LocalCompactAction.current
    val txt = tr(label)
    val sb = rememberSkinButton("btn.primary", "primary", defaultBg = c.p, defaultFg = Color.White)
    val hasSkin = SkinStore.active() != null
    val fg = sb.fg; val ic = sb.iconSpec ?: icon
    // 带 › 的只是进下一页，不震；其它的马上执行，震一下
    Row(modifier.then(if (compact) Modifier.width(ACTION_W) else Modifier).press(.96f, icon != NIcons.chevronRight, onClick = onClick).height(48.dp)
        .then(if (hasSkin) sb.modifier else Modifier.background(c.p))
        .padding(horizontal = if (compact) 14.dp else if (Screen.narrow) 8.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start) {
        if (compact) { NIcon(ic, sb.iconSizeDp?.dp ?: 16.dp, fg); Spacer(Modifier.width(6.dp)); T(txt, 15, fg, 700) }
        else if (Screen.narrow) { Spacer(Modifier.weight(1f)); NIcon(ic, sb.iconSizeDp?.dp ?: 15.dp, fg); Spacer(Modifier.width(5.dp)); T(txt, 14, fg, 700, lines = 1); Spacer(Modifier.weight(1f)) }
        else { T(txt, 16, fg, 700, modifier = Modifier.weight(1f)); NIcon(ic, sb.iconSizeDp?.dp ?: 22.dp, fg) }
    }
}

/** 宽屏按钮行里主按钮和描边按钮统一的宽度 */
val ACTION_W = 124.dp
val LocalCompactAction = compositionLocalOf { false }

@Composable fun OutlineBtn(label: String, sz: Btn = Btn.L, color: Color = c.k, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val sb = rememberSkinButton("btn.outline", "outline", defaultBg = Color.Transparent, defaultFg = color, defaultBorder = SkinStore.active()?.defaultBorder)
    val hasSkin = SkinStore.active() != null
    Box(modifier.then(if (LocalCompactAction.current) Modifier.width(ACTION_W) else Modifier).press(.96f, true, onClick = onClick).height(sz.h)
        .then(if (hasSkin) sb.modifier else Modifier.nbf(1.dp, color))
        .padding(horizontal = sz.pad), contentAlignment = Alignment.Center) { T(tr(label), sz.font, sb.fg) }
}

/** 小号文字按钮：就是 S 档的 SmallBtn（细框方块，外面留出 44 的点击热区）；size 只为兼容旧调用保留，字号固定 12（以前也是这样） */
@Composable fun LinkBtn(text: String, @Suppress("UNUSED_PARAMETER") size: Int = Fs.META, color: Color = c.k, onClick: () -> Unit) = SmallBtn(text, color = color, onClick = onClick)

/** 带开关的一行：点哪里都能切换，开关自己那块照常（它先接住点击，不会切两次） */
@Composable fun Modifier.switchRow(on: Boolean, enabled: Boolean = true, hover: Hov = Hov.FILL, onChange: (Boolean) -> Unit): Modifier =
    if (enabled) press(haptic = true, hover = hover) { onChange(!on) } else this

@Composable fun NSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val curOn by rememberUpdatedState(on)
    val curChange by rememberUpdatedState(onChange)
    val haptic = LocalHapticFeedback.current
    val frac = animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "sw")
    val bg = androidx.compose.animation.animateColorAsState(if (on) c.p else Color.Transparent, Motion.quick(), label = "swb")
    val p = c
    val swShape = SkinStore.active()?.defaultShape?.toComposeShape()
    val tap = Modifier.pointerInput(Unit) { detectTapGestures { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); curChange(!curOn) } }
    Box(Modifier.size(52.dp, 44.dp).then(tap), contentAlignment = Alignment.Center) {
        Box(Modifier.size(44.dp, 24.dp).then(if (swShape != null) Modifier.clip(swShape) else Modifier).drawBehind { drawRect(bg.value) }.nbf(1.dp, p.k)) {
            Box(Modifier.graphicsLayer {
                translationX = (3f + 20f * frac.value).dp.toPx()
                translationY = 3.dp.toPx()
            }.size(16.dp).then(if (swShape != null) Modifier.clip(swShape) else Modifier).background(if (on) p.onP else p.k))
        }
    }
}

// 随播放页和本次飞行释放，不跨曲目保留。浮层复用同一个缩略图或已解码的大图。
internal class PlayerArtwork(val url: String) {
    var painter by mutableStateOf<Painter>(ColorPainter(Color.Transparent))
        private set
    val onState: (AsyncImagePainter.State) -> Unit = { state -> state.painter?.let { painter = it } }
}

internal val LocalPlayerArtwork = compositionLocalOf<PlayerArtwork?> { null }

@Composable fun Cover(
    url: String?, size: Dp, title: String = "", border: Boolean = true, decodeSize: Dp = size,
    modifier: Modifier = Modifier, useThumbnail: Boolean = false, clipByParent: Boolean = false, painter: Painter? = null,
) {
    val sk = SkinStore.active()
    val shape = if (clipByParent) null else sk?.coverShape ?: sk?.defaultShape
    val coverMod = if (sk != null) Modifier.skinSurface(null, if (border) sk.coverBorder ?: sk.defaultBorder else null, shape, c, fallbackBg = c.ph)
        else Modifier.background(c.ph).then(if (border) Modifier.nb(1.dp, c.k) else Modifier)
    Box(modifier.size(size).then(coverMod), contentAlignment = Alignment.Center) {
        val blank = if (url == null) LocalStill.current?.art else null
        if (blank != null) Image(blank, null, Modifier.matchParentSize())
        else if (url == null) T(title.take(1).uppercase().ifEmpty { "♪" }, size.value * .42f, c.s, 800)
        else if (painter != null) Image(painter, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        else {
            val req = rememberCoverRequest(url, decodeSize, useThumbnail)
            val artwork = if (useThumbnail) LocalPlayerArtwork.current?.takeIf { it.url == url } else null
            AsyncImage(req, null, Modifier.matchParentSize(), onState = artwork?.onState, contentScale = ContentScale.Crop)
        }
    }
}

/**
 * 歌手小头像（选择歌手弹窗等）：外框和封面一样跟随皮肤；底下垫一个人形占位图标，
 * 头像还在加载、插件没给头像、或者加载失败时都显示它。地址从 [ArtistPics] 取，有缓存
 */
@Composable fun ArtistAvatar(id: String, size: Dp, modifier: Modifier = Modifier) {
    val known = remember(id) { ArtistPics.peek(id) }
    val url by produceState(known, id) { if (value == null) value = ArtistPics.get(id) }
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1).let { if (it <= 160) 160 else 256 }
    val ctx = coil3.compose.LocalPlatformContext.current
    val sk = SkinStore.active()
    val frame = if (sk != null) Modifier.skinSurface(null, sk.coverBorder ?: sk.defaultBorder, sk.coverShape ?: sk.defaultShape, c, fallbackBg = c.ph)
        else Modifier.background(c.ph).nb(1.dp, c.k)
    Box(modifier.size(size).then(frame), contentAlignment = Alignment.Center) {
        NIcon(NIcons.user, size * .56f, c.s)
        val u = url
        if (!u.isNullOrEmpty()) {
            val req = remember(u, px) { coil3.request.ImageRequest.Builder(ctx).data(img(u, px)).size(px).build() }
            AsyncImage(req, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** 填满宽度的 1:1 方形封面（替代网格卡片中的 BoxWithConstraints，零 SubcomposeLayout 开销） */
@Composable fun CoverFill(url: String?, title: String = "", border: Boolean = true, decodeSize: Dp = 256.dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().aspectRatio(1f).background(c.ph).then(if (border) Modifier.nb(1.dp, c.k) else Modifier), contentAlignment = Alignment.Center) {
        if (url == null) T(title.take(1).uppercase().ifEmpty { "♪" }, 32f, c.s, 800)
        else {
            val req = rememberCoverRequest(url, decodeSize, useThumbnail = false)
            AsyncImage(req, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable fun IconCover(icon: String, size: Dp, filled: Boolean = false, iconSize: Dp = if (size > 80.dp) 44.dp else 24.dp) =
    Box(Modifier.size(size).background(if (filled) c.p else Color.Transparent).nbf(1.dp, c.k), contentAlignment = Alignment.Center) { NIcon(icon, iconSize, if (filled) Color.White else c.k) }

/** 曲目行（高 64）：外层列表负责左右 18 的边距 */
/** 曲目行的小标：这首歌要会员 / 付费才能放整首；放在歌名后、歌手前还是行尾看 [UiPref.vipPos] */
@Composable fun VipTag(modifier: Modifier = Modifier) = Box(modifier.border(1.dp, c.p).padding(horizontal = 4.dp, vertical = 1.dp)) { T("VIP", 9, c.p, 800, mono = true, ls = .04f) }

/** 来源小标签：开着不止一个音源时，在歌手前面标出这首歌来自哪里 */
@Composable fun SourceTag(t: Track) {
    if (Plugins.enabledSourceCount < 2) return
    val name = when { t.id.startsWith("dav:") -> "WebDAV"; t.local -> tr("本地"); else -> Plugins.sourceName(t.id) ?: return }
    Box(Modifier.padding(end = 6.dp).border(1.dp, c.l2).padding(horizontal = 4.dp)) { T(name, 9, c.s, 700, lh = 1.4f) }
}

fun two(n: Int) = n.toString().padStart(2, '0')
fun fmt(ms: Long): String { val t = (ms / 1000).coerceAtLeast(0); val h = t / 3600
return if (h > 0) "$h:${two((t % 3600 / 60).toInt())}:${two((t % 60).toInt())}" else "${two((t / 60).toInt())}:${two((t % 60).toInt())}" }
/** 曲库歌单行的副信息：自建的「72 首 · 创建者」，收藏的「歌单 · 72 首 · 创建者」；插件没给创建者时，自建歌单用账号昵称 */
fun playlistMeta(pl: Playlist, owner: String? = null) =
    listOf(if (pl.mine) "" else "歌单", "${two(pl.count)} 首", pl.creator.ifEmpty { if (pl.mine) owner.orEmpty() else "" }).filter { it.isNotEmpty() }.joinToString(" · ")
fun listMeta(l: List<Track>) = "${two(l.size)} 首 · ${fmt(l.sumOf { it.durationMs })}"

@Composable fun Avatar(size: Dp, font: Int) {
    val p by Store.profile.collectAsState()
    Box(Modifier.size(size).background(c.p).nb(1.dp, c.k), contentAlignment = Alignment.Center) {
        // 「猫」字垫在底下：头像还没加载出来或加载失败时显示它，不留一块空色块
        T(NEKO_GLYPH, font, Color.White, 900)
        val av = p?.avatar
        if (!av.isNullOrBlank()) Plat.impl.AnimatedImage(av, Modifier.matchParentSize())
    }
}

@Suppress("unused") private fun Float.r() = roundToInt()

@Composable fun ActionRow(content: @Composable RowScope.() -> Unit) {
    if (Screen.wide) Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        CompositionLocalProvider(LocalCompactAction provides true) { Row(Modifier.width(IntrinsicSize.Max), content = content) }
    }
    else Row(Modifier.fillMaxWidth(), content = content)
}

@Composable fun BadgeCover(url: String?, size: Dp, icon: String, filledFallback: Boolean, modifier: Modifier = Modifier) {
    if (url == null) { Box(modifier) { IconCover(icon, size, filledFallback, if (size > 80.dp) 44.dp else 24.dp) }; return }
    val badge = (size.value * .3f).coerceIn(18f, 40f).dp
    Box(modifier.size(size)) {
        Cover(url, size)
        Box(Modifier.align(Alignment.BottomEnd).size(badge).background(c.p).nb(1.dp, c.k), contentAlignment = Alignment.Center) {
            NIcon(icon, badge * .62f, Color.White)
        }
    }
}

/** 曲库里的歌单封面：右下角放创建者的小圆头像（和「我喜欢」的爱心角标同一个位置）；没有头像时只画封面 */
@Composable fun PlaylistCover(url: String?, size: Dp, title: String, avatar: String?, modifier: Modifier = Modifier) {
    Box(modifier.size(size)) {
        Cover(url, size, title)
        if (!avatar.isNullOrBlank()) {
            val badge = (size.value * .34f).coerceIn(18f, 40f).dp
            val px = with(LocalDensity.current) { badge.roundToPx() }.coerceAtLeast(1).let { if (it <= 96) 96 else 160 }
            val ctx = coil3.compose.LocalPlatformContext.current
            val req = remember(avatar, px) { coil3.request.ImageRequest.Builder(ctx).data(img(avatar, px)).size(px).build() }
            Box(Modifier.align(Alignment.BottomEnd).padding(3.dp).size(badge).clip(CircleShape).background(c.ph).border(1.dp, c.page, CircleShape)) {
                AsyncImage(req, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

/** 「本地音乐」的封面：主题色底上画手机（电脑上是硬盘）和音符，跟着主题色和深浅色走 */
@Composable fun LocalMusicCover(size: Dp, modifier: Modifier = Modifier) =
    Box(modifier) { IconCover(if (Plat.isDesktop) NIcons.localDisk else NIcons.localPhone, size, filled = true, iconSize = if (size > 80.dp) 52.dp else 28.dp) }

/** 「我喜欢」：歌单封面 + 爱心角标 */
@Composable fun LikedCover(url: String?, size: Dp, modifier: Modifier = Modifier) = BadgeCover(url, size, NIcons.heart, true, modifier)

/** 「最近播放」：最后播放那首的封面 + 时钟角标 */
@Composable fun RecentCover(url: String?, size: Dp, modifier: Modifier = Modifier) = BadgeCover(url, size, NIcons.clock, false, modifier)

private const val NEKO_GLYPH = "猫"
