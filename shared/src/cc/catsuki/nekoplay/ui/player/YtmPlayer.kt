package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ======================= YT Music 样式播放页（手机竖屏；宽屏版面在 WideStyles.kt，用同一套零件） =======================
// 播放页盖住整屏（NEKOPLAY 顶栏收起），顶栏：收起 / 「歌曲 | 歌词」胶囊 / 播放设备 / 更多；大圆角方形封面；歌名 › 和歌手；
// 一行能横滑的胶囊按钮；细进度条和时间；随机 / 上一首 / 白色圆形播放键 / 下一首 / 循环；
// 底部抓手往上拉分两段：先半开（封面铺到顶部当背景、歌名压在封面底部，下面露出播放队列），
// 再往上拉队列顶到最上面，顶上换成一条迷你播放条（封面缩成小图飞进去）；
// 歌词页：顶部迷你播放条 + 大字歌词，底部「翻译」悬浮按钮（零件在 YtmParts.kt）。

/** 播放队列拉到哪一段：0 收起、1 半开、2 顶到最上。拉开时播放页外层不再响应下拉收起，队列往下滚不会把整个播放页拖走 */
internal object YtmPanel {
    var level by mutableIntStateOf(0)
    var open: Boolean
        get() = level > 0
        set(v) { level = if (v) maxOf(level, 1) else 0 }
    /** YT Music / Spotify 样式的播放页盖住整屏：打开时收起应用顶栏（NEKOPLAY 那条） */
    fun hidesTop() = PlayerLayout.ytm || PlayerLayout.spotify
}

/** 背景：封面主色压暗、饱和度降一些，接近 YT Music 的深灰底 */
internal fun ytmBg(argb: Int): Color = Monet.coverGray(argb)

// 各块高度（dp）
internal const val YTM_TOP = 56f
internal const val YTM_INFO = 74f
internal const val YTM_CHIPS = 60f
internal const val YTM_PROG = 40f
internal const val YTM_CTRL = 96f
internal const val YTM_HANDLE = 64f
internal const val YTM_GRIP = 24f
internal const val YTM_MINI = 72f
internal const val YTM_QUEUE_MIN = 220f

/** 收起 / 半开 / 顶到最上三种状态下各块的位置（px）；拉开进度 q（0..2）在它们之间插值。top 是状态栏高度 */
internal class YtmGeo(w: Float, h: Float, dp: Float, navB: Float, val top: Float = 0f) {
    /** 收起时封面下面整块（歌名到抓手）的高度 */
    val bottomH = (YTM_INFO + YTM_CHIPS + YTM_PROG + YTM_CTRL + YTM_HANDLE) * dp + navB
    private val area = h - top - YTM_TOP * dp - bottomH
    /** 收起时的封面边长：左右各留 24dp，上下不超过可用高度 */
    val small = minOf(w - 48 * dp, area - 24 * dp).coerceAtLeast(120 * dp)
    /** 半开时的封面边长：铺满宽度，下面至少给队列留 QUEUE_MIN */
    val big = minOf(w, h - (YTM_PROG + YTM_CTRL + YTM_GRIP + YTM_QUEUE_MIN) * dp).coerceAtLeast(small)
    val x0 = (w - small) / 2
    val y0 = top + YTM_TOP * dp + ((area - small) / 2).coerceAtLeast(0f)
    val x1 = (w - big) / 2
    val info0 = h - bottomH
    val info1 = big - YTM_INFO * dp
    val prog0 = info0 + (YTM_INFO + YTM_CHIPS) * dp
    val prog1 = big + 4 * dp
    val queueTop = prog1 + (YTM_PROG + YTM_CTRL + YTM_GRIP) * dp
    /** 顶到最上时队列从迷你播放条和抓手下面开始 */
    val fullTop = top + (YTM_MINI + YTM_GRIP) * dp
    /** 从收起拉到半开，歌名那块走过的距离 */
    val range = (info0 - info1).coerceAtLeast(1f)
    /** 从半开拉到顶，队列走过的距离 */
    val range2 = (queueTop - fullTop).coerceAtLeast(1f)
    /** 拉开进度和手指走过的距离互换：拖动时按它换算 */
    fun px(q: Float) = if (q <= 1f) q * range else range + (q - 1f) * range2
    fun q(px: Float) = (if (px <= range) px / range else 1f + (px - range) / range2).coerceIn(0f, 2f)
    /** 队列顶边位置 */
    fun queueY(q: Float, h: Float) = if (q <= 1f) lerpF(h, queueTop, q) else lerpF(queueTop, fullTop, q - 1f)
}

internal fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

/** 松手停在哪一段：甩得快按方向进一段 / 退一段，否则停到最近的一段 */
internal fun ytmTarget(q: Float, vy: Float): Int = when {
    vy < -PlayerSheet.FLING -> kotlin.math.ceil(q - .02f).toInt()
    vy > PlayerSheet.FLING -> kotlin.math.floor(q + .02f).toInt()
    else -> kotlin.math.round(q).toInt()
}.coerceIn(0, 2)

/**
 * 竖直拖动：收起状态往下拖 = 收起播放页（交给外层），往上拖 = 跟手拉开队列；拉开状态往下拖收回队列。
 * 松手按速度和进度决定停在哪一段。
 */
internal fun Modifier.ytmDrag(
    enabled: Boolean, rd: RootDrag, q: Animatable<Float, AnimationVector1D>, g: YtmGeo, scope: CoroutineScope,
    onPull: (Float) -> Unit, onRelease: (Float) -> Unit, settle: (Int) -> Unit,
): Modifier = if (!enabled) this else then(rd.modifier).pointerInput(g) {
    val vt = VelocityTracker()
    var net = 0f; var startQ = 0f; var pulling = false
    detectVerticalDragGestures(
        onDragStart = { vt.resetTracking(); rd.reset(); net = 0f; startQ = q.value; pulling = false },
        onDragEnd = { val vy = vt.calculateVelocity().y; if (pulling) onRelease(vy) else settle(ytmTarget(q.value, vy)) },
        onDragCancel = { if (pulling) onRelease(0f) else settle(ytmTarget(q.value, 0f)) },
    ) { ch, dy ->
        ch.consume()
        val d = rd.delta(ch.position, dy); net += d
        vt.addPosition(ch.uptimeMillis, Offset(0f, rd.rootY(ch.position)))
        if (pulling || (startQ < .01f && net > 0f && q.value < .01f)) { pulling = true; onPull(d) }
        else scope.launch { q.snapTo(g.q(g.px(startQ) - net)) }
    }
}

/** 队列里往下拉：按住标题，或者列表停在最上面时接着往下拉，抽屉跟着手指收回去；松手停在哪一段和拖抓手一样（[ytmTarget]） */
private class YtmQueuePull(
    private val q: Animatable<Float, AnimationVector1D>, private val g: YtmGeo, private val scope: CoroutineScope, private val settle: (Int) -> Unit,
) : PullTrack() {
    private var from = 0f
    override var pulled = 0f; private set
    override fun begin(): Boolean { from = g.px(q.value); pulled = 0f; return true }
    override fun move(dy: Float) {
        pulled = (pulled + dy).coerceIn(0f, from)
        val to = g.q(from - pulled)
        scope.launch { q.snapTo(to) }
    }
    override fun release(vy: Float, up: Float, expandPx: Float) { if (pulled > 0f) settle(ytmTarget(g.q(from - pulled), vy)) }
}

@Composable fun YtmPlayerBody(
    t: Track, st: PlayState, showTr: Boolean, lt: () -> Float,
    onPull: (Float) -> Unit, onRelease: (Float) -> Unit, toggleTr: () -> Unit,
) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val still = LocalStill.current != null // 样式预览：一直收着，也不去动真播放页的队列
    val q = remember { Animatable(if (still) 0f else YtmPanel.level.toFloat()) }
    if (!still) DisposableEffect(Unit) { onDispose { YtmPanel.level = 0 } }
    val settle: (Int) -> Unit = { lv -> YtmPanel.level = lv; scope.launch { q.animateTo(lv.toFloat(), Motion.hero()) } }
    // 返回键、Esc、快捷键只改 level，抽屉在这里跟过去；手势走 settle，目标已经对上就不再动
    if (!still) LaunchedEffect(q) {
        snapshotFlow { YtmPanel.level }.collectLatest { lv -> if (q.targetValue != lv.toFloat()) q.animateTo(lv.toFloat(), Motion.hero()) }
    }
    CompositionLocalProvider(LocalPal provides ytmPal(c)) {
        val p = c
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().drawBehind { drawRect(ytmGradient(p.page)) }) {
            val d = LocalDensity.current
            val dp = d.density
            val navB = if (still) 0f else WindowInsets.navigationBars.getBottom(d).toFloat()
            // 应用顶栏收起后播放页顶到状态栏底下，自己让开状态栏（矮屏外层已经让过）
            val statusT = if (Screen.short || still) 0f else WindowInsets.statusBars.getTop(d).toFloat()
            val topDp = with(d) { statusT.toDp() }
            val w = constraints.maxWidth.toFloat().coerceAtLeast(1f); val h = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val g = remember(w, h, navB, dp, statusT) { YtmGeo(w, h, dp, navB, statusT) }
            val coverMax = maxOf(g.small, g.big)
            val coverMaxDp = with(d) { coverMax.toDp() }
            val drag: Modifier.(RootDrag) -> Modifier = { rd -> ytmDrag(!nav.lyrics, rd, q, g, scope, onPull, onRelease, settle) }
            val chipsLive by remember { derivedStateOf { q.value < .4f } }
            val queueLive by remember { derivedStateOf { q.value > .001f } }
            val full by remember { derivedStateOf { q.value > 1.01f } }
            val barLive by remember { derivedStateOf { q.value < 1.98f } }
            val a: () -> Float = { q.value.coerceIn(0f, 1f) }
            val f: () -> Float = { (q.value - 1f).coerceIn(0f, 1f) }
            val lyA: () -> Float = { (1f - lt() / .6f).coerceIn(0f, 1f) }
            // 拉到顶时播放页主体（顶栏、歌名、按钮、进度、控制键）跟着淡出
            val mainAlpha: () -> Float = { lyA() * (1f - f() * 1.6f).coerceIn(0f, 1f) }
            val lift: () -> Float = { f() * g.range2 }

            // 等歌词页完全淡出再卸载，封面页不需要额外的迷你播放栏和翻译按钮。
            val lyricsVisible by remember { derivedStateOf { lt() > .3f } }
            if (nav.lyrics || lyricsVisible) Box(Modifier.fillMaxSize().zIndex(if (nav.lyrics) 5f else 0f).graphicsLayer { alpha = ((lt() - .3f) / .7f).coerceIn(0f, 1f) }
                .then(if (nav.lyrics) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)) {
                YtmLyricsPage(t, st, showTr, topDp, toggleTr)
            }
            // 平时吃掉落在空白处的点击，免得点到下面透明的歌词
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })

            // 封面：始终按最大尺寸排版，收起 / 半开 / 顶到最上 / 歌词几种状态只在绘制层位移缩放；顶到最上和歌词页都缩成迷你条里的小图
            val coverRd = remember { RootDrag() }
            val cornerPx = { lerpF(lerpF(10 * dp, 0f, a()), 4 * dp, maxOf(lt(), f())) }
            Box(Modifier.zIndex(if (nav.lyrics || full) 6f else 0f).requiredSize(coverMaxDp).graphicsLayer {
                val av = a(); val m = maxOf(lt(), f())
                val s = lerpF(lerpF(g.small, g.big, av), 48 * dp, m)
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = lerpF(lerpF(g.x0, g.x1, av), 16 * dp, m)
                translationY = lerpF(lerpF(g.y0, 0f, av), statusT + 12 * dp, m)
                val sc = s / coverMax; scaleX = sc; scaleY = sc
                shape = RoundedCornerShape(cornerPx() / sc); clip = true
            }.heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true, coverStyle = HeroCoverStyle.Ytm, cornerPx = cornerPx)
                .drag(coverRd)
                .clickable(remember { MutableInteractionSource() }, null) {
                    when { nav.lyrics -> nav.lyrics = false; YtmPanel.open -> settle(0); else -> nav.lyrics = true }
                }
                .drawWithContent {
                    drawContent()
                    // 半开时封面上下压暗：上面衬顶栏图标，下面衬歌名、接到背景色
                    val k = a() * (1f - maxOf(lt(), f()))
                    if (k > .01f) drawRect(Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = .35f * k), .22f to Color.Transparent, .5f to Color.Transparent, 1f to p.page.copy(alpha = k),
                    ))
                }) {
                CompositionLocalProvider(LocalPal provides p.copy(k = Color.Transparent)) { CoverRevealSwitch(t.cover, coverMaxDp, t.title, revealKey = t.id) }
                MotionCover(t.id)
            }

            // 顶栏：半开时压在封面上，拉到顶时淡出
            val barRd = remember { RootDrag() }
            if (barLive) Box(Modifier.fillMaxWidth().height(YTM_TOP.dp).graphicsLayer { translationY = statusT; alpha = mainAlpha() }
                .drag(barRd).padding(horizontal = 6.dp)) {
                Box(Modifier.align(Alignment.CenterStart).size(44.dp).press { nav.playerBack() }, contentAlignment = Alignment.Center) {
                    NIcon(NIcons.chevronDown, 22.dp)
                }
                Box(Modifier.align(Alignment.Center)) { YtmSwitch(nav.lyrics) { nav.lyrics = it } }
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    DeviceBtn(44.dp)
                    Box(Modifier.size(44.dp).press(haptic = true) { playerMore(nav, t) }, contentAlignment = Alignment.Center) { NIcon(NIcons.more, 22.dp) }
                }
            }

            // 歌名 › + 歌手（半开时压在封面底部）
            val infoRd = remember { RootDrag() }
            Column(Modifier.fillMaxWidth().height(YTM_INFO.dp).offset { IntOffset(0, (lerpF(g.info0, g.info1, a()) - lift()).roundToInt()) }
                .graphicsLayer { alpha = mainAlpha() }.drag(infoRd).padding(horizontal = 24.dp), verticalArrangement = Arrangement.Bottom) {
                YtmInfo(t, st)
            }

            // 胶囊按钮行：拉开队列时淡出
            if (chipsLive) Box(Modifier.fillMaxWidth().height(YTM_CHIPS.dp)
                .offset { IntOffset(0, (lerpF(g.info0, g.info1, a()) + YTM_INFO * dp).roundToInt()) }
                .graphicsLayer { alpha = (1f - q.value * 2.5f).coerceIn(0f, 1f) * lyA() }) { YtmChips(t, st) }

            // 进度条 + 时间、控制键、抓手：一起平移
            val progY: () -> Int = { (lerpF(g.prog0, g.prog1, a()) - lift()).roundToInt() }
            Column(Modifier.fillMaxWidth().height(YTM_PROG.dp).offset { IntOffset(0, progY()) }.graphicsLayer { alpha = mainAlpha() }
                .padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) { YtmProgress(t) }
            Box(Modifier.fillMaxWidth().height(YTM_CTRL.dp).offset { IntOffset(0, progY() + (YTM_PROG * dp).roundToInt()) }
                .graphicsLayer { alpha = mainAlpha() }) { YtmControls(st) }
            // 队列：高度跟着顶边走，半开和顶到最上都正好铺到屏幕底
            if (queueLive) Box(Modifier.fillMaxWidth().layout { m, cs ->
                val y = g.queueY(q.value, h).roundToInt(); val hh = (h.roundToInt() - y).coerceAtLeast(0)
                val pl = m.measure(cs.copy(minHeight = hh, maxHeight = hh)); layout(cs.maxWidth, cs.maxHeight) { pl.place(0, y) }
            }.graphicsLayer { alpha = a() * lyA() }) {
                val pull = remember(g) { YtmQueuePull(q, g, scope, settle) }
                Box(Modifier.fillMaxSize().pullTrack(pull)) { YtmQueue(st) { settle(0) } }
            }
            val gripRd = remember { RootDrag() }
            Column(Modifier.fillMaxWidth().offset { IntOffset(0, progY() + ((YTM_PROG + YTM_CTRL) * dp).roundToInt()) }
                .layout { m, cs ->
                    // 拉开后只剩抓手那一条高，下面让给队列
                    val hh = (lerpF(YTM_HANDLE, YTM_GRIP, a()) * density).roundToInt()
                    val pl = m.measure(cs.copy(minHeight = hh, maxHeight = hh)); layout(pl.width, hh) { pl.place(0, 0) }
                }.clipToBounds().graphicsLayer { alpha = mainAlpha() }.drag(gripRd)
                .clickable(remember { MutableInteractionSource() }, null) { settle(if (YtmPanel.level == 0) 1 else 0) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                YtmGrip(st) { 1f - a() }
            }
            // 拉到顶：顶上一条迷你播放条 + 抓手，往下拉回半开，点一下收回播放页
            val miniRd = remember { RootDrag() }
            if (full && !nav.lyrics) Column(Modifier.zIndex(3f).fillMaxWidth().graphicsLayer { alpha = f() }.drag(miniRd)) {
                YtmMiniBar(t, st, topDp) { settle(0) }
                Box(Modifier.fillMaxWidth().height(YTM_GRIP.dp).background(p.page).clickable(remember { MutableInteractionSource() }, null) { settle(1) },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .3f)))
                }
            }
        }
    }
}
