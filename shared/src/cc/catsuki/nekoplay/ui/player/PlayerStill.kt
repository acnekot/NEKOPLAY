package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.BrushPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs

// ======================= 样式预览：停着不动的播放页 =======================
// 设置和新手引导里挑样式的卡片，画的就是播放页自己的零件，按真实尺寸排好再整块缩小，播放页以后改了样子预览跟着变。
// [LocalStill] 不为空时，零件里会动、会联网、能点的部分都停下来：按钮不接点击（press、holdScrub），进度停在 [STILL_AT]，
// 歌词换成 [STILL_LYRIC]，唱片不转，歌名不滚，封面不参加开合飞行（heroAnchor）。

/** 预览画哪首歌：[seed] 是封面主色；[art] 是没有歌可画时的占位封面 */
internal class Still(val track: Track, val state: PlayState, val seed: Int?, val art: Painter?)

internal val LocalStill = staticCompositionLocalOf<Still?> { null }

/** 进度条停在哪 */
internal const val STILL_AT = .32f

/** 预览里的示例歌词，不跟界面语言翻译；[STILL_LINE] 是正在唱的那一句 */
internal val STILL_LYRIC = listOf("晚风吹过安静的街", "路灯一盏盏亮起来", "我们慢慢走回家", "歌还没有唱完", "明天再接着唱", "窗外下起了小雨", "把音量调低一点", "晚安")
    .mapIndexed { i, s -> LyricLine(i * 5000L, s, null) }
internal const val STILL_LINE = 1

/** 现在这首歌；换歌、换播放模式、取到封面主色时才变，播放和暂停不影响。没有歌时用应用主色画一张占位封面 */
@Composable internal fun rememberStill(): Still {
    val (cur, mode) = remember { Now.state.map { it.current to it.mode }.distinctUntilChanged() }
        .collectAsState(Now.state.value.let { it.current to it.mode }).value
    val url = cur?.cover
    var seed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(url, Monet.algo) { seed = url?.let { Monet.fromCover(it) } }
    val accent = c.p
    val lang = I18n.code
    return remember(cur, mode, seed, accent, lang) {
        val t = cur?.let { if (it.durationMs > 0) it else it.copy(durationMs = STILL_MS) } ?: Track("still", tr("歌名"), tr("歌手"), "", STILL_MS, null)
        val art = if (cur != null) null else BrushPainter(Brush.linearGradient(listOf(lerp(accent, Color.White, .45f), accent, lerp(accent, Color.Black, .55f))))
        Still(t, PlayState(listOf(t), 0, playing = true, mode = mode), seed ?: if (cur == null) accent.toArgb() else null, art)
    }
}

private const val STILL_MS = 215_000L

/** 真播放页按多大排版：手机竖屏和宽屏各一种 */
private val PHONE_W = 360.dp
private val PHONE_H = 680.dp
private val WIDE_W = 1080.dp
private val WIDE_H = 660.dp

/** 播放页预览的宽高比 */
@Composable internal fun stillRatio(): Float = if (Screen.wide) WIDE_W / WIDE_H else PHONE_W / PHONE_H

/**
 * 按 [w]×[h] 排版，再缩到给它的宽度。缩的是屏幕密度，字和图标按缩小后的大小画，封面也只解码小图。
 * 里面的东西点不到（最上面那层只挡着、不处理，外面的卡片照样接得到点按和滚动），读屏也不念。
 */
@Composable private fun StillBox(w: Dp, h: Dp, still: Still, modifier: Modifier, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(w / h).clipToBounds().clearAndSetSemantics { }) {
        val k = constraints.maxWidth / with(d) { w.toPx() }
        val small = remember(d.density, d.fontScale, k) { Density(d.density * k, d.fontScale) }
        val nav = remember { Nav() }
        CompositionLocalProvider(
            LocalDensity provides small, LocalStill provides still, LocalNav provides nav,
            LocalLyricChrome provides null, LocalPlayerLyrics provides null, LocalPlayerArtwork provides null,
        ) { Box(Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.systemBars)) { content() } }
        Box(Modifier.matchParentSize().pointerInput(Unit) { })
    }
}

/** 播放页样式 [style] 的配色，和真播放页开着时一样 */
@Composable private fun StillTheme(style: Int, still: Still, content: @Composable () -> Unit) {
    if (!PlayerLayout.tints(style)) content()
    else TintedTheme(style, still.seed, playerTint(style, still.seed), content)
}

/** 一整页播放页：手机竖屏，或者宽屏那种左右两半的 */
@Composable internal fun StillPlayer(style: Int, still: Still, modifier: Modifier = Modifier) {
    val wide = Screen.wide
    StillBox(if (wide) WIDE_W else PHONE_W, if (wide) WIDE_H else PHONE_H, still, modifier) {
        StillTheme(style, still) {
            val t = still.track; val st = still.state
            Box(Modifier.fillMaxSize().background(c.page)) {
                if (!PlayerLayout.tints(style)) BgLayer()
                when {
                    wide -> WidePlayerBody(t, st, true, style) { }
                    style == 3 -> YtmPlayerBody(t, st, true, ZERO, { }, { }) { }
                    style == 4 -> SpPlayerBody(t, st, true, ZERO, rememberScrollState()) { }
                    else -> Column(Modifier.fillMaxSize()) {
                        val x = BtnCtx(t, st, true) { }
                        StillTopBar(x, cover = style == 1)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (style == 1) CoverPlayerBody(t, st, true, ZERO) { } else StillClassic(t, st, x, disc = style == 2)
                        }
                    }
                }
            }
        }
    }
}

/** 现在是封面页，没有切到歌词 */
private val ZERO: () -> Float = { 0f }

/** 经典、唱片、封面沉浸的顶栏（真的那条在 PlayerOverlay 里，还管下拉收起） */
@Composable private fun StillTopBar(x: BtnCtx, cover: Boolean) = Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { NIcon(NIcons.chevronDown, 20.dp) }
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { if (cover) CoverTopTitle(coverTitle(x.st), ZERO) else TopTitle("NOW PLAYING", true, ZERO) }
    PlayerLayout.keys(false, "top").forEach { if (it == "tr") Spacer(Modifier.width(44.dp)) else PBtn(it, x) }
}

/** 经典 / 唱片的封面、歌名和控制区，摆法和 PlayerOverlay 用同一套算式 */
@Composable private fun StillClassic(t: Track, st: PlayState, x: BtnCtx, disc: Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val ctrl = classicCtrlH(disc)
    val free = (maxHeight - ctrl).value
    val side = classicCover(maxWidth.value, free, 1f)
    val top = classicTop(free, side, 1f)
    val left = (maxWidth - side.dp) / 2
    Box(Modifier.offset(left, top.dp).size(side.dp)) {
        if (disc) DiscCover(t, side.dp, rememberDiscAngle(false)) else Cover(t.cover, side.dp, t.title, useThumbnail = true)
    }
    Column(Modifier.offset(left, (top + side + 18f).dp).width(side.dp)) { ClassicInfo(t, st, x) }
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(ctrl)) { ClassicControls(t, st, x, disc) }
}

/** 现在这种播放页的底色和文字颜色，播放控件和歌词的预览画在上面 */
@Composable private fun StillStage(still: Still, content: @Composable BoxScope.() -> Unit) {
    val style = PlayerLayout.style
    StillTheme(style, still) {
        // YT Music、Spotify 的底色从上往下变，控件在最下面，取下面那一头
        val bg = when (style) { 3 -> lerp(c.page, Color.Black, .45f); 4 -> LocalSp.current.base; else -> c.page }
        CompositionLocalProvider(LocalPal provides if (style == 3) ytmPal(c) else c) { Box(Modifier.fillMaxSize().background(bg), content = content) }
    }
}

/** 播放控件样式：上一首、播放、下一首三个键；[ctl] 为 -1 是跟随播放页 */
@Composable internal fun StillTrio(ctl: Int, still: Still, modifier: Modifier = Modifier) = StillBox(300.dp, 104.dp, still, modifier) {
    StillStage(still) {
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            PlayTrio(if (ctl < 0) PlayerLayout.style else ctl, still.state, sides = false)
        }
    }
}

/** 歌词样式：各行的亮度、大小、模糊、对齐和行距；字号用默认的，几张卡片好比 */
@Composable internal fun StillLyricLook(style: Int, still: Still, modifier: Modifier = Modifier) = StillBox(280.dp, 190.dp, still, modifier) {
    StillStage(still) { LyricPref.PRESETS[style].let { LyricStill(style, 24, it.align, it.gap, it.scale, Modifier.padding(top = 8.dp)) } }
}

/** 停着不动的歌词：正在唱第二句 */
@Composable internal fun LyricStill(style: Int, size: Int, align: Int, gap: Int, scale: Float, modifier: Modifier = Modifier) {
    val p = c
    val glow = style == 3
    val center = align == 1
    val bar = LyricPref.accentBar && !center
    val soft = UiPref.lyricBlur && Plat.impl.liveBlur
    Column(
        modifier.fillMaxSize().clipToBounds().padding(start = 22.dp, end = LYRIC_END_PAD.dp, top = 8.dp), Arrangement.spacedBy(gap.dp),
        if (center) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        STILL_LYRIC.forEachIndexed { i, line ->
            val band = abs(i - STILL_LINE)
            val far = if (!soft) 0f else if (glow) band.coerceAtMost(4) * .9f else if (band >= 2) 1.2f else 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bar) { Box(Modifier.size(3.dp, (size * 1.15f).dp).background(if (band == 0) p.p else Color.Transparent)); Spacer(Modifier.width(10.dp)) }
                Box(Modifier.graphicsLayer {
                    alpha = if (glow) amllAlpha(band) else lyricAlpha(style, band)
                    val s = if (glow) amllScale(band, scale) else if (band == 0) scale else 1f
                    scaleX = s; scaleY = s; transformOrigin = TransformOrigin(if (center) .5f else 0f, .5f)
                }.then(if (far > 0f) Modifier.blur(far.dp) else Modifier)) {
                    if (glow && band == 0) SweptLine(line.text, size, p.k) else T(line.text, size.toFloat(), p.k, 800, lh = 1.25f)
                }
            }
        }
    }
}

/** 逐字浮光唱到一半的那一句：左边已经亮了，右边还暗着，边上柔和过渡 */
@Composable private fun SweptLine(text: String, size: Int, ink: Color) = BasicText(
    text, maxLines = 1,
    style = TextStyle(
        brush = Brush.horizontalGradient(0f to ink, .5f to ink, .66f to ink.copy(alpha = .32f), 1f to ink.copy(alpha = .32f)),
        fontSize = size.sp, fontWeight = FontWeight(800), fontFamily = Typo.family, lineHeight = (size * 1.32f).sp,
        shadow = Shadow(ink.copy(alpha = .28f), Offset.Zero, 14f),
    ),
)
