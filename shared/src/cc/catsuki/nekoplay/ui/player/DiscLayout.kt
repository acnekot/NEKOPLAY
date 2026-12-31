package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt

/*
 * 「唱片」布局主题（设置 → 主题 → 布局主题）：
 * 迷你播放条是一行「歌名 - 歌手」+ 转动的小唱片 + 圆环进度播放键 + 播放列表；
 * 底栏不铺色块，只把选中项染成主题色；手机播放页封面换成转动的黑胶唱片，
 * 控制区自上而下是「操作按钮 / 时间-进度-时长 / 模式 上一首 播放 下一首 列表」。
 */

/** 唱片每秒转多少度（约 20 秒一圈） */
private const val DISC_DEG_PER_SEC = 18f

/** 播放时慢慢转、暂停停在原角度；只在绘制层读角度，转动不触发重组。迷你条的小唱片给出边长 [mini]：它转得慢，封面边缘走不到半个像素就不重画 */
@Composable internal fun rememberDiscAngle(playing: Boolean, mini: Dp? = null): State<Float> {
    val ang = remember { mutableFloatStateOf(0f) }
    val gapMs = if (mini == null) 0L else discStepMs(with(LocalDensity.current) { mini.toPx() } * MINI_LABEL / 2)
    val still = LocalStill.current != null
    LaunchedEffect(playing, AnimStyle.off, gapMs) {
        if (!playing || AnimStyle.off || still) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) ang.floatValue = (ang.floatValue + (now - last) / 1e9f * DISC_DEG_PER_SEC) % 360f
                last = now
            }
            if (gapMs > 32) delay(gapMs - 16)
        }
    }
    return ang
}

/** 半径 [r] 像素的圆，边缘走半个像素要多少毫秒 */
internal fun discStepMs(r: Float): Long = (500f / (r.coerceAtLeast(1f) * DISC_DEG_PER_SEC * PI.toFloat() / 180f)).toLong()

private const val MINI_LABEL = .7f
private val MINI_SIDE = 42.dp
private const val PLATTER = .94f
private const val LABEL = .66f

@Composable internal fun DiscCover(t: Track, size: Dp, angle: State<Float>, mini: Boolean = false) {
    val ratio = if (mini) MINI_LABEL else PLATTER * LABEL
    VinylFrame(size, if (mini) angle else null, if (mini) null else angle, { if (mini) 0f else 1f }) {
        CoverRevealSwitch(t.cover, size, t.title, decodeSize = size * ratio, revealKey = t.id)
    }
}

// 角度跨过 180° 时沿起飞时选择的方向继续，避免半路突然反转。
internal fun discArc(delta: Float, initial: Float = 0f) = delta - 360f * ((delta - initial) / 360f).roundToInt()

/** 静止页和飞行浮层使用同一张唱片。只旋转内圈，纹路和光环不用跟着重绘。 */
@Composable internal fun VinylFrame(
    side: Dp,
    mini: State<Float>?,
    player: State<Float>?,
    fraction: () -> Float,
    content: @Composable () -> Unit,
) {
    val ring = c.k.copy(alpha = .08f)
    val arc = remember(mini, player) { discArc((player?.value ?: 0f) - (mini?.value ?: 0f)) }
    Box(Modifier.size(side).drawBehind {
        val p = fraction()
        val small = if (mini != null) 1f - p else 0f
        val large = if (player != null) p else 0f
        val opacity = small + large
        if (opacity <= 0f) return@drawBehind
        val r = size.minDimension / 2f * (1f - (1f - PLATTER) * large)
        val dress = Labs.on("themeDress")
        val snow = dress && Labs.on("discSnow")
        val glitter = dress && !snow && Labs.on("discGlitter")
        val marble = dress && !snow && !glitter && Labs.on("discMarble")
        val clear = dress && !snow && !glitter && !marble && Labs.on("discClear")
        if (large > 0f) {
            drawCircle(if (snow) Color(0x4438BDF8) else ring, alpha = large)
        }
        val bodyColor = when {
            snow -> Color(0xFF0F2636)
            glitter -> Color(0xFF171636)
            marble -> Color(0xFF334155)
            clear -> Color(0x55CBD5E1)
            else -> Color(0xFF141414)
        }
        drawCircle(bodyColor, r, alpha = opacity)
        val stroke = Stroke(1.dp.toPx())
        val grooveColor = when {
            snow -> Color(0xFF7DD3FC)
            glitter -> Color(0xFFC4B5FD)
            marble -> Color(0xFFE2E8F0)
            clear -> Color.White
            else -> Color.White
        }
        val grooveAlpha = when {
            snow -> .22f
            glitter -> .14f
            marble -> .18f
            clear -> .25f
            else -> .05f
        }
        var k = MINI_LABEL + (LABEL - MINI_LABEL) * large + .04f
        while (k < .98f) {
            drawCircle(grooveColor, r * k, alpha = grooveAlpha * opacity, style = stroke)
            k += .06f
        }
        drawCircle(grooveColor, r - stroke.width, alpha = (if (snow) .48f else if (clear || marble) .32f else .1f) * opacity, style = stroke)
    }) {
        Box(Modifier.graphicsLayer {
            val p = fraction()
            val small = if (mini != null) 1f - p else 0f
            val large = if (player != null) p else 0f
            scaleX = 1f - (1f - MINI_LABEL) * small - (1f - PLATTER * LABEL) * large
            scaleY = scaleX
            val start = mini?.value ?: 0f
            val end = player?.value ?: 0f
            rotationZ = start + discArc(end - start, arc) * p
            val circle = small + large
            shape = if (circle >= 1f) CircleShape else RoundedCornerShape(size.minDimension * .5f * circle)
            clip = circle > 0f
        }) { content() }
    }
}

/** 迷你播放条的内容（外框、背景、点击打开播放页仍由 MiniBar 负责） */
@Composable fun RowScope.DiscMiniContent(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val angle = rememberDiscAngle(st.playing, MINI_SIDE)
    Box(Modifier.heroAnchor("now:${t.id}", t.cover, t.title, tag = "mini", priority = 2, coverStyle = HeroCoverStyle.Disc, discAngle = angle, unclipped = true)) {
        DiscCover(t, MINI_SIDE, angle, mini = true)
    }
    Spacer(Modifier.width(12.dp))
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        T(t.title, 15, w = 600, lines = 1, modifier = Modifier.weight(1f, fill = false))
        T(" - " + playbackArtist(t.artist, st.playbackBadge), 12, p.s, lines = 1)
    }
    RingPlayBtn(t.durationMs, st.playing) { Ctl.toggle() }
    Box(Modifier.size(44.dp, 48.dp).press(haptic = true) { nav.queue = true }, contentAlignment = Alignment.Center) { NIcon(NIcons.queue, 21.dp) }
}

/** 圆环进度播放键：一圈细环显示播放进度，中间是播放 / 暂停 */
@Composable private fun RingPlayBtn(durMs: Long, playing: Boolean, onClick: () -> Unit) {
    val p = c
    val line = rememberPlayLine(durMs)
    Box(Modifier.size(44.dp, 48.dp).press(haptic = true, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(28.dp).drawBehind {
            val sw = 1.6.dp.toPx()
            val tl = Offset(sw / 2, sw / 2); val sz = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
            drawArc(p.l2, 0f, 360f, false, tl, sz, style = Stroke(sw))
            drawArc(p.k, -90f, 360f * line.at(size.width * PI.toFloat()), false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
        }, contentAlignment = Alignment.Center) { NIcon(if (playing) NIcons.pause else NIcons.play, 12.dp) }
    }
}

/** 唱片样式里固定在播放键两边的两个按钮，别处不再放一遍 */
internal fun List<String>.discOps() = filter { it != "mode" && it != "queue" }

/** 播放页控制区（唱片样式）：操作按钮一排，时间-进度-时长一排，五个播放键一排 */
@Composable internal fun DiscControls(t: Track, st: PlayState, x: BtnCtx, slots: List<String> = PlayerLayout.keys(false, "left") + PlayerLayout.keys(false, "right")) {
    val p = c
    var scrub by remember { mutableStateOf<Float?>(null) }
    // 模式和播放列表固定在播放键两边，其余按「播放页布局」里槽位的顺序排在上面一排
    val ops = slots.discOps()
    Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE).navigationBarsPadding()) {
        if (ops.isNotEmpty() || !Screen.wide) Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ops.forEach { PBtn(it, x) }
            VolumeLine(Modifier.weight(1f, fill = false).widthIn(max = 130.dp))
        }
        Spacer(Modifier.height(4.dp))
        val sec = playSec(t.durationMs)
        val known by Now.posKnown.collectAsState()
        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            T(posText(scrub?.let { (it * t.durationMs).toLong() } ?: (sec * 1000L), known || scrub != null), 11, p.s, mono = true, modifier = Modifier.width(44.dp))
            Box(Modifier.weight(1f)) { ScrubBar(t.durationMs) { scrub = it } }
            T(fmt(t.durationMs), 11, p.s, mono = true, modifier = Modifier.width(44.dp), align = androidx.compose.ui.text.style.TextAlign.End)
        }
        val ctl = PlayerLayout.ctrlFor(2)
        Row(Modifier.fillMaxWidth().height(maxOf(68.dp, playTrioHeight(ctl))), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            PBtn("mode", x)
            PlayTrio(ctl, st)
            PBtn("queue", x)
        }
    }
}
