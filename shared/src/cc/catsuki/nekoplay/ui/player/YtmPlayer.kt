package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ======================= YT Music 样式播放页（手机竖屏） =======================
// 顶栏：收起 / 「歌曲 | 歌词」胶囊 / 播放设备 / 更多；大圆角方形封面；歌名 › 和歌手；一行能横滑的胶囊按钮；
// 细进度条和时间；随机 / 上一首 / 白色圆形播放键 / 下一首 / 循环；
// 底部抓手往上拉：封面铺到顶部当背景、歌名压在封面底部，下面是播放队列；
// 歌词页：顶部一条迷你播放条 + 大字歌词，底部「翻译」悬浮按钮（零件在 YtmParts.kt）。

/** 播放队列拉开没有：拉开时播放页外层不再响应下拉收起，队列往下滚不会把整个播放页拖走 */
internal object YtmPanel { var open by mutableStateOf(false) }

/** 背景：封面主色压暗、饱和度降一些，接近 YT Music 的深灰底 */
internal fun ytmBg(argb: Int): Color {
    val (h, s) = Monet.hueSat(argb)
    return Monet.hsl(h, (s * .5f).coerceIn(.04f, .4f), .17f)
}

// 各块高度（dp）
internal const val YTM_TOP = 56f
internal const val YTM_INFO = 74f
internal const val YTM_CHIPS = 60f
internal const val YTM_PROG = 40f
internal const val YTM_CTRL = 96f
internal const val YTM_HANDLE = 64f
internal const val YTM_GRIP = 24f
internal const val YTM_QUEUE_MIN = 220f

/** 收起 / 拉开队列两种状态下各块的位置（px）；拉开进度 q 在两者之间插值 */
internal class YtmGeo(w: Float, h: Float, dp: Float, navB: Float) {
    /** 收起时封面下面整块（歌名到抓手）的高度 */
    val bottomH = (YTM_INFO + YTM_CHIPS + YTM_PROG + YTM_CTRL + YTM_HANDLE) * dp + navB
    private val area = h - YTM_TOP * dp - bottomH
    /** 收起时的封面边长：左右各留 24dp，上下不超过可用高度 */
    val small = minOf(w - 48 * dp, area - 24 * dp).coerceAtLeast(120 * dp)
    /** 拉开队列时的封面边长：铺满宽度，下面至少给队列留 QUEUE_MIN */
    val big = minOf(w, h - (YTM_PROG + YTM_CTRL + YTM_GRIP + YTM_QUEUE_MIN) * dp).coerceAtLeast(small)
    val x0 = (w - small) / 2
    val y0 = YTM_TOP * dp + ((area - small) / 2).coerceAtLeast(0f)
    val x1 = (w - big) / 2
    /** 拉开队列时封面往上推出屏幕的高度：顶栏跟着收走，队列能多露出这一截 */
    val lift = maxOf(YTM_TOP * dp, big * .28f)
    val info0 = h - bottomH
    val info1 = big - lift - YTM_INFO * dp
    val prog0 = info0 + (YTM_INFO + YTM_CHIPS) * dp
    val prog1 = big - lift + 4 * dp
    val queueTop = prog1 + (YTM_PROG + YTM_CTRL + YTM_GRIP) * dp
    /** 从收起拉到拉开，歌名那块走过的距离：拖动时按它换算进度 */
    val range = (info0 - info1).coerceAtLeast(1f)
}

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * 竖直拖动：收起状态往下拖 = 收起播放页（交给外层），往上拖 = 跟手拉开队列；拉开状态往下拖收回队列。
 * 松手按速度和进度决定停在哪边。
 */
internal fun Modifier.ytmDrag(
    enabled: Boolean, rd: RootDrag, q: Animatable<Float, AnimationVector1D>, g: YtmGeo, scope: CoroutineScope,
    onPull: (Float) -> Unit, onRelease: (Float) -> Unit, settle: (Boolean) -> Unit,
): Modifier = if (!enabled) this else then(rd.modifier).pointerInput(g) {
    val vt = VelocityTracker()
    var net = 0f; var startQ = 0f; var pulling = false
    detectVerticalDragGestures(
        onDragStart = { vt.resetTracking(); rd.reset(); net = 0f; startQ = q.value; pulling = false },
        onDragEnd = {
            val vy = vt.calculateVelocity().y
            if (pulling) onRelease(vy) else settle(if (kotlin.math.abs(vy) > PlayerSheet.FLING) vy < 0 else q.value > .5f)
        },
        onDragCancel = { if (pulling) onRelease(0f) else settle(q.value > .5f) },
    ) { ch, dy ->
        ch.consume()
        val d = rd.delta(ch.position, dy); net += d
        vt.addPosition(ch.uptimeMillis, Offset(0f, rd.rootY(ch.position)))
        if (pulling || (startQ < .01f && net > 0f && q.value < .01f)) { pulling = true; onPull(d) }
        else scope.launch { q.snapTo((startQ - net / g.range).coerceIn(0f, 1f)) }
    }
}

@Composable fun YtmPlayerBody(
    t: Track, st: PlayState, showTr: Boolean, lt: () -> Float,
    onPull: (Float) -> Unit, onRelease: (Float) -> Unit, toggleTr: () -> Unit,
) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val copy = rememberCopy()
    val q = remember { Animatable(if (YtmPanel.open) 1f else 0f) }
    DisposableEffect(Unit) { onDispose { YtmPanel.open = false } }
    val settle: (Boolean) -> Unit = { open -> YtmPanel.open = open; scope.launch { q.animateTo(if (open) 1f else 0f, Motion.hero()) } }
    // YT Music 的强调色是白色：进度条、选中态都用白
    CompositionLocalProvider(LocalPal provides c.copy(p = Color.White, l3 = Color.White.copy(alpha = .2f))) {
        val p = c
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().drawBehind {
            drawRect(Brush.verticalGradient(0f to p.page, 1f to androidx.compose.ui.graphics.lerp(p.page, Color.Black, .45f)))
        }) {
            val d = LocalDensity.current
            val dp = d.density
            val navB = WindowInsets.navigationBars.getBottom(d).toFloat()
            val w = constraints.maxWidth.toFloat().coerceAtLeast(1f); val h = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val g = remember(w, h, navB, dp) { YtmGeo(w, h, dp, navB) }
            val coverMax = maxOf(g.small, g.big)
            val coverMaxDp = with(d) { coverMax.toDp() }
            val drag: Modifier.(RootDrag) -> Modifier = { rd -> ytmDrag(!nav.lyrics, rd, q, g, scope, onPull, onRelease, settle) }
            val chipsLive by remember { derivedStateOf { q.value < .4f } }
            val queueLive by remember { derivedStateOf { q.value > .001f } }
            val mainAlpha: () -> Float = { (1f - lt() / .6f).coerceIn(0f, 1f) }

            // 歌词页一直挂着（平时在最下层、透明）：切过去时已经排好版
            Box(Modifier.fillMaxSize().zIndex(if (nav.lyrics) 5f else 0f).graphicsLayer { alpha = ((lt() - .3f) / .7f).coerceIn(0f, 1f) }
                .then(if (nav.lyrics) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)) {
                YtmLyricsPage(t, st, showTr, toggleTr)
            }
            // 平时吃掉落在空白处的点击，免得点到下面透明的歌词
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })

            // 封面：始终按最大尺寸排版，收起 / 拉开 / 歌词三种状态只在绘制层位移缩放
            val coverRd = remember { RootDrag() }
            Box(Modifier.zIndex(if (nav.lyrics) 6f else 0f).requiredSize(coverMaxDp).graphicsLayer {
                val qv = q.value; val l = lt()
                val s = lerpF(lerpF(g.small, g.big, qv), 48 * dp, l)
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = lerpF(lerpF(g.x0, g.x1, qv), 16 * dp, l)
                translationY = lerpF(lerpF(g.y0, -g.lift, qv), 12 * dp, l)
                val sc = s / coverMax; scaleX = sc; scaleY = sc
                shape = RoundedCornerShape(lerpF(lerpF(10 * dp, 0f, qv), 4 * dp, l) / sc); clip = true
            }.heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true).drag(coverRd)
                .clickable(remember { MutableInteractionSource() }, null) {
                    when { nav.lyrics -> nav.lyrics = false; YtmPanel.open -> settle(false); else -> nav.lyrics = true }
                }
                .drawWithContent {
                    drawContent()
                    // 拉开队列时封面下半压暗：衬歌名、接到背景色
                    val k = q.value * (1f - lt())
                    if (k > .01f) drawRect(Brush.verticalGradient(
                        0f to Color.Transparent, .5f to Color.Transparent, 1f to p.page.copy(alpha = k),
                    ))
                }) {
                CompositionLocalProvider(LocalPal provides p.copy(k = Color.Transparent)) { CoverRevealSwitch(t.cover, coverMaxDp, t.title, revealKey = t.id) }
            }

            // 顶栏：拉开队列时往上收走，让出位置给队列
            val barRd = remember { RootDrag() }
            val barLive by remember { derivedStateOf { q.value < .98f } }
            if (barLive) Box(Modifier.fillMaxWidth().height(YTM_TOP.dp).graphicsLayer {
                translationY = -YTM_TOP * dp * q.value; alpha = mainAlpha() * (1f - q.value * 1.6f).coerceIn(0f, 1f)
            }.drag(barRd).padding(horizontal = 6.dp)) {
                Box(Modifier.align(Alignment.CenterStart).size(44.dp).press { nav.player = false }, contentAlignment = Alignment.Center) {
                    NIcon(NIcons.chevronDown, 22.dp)
                }
                Box(Modifier.align(Alignment.Center)) { YtmSwitch(nav.lyrics) { nav.lyrics = it } }
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    DeviceBtn(44.dp)
                    Box(Modifier.size(44.dp).press(haptic = true) { playerMore(nav, t) }, contentAlignment = Alignment.Center) { NIcon(NIcons.more, 22.dp) }
                }
            }

            // 歌名 › + 歌手（拉开队列时压在封面底部）
            val infoRd = remember { RootDrag() }
            Column(Modifier.fillMaxWidth().height(YTM_INFO.dp).offset { IntOffset(0, lerpF(g.info0, g.info1, q.value).roundToInt()) }
                .graphicsLayer { alpha = mainAlpha() }.drag(infoRd).padding(horizontal = 24.dp), verticalArrangement = Arrangement.Bottom) {
                Row(Modifier.press(onLong = { copy(t.title, "歌名") }) { playerMore(nav, t) }, verticalAlignment = Alignment.CenterVertically) {
                    T(t.title, 24, p.k, 700, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(4.dp)); NIcon(NIcons.chevronRight, 20.dp, p.s)
                }
                T(playbackArtist(t.artist, st.playbackBadge), 16, p.s, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                    .press(onLong = { copy(t.artist, "歌手") }) { openArtists(nav, t) })
            }

            // 胶囊按钮行：拉开队列时淡出
            if (chipsLive) Box(Modifier.fillMaxWidth().height(YTM_CHIPS.dp)
                .offset { IntOffset(0, (lerpF(g.info0, g.info1, q.value) + YTM_INFO * dp).roundToInt()) }
                .graphicsLayer { alpha = (1f - q.value * 2.5f).coerceIn(0f, 1f) * mainAlpha() }) { YtmChips(t, st) }

            // 进度条 + 时间、控制键、抓手：一起平移
            val progY: () -> Int = { lerpF(g.prog0, g.prog1, q.value).roundToInt() }
            Column(Modifier.fillMaxWidth().height(YTM_PROG.dp).offset { IntOffset(0, progY()) }.graphicsLayer { alpha = mainAlpha() }
                .padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
                var scrub by remember { mutableStateOf<Float?>(null) }
                ScrubBar(t.durationMs) { scrub = it }
                YtmTime(t.durationMs, scrub)
            }
            Box(Modifier.fillMaxWidth().height(YTM_CTRL.dp).offset { IntOffset(0, progY() + (YTM_PROG * dp).roundToInt()) }
                .graphicsLayer { alpha = mainAlpha() }) { YtmControls(st) }
            if (queueLive) Box(Modifier.fillMaxWidth().height(with(d) { (h - g.queueTop).coerceAtLeast(0f).toDp() })
                .offset { IntOffset(0, lerpF(h, g.queueTop, q.value).roundToInt()) }.graphicsLayer { alpha = q.value * mainAlpha() }) { YtmQueue(st) }
            val gripRd = remember { RootDrag() }
            Column(Modifier.fillMaxWidth().offset { IntOffset(0, progY() + ((YTM_PROG + YTM_CTRL) * dp).roundToInt()) }
                .layout { m, cs ->
                    // 拉开后只剩抓手那一条高，下面让给队列
                    val hh = (lerpF(YTM_HANDLE, YTM_GRIP, q.value) * density).roundToInt()
                    val pl = m.measure(cs.copy(minHeight = hh, maxHeight = hh)); layout(pl.width, hh) { pl.place(0, 0) }
                }.clipToBounds().graphicsLayer { alpha = mainAlpha() }.drag(gripRd)
                .clickable(remember { MutableInteractionSource() }, null) { settle(!YtmPanel.open) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                YtmGrip(st) { 1f - q.value }
            }
        }
    }
}
