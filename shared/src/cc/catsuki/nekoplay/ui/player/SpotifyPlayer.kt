package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.abs

// ======================= Spotify 样式播放页（手机竖屏） =======================
// 播放页盖住整屏（NEKOPLAY 顶栏收起），整页能往下滚：
// 第一屏是顶栏（收起 / 「播放自 专辑名」/ 更多）、大圆角封面、当前一句歌词、左对齐的歌名歌手和右边的圆形加号、
// 细进度条和时间、随机 / 上一首 / 圆形播放键 / 下一首 / 定时关闭、播放设备 / 分享 / 队列；
// 往下滚是封面色的歌词卡（右上角展开成全屏歌词）、歌手卡（只在插件给了头像或简介时出现）、演职人员卡；
// 滚过控制键后顶上出现迷你播放条；队列是从底部弹出的面板（零件在 SpotifyParts.kt / SpotifyCards.kt / SpotifyQueue.kt）。
// 背景从封面主色渐变到全局主题的页面底色，选中状态使用绿色。

/** Spotify 样式用到的几个颜色：base 是页面底色，accent 是选中状态的颜色，top 是封面主色调出来的顶部颜色 */
internal data class SpColors(val base: Color, val accent: Color, val top: Color, val dark: Boolean, val lyric: Color? = null)

internal val LocalSp = staticCompositionLocalOf { SpColors(Color(0xFF121212), Color.White, Color(0xFF3A3A3A), true) }

/** 顶部颜色：深色主题取封面主色压暗，浅色主题取封面主色提亮 */
internal fun spTop(argb: Int, dark: Boolean): Color = if (dark) Monet.coverDark(argb) else Monet.coverLight(argb)

/** 播放页配色：深色时文字一律浅色，浅色时一律深色；强调色（进度条、选中）用前景色，和 Spotify 一样是黑白的 */
internal fun spPal(top: Color, dark: Boolean): Pal {
    if (dark) return coverPal(top).copy(p = Color.White, l3 = Color.White.copy(alpha = .22f), lyFg = Color.White, lyFg2 = Color.White.copy(alpha = .75f))
    val k = Color(0xFF121212)
    return Light.copy(
        k = k, p = k, s = k.copy(alpha = .62f), s2 = k.copy(alpha = .78f), l1 = k.copy(alpha = .08f), l2 = k.copy(alpha = .14f), l3 = k.copy(alpha = .22f),
        bar = top, tagBg = k, tagFg = top, hl = k.copy(alpha = .08f), ph = k.copy(alpha = .06f), lyFg = k, lyFg2 = k.copy(alpha = .78f), page = top, sheet = top,
    )
}

/** 卡片底色：深色在底色上提亮一点，浅色压暗一点 */
internal fun spCard(sp: SpColors): Color = lerp(sp.base, if (sp.dark) Color.White else Color.Black, if (sp.dark) .08f else .05f)

/** 歌词卡和全屏歌词的底色：封面主色再提亮 / 压暗一点 */
internal fun spLyricBg(sp: SpColors): Color = sp.lyric ?: lerp(sp.top, if (sp.dark) Color.White else Color.Black, if (sp.dark) .14f else .06f)

/** 圆形播放键上图标的颜色：和键本身（前景色）反着来 */
internal fun spOnK(sp: SpColors): Color = if (sp.dark) Color.Black else Color.White

/** 队列面板开着没有；打开时播放页外层不响应下拉收起 */
internal object SpPanel {
    var queue by mutableStateOf(false)
    var share by mutableStateOf(false)
    fun dismiss() { queue = false; share = false }
    /** 测试用：打开播放页时先滚到这个位置（px） */
    internal var startScroll = 0
}

/**
 * 整页滚到最上面时往下拉 = 跟手收起播放页（交给外层）；往上拉、横着拖（进度条）或页面没在最上面时不管，交给滚动和子控件。
 * 在 Initial 阶段先看，认定是下拉后把事件吃掉，滚动和点击就不会再响应。坐标用根坐标，页面跟着手指下移时不会越算越多。
 */
internal fun Modifier.spPull(enabled: () -> Boolean, atTop: () -> Boolean, rd: RootDrag, onPull: (Float) -> Unit, onRelease: (Float) -> Unit): Modifier =
    then(rd.modifier).pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!enabled() || !atTop()) return@awaitEachGesture
            rd.reset()
            val vt = VelocityTracker()
            vt.addPosition(down.uptimeMillis, Offset(0f, rd.rootY(down.position)))
            var dyAll = 0f; var dxAll = 0f; var pulling = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) { if (pulling) { ch.consume(); onRelease(vt.calculateVelocity().y) }; break }
                val dy = rd.delta(ch.position, ch.position.y - ch.previousPosition.y)
                vt.addPosition(ch.uptimeMillis, Offset(0f, rd.rootY(ch.position)))
                if (!pulling) {
                    dyAll += dy; dxAll += ch.position.x - ch.previousPosition.x
                    if (abs(dxAll) > slop && abs(dxAll) > abs(dyAll)) break
                    if (dyAll < -slop) break
                    if (dyAll <= slop) continue
                    pulling = true
                }
                ch.consume(); onPull(dy)
            }
        }
    }

@Composable fun SpPlayerBody(
    t: Track, st: PlayState, showTr: Boolean, lt: () -> Float,
    onPull: (Float) -> Unit, onRelease: (Float) -> Unit, toggleTr: () -> Unit,
) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val lines by rememberLyricLines(t.id)
    val sung = remember(lines) { spSungLines(lines) }
    val index = rememberLyricIndex(sung, LyricOffset.of(t.id))
    // 首帧先画第一屏，下一帧补齐屏幕下方的卡片。恢复滚动位置时直接排好。
    var cards by remember { mutableStateOf(SpPanel.startScroll > 0 || scroll.value > 0) }
    LaunchedEffect(Unit) { if (!cards) withFrameNanos { cards = true } }
    // 测试截图用：卡片内容异步加载完、能滚的距离变长后再滚到指定位置
    if (SpPanel.startScroll > 0) LaunchedEffect(scroll.maxValue) { scroll.scrollTo(SpPanel.startScroll) }
    DisposableEffect(Unit) { onDispose { SpPanel.dismiss() } }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(sp.base)) {
        val d = LocalDensity.current
        // 应用顶栏收起后播放页顶到状态栏底下，自己让开状态栏（矮屏外层已经让过）
        val statusT = if (Screen.short) 0 else WindowInsets.statusBars.getTop(d)
        val topDp = with(d) { statusT.toDp() }
        val navDp = with(d) { WindowInsets.navigationBars.getBottom(d).toDp() }
        val firstH = maxHeight
        val firstPx = with(d) { firstH.toPx() }
        // 滚过控制键（控制键下方还有操作栏和间距）后出现迷你播放条
        val mini by remember(firstPx) { derivedStateOf { scroll.value > firstPx - 60 * d.density } }
        val lyLive by remember { derivedStateOf { lt() > .01f } }
        val pullRd = remember { RootDrag() }
        val lyricsCoverScreen by remember(sp, lt) { derivedStateOf { spLyricBg(sp).alpha == 1f && lt() >= 1f } }
        Column(Modifier.fillMaxSize().drawWithContent { if (!lyricsCoverScreen) drawContent() }
            .spPull({ !nav.lyrics && !SpPanel.queue && !SpPanel.share }, { scroll.value == 0 }, pullRd, onPull, onRelease).verticalScroll(scroll)) {
            // 第一屏：背景从封面主色渐变到底色
            Column(Modifier.fillMaxWidth().height(firstH).drawBehind {
                drawRect(Brush.verticalGradient(0f to p.page, .55f to lerp(p.page, sp.base, .45f), 1f to sp.base))
            }) {
                Spacer(Modifier.height(topDp))
                SpTopBar(t, st)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val size = minOf(maxWidth - 48.dp, maxHeight - 16.dp).coerceAtLeast(120.dp)
                    Box(Modifier.size(size).graphicsLayer { shape = RoundedCornerShape(8.dp); clip = true }
                        .heroAnchor("now:${t.id}", t.cover, t.title, border = false, isTarget = true, coverStyle = HeroCoverStyle.Spotify)
                        .clickable(remember { MutableInteractionSource() }, null) { nav.lyrics = true }) {
                        CompositionLocalProvider(LocalPal provides p.copy(k = Color.Transparent)) { CoverRevealSwitch(t.cover, size, t.title, revealKey = t.id) }
                    }
                }
                SpNowLine(sung, index)
                SpInfo(t, st)
                SpProgress(t)
                SpControls(st)
                SpActions(t)
                Spacer(Modifier.height(8.dp))
            }
            // 下面的卡片：歌词、歌手、演职人员；没有数据的卡不显示
            if (cards) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SpLyricsCard(t.id, sung, index)
                SpArtistCard(t)
                SpCreditsCard(t)
            }
            Spacer(Modifier.height(navDp + 32.dp))
        }
        // 迷你播放条：点一下回到第一屏
        val miniA by animateFloatAsState(if (mini && !nav.lyrics) 1f else 0f, tween(180), label = "spMini")
        if (miniA > 0f) Box(Modifier.zIndex(2f).fillMaxWidth().graphicsLayer { alpha = miniA }) {
            SpMiniBar(t, st, topDp) { scope.launch { scroll.animateScrollTo(0) } }
        }
        // 全屏歌词：平时不挂，切过去时跟着歌词进度淡入
        if (nav.lyrics || lyLive) Box(Modifier.zIndex(5f).fillMaxSize().graphicsLayer { alpha = ((lt() - .2f) / .8f).coerceIn(0f, 1f) }
            .then(if (nav.lyrics) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)) {
            SpLyricsPage(t, st, showTr, topDp, navDp, toggleTr)
        }
        SpQueuePanel(st, topDp, navDp)
        AnimatedVisibility(SpPanel.share, Modifier.zIndex(4f).fillMaxSize(),
            enter = slideInVertically(Motion.standard()) { it }, exit = slideOutVertically(Motion.quick()) { it }) {
            key(t.id) { SpSharePanel(t, topDp, navDp) }
        }
    }
}

/** 一个圆角卡片：底色 + 12dp 圆角 */
@Composable internal fun SpCard(bg: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg), content = content)
