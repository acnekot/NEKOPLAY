package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/*
 * 「唱片」布局主题（设置 → 主题 → 布局主题）：
 * 迷你播放条是一行「歌名 - 歌手」+ 转动的小唱片 + 圆环进度播放键 + 播放列表；
 * 底栏不铺色块，只把选中项染成主题色；手机播放页封面换成转动的黑胶唱片，
 * 控制区自上而下是「操作按钮 / 时间-进度-时长 / 模式 上一首 播放 下一首 列表」。
 */

/** 唱片每秒转多少度（约 20 秒一圈） */
private const val DISC_DEG_PER_SEC = 18f

/** 播放时慢慢转、暂停停在原角度；只在绘制层读角度，转动不触发重组 */
@Composable private fun rememberDiscAngle(playing: Boolean): State<Float> {
    val ang = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, AnimStyle.off) {
        if (!playing || AnimStyle.off) return@LaunchedEffect
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last != 0L) ang.floatValue = (ang.floatValue + (now - last) / 1e9f * DISC_DEG_PER_SEC) % 360f
            last = now
        }
    }
    return ang
}

/** 黑胶唱片：深色圆盘 + 几圈纹路，中间是圆形封面；halo 时外面留一圈淡光环，深色背景下也看得出唱片边缘 */
@Composable fun DiscCover(url: String?, size: Dp, title: String, playing: Boolean, revealKey: Any? = url, inner: Float = .66f, halo: Boolean = true) {
    if (halo) {
        val ring = c.k.copy(alpha = .08f)
        Box(Modifier.size(size).drawBehind { drawCircle(ring) }, contentAlignment = Alignment.Center) {
            DiscCover(url, size * .94f, title, playing, revealKey, inner, halo = false)
        }
        return
    }
    val ang = rememberDiscAngle(playing)
    Box(Modifier.size(size).graphicsLayer { rotationZ = ang.value }.clip(CircleShape).background(Color(0xFF141414)).drawBehind {
        val r = this.size.minDimension / 2f
        // 纹路：外圈到封面之间几道很淡的同心圆
        var k = inner + .04f
        while (k < .98f) { drawCircle(Color.White.copy(alpha = .05f), r * k, style = Stroke(1.dp.toPx())); k += .06f }
        drawCircle(Color.White.copy(alpha = .10f), r - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
    }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * inner).clip(CircleShape)) { CoverRevealSwitch(url, size * inner, title, revealKey = revealKey) }
    }
}

/** 迷你播放条的内容（外框、背景、点击打开播放页仍由 MiniBar 负责） */
@Composable fun RowScope.DiscMiniContent(t: Track, st: PlayState) {
    val nav = LocalNav.current
    val p = c
    Box(Modifier.heroAnchor("now:${t.id}", t.cover, t.title, tag = "mini", priority = 2, coverStyle = HeroCoverStyle.Disc)) {
        DiscCover(t.cover, 42.dp, t.title, st.playing, revealKey = t.id, inner = .7f, halo = false)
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
    val dur = durMs.coerceAtLeast(1L)
    val frac by remember(dur) { Now.position.map { (it.toFloat() / dur).coerceIn(0f, 1f) }.distinctUntilChanged() }.collectAsState(0f)
    Box(Modifier.size(44.dp, 48.dp).press(haptic = true, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(28.dp).drawBehind {
            val sw = 1.6.dp.toPx()
            val tl = Offset(sw / 2, sw / 2); val sz = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
            drawArc(p.l2, 0f, 360f, false, tl, sz, style = Stroke(sw))
            drawArc(p.k, -90f, 360f * frac, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
        }, contentAlignment = Alignment.Center) { NIcon(if (playing) NIcons.pause else NIcons.play, 12.dp) }
    }
}

/** 手机播放页控制区（唱片布局）：操作按钮一排，时间-进度-时长一排，五个播放键一排 */
@Composable internal fun DiscControls(t: Track, st: PlayState, x: BtnCtx) {
    val nav = LocalNav.current
    val p = c
    var scrub by remember { mutableStateOf<Float?>(null) }
    // 模式和播放列表固定在播放键两边，其余按「播放页布局」里左右槽位的顺序排在上面一排
    val ops = (PlayerLayout.keys(false, "left") + PlayerLayout.keys(false, "right")).filter { it != "mode" && it != "queue" }
    Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ops.forEach { PBtn(it, x) }
        }
        Spacer(Modifier.height(4.dp))
        val sec by remember { Now.position.map { it / 1000L }.distinctUntilChanged() }.collectAsState(Now.position.value / 1000L)
        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            T(fmt(scrub?.let { (it * t.durationMs).toLong() } ?: (sec * 1000L)), 11, p.s, mono = true, modifier = Modifier.width(44.dp))
            Box(Modifier.weight(1f)) { ScrubBar(t.durationMs) { scrub = it } }
            T(fmt(t.durationMs), 11, p.s, mono = true, modifier = Modifier.width(44.dp), align = androidx.compose.ui.text.style.TextAlign.End)
        }
        Row(Modifier.fillMaxWidth().height(68.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            PBtn("mode", x)
            Box(Modifier.size(48.dp).holdScrub(-1, enabled = !st.fm, haptic = true) { if (st.fm) { Ctl.fmTrash(); nav.toast = "不再推荐这首" } else Ctl.prev() },
                contentAlignment = Alignment.Center) { NIcon(if (st.fm) NIcons.trash else NIcons.prev, 26.dp, if (ScrubController.dir < 0) p.p else p.k) }
            Box(Modifier.size(60.dp).clip(CircleShape).border(1.5.dp, p.k, CircleShape).press(.92f, true) { Ctl.toggle() }, contentAlignment = Alignment.Center) {
                if (st.loading && st.want && !st.playing) LoadingDots() else NIcon(if (st.playing) NIcons.pause else NIcons.play, 24.dp)
            }
            Box(Modifier.size(48.dp).holdScrub(1, haptic = true) { Ctl.next() }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.next, 26.dp, if (ScrubController.dir > 0) p.p else p.k)
            }
            PBtn("queue", x)
        }
    }
}
