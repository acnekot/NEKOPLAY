package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ======================= 歌词分享 =======================
// 曲目菜单、播放页按钮、顶栏右上角、Spotify 样式最下面那行，打开的都是这一块（nav.share）。
// 上面是卡片的样子，下面勾歌词（宽屏左右摆），最底下复制文本、保存图片、系统分享。

/** 最多勾几句 */
internal const val SHARE_MAX = 8

/** 卡片的两种样子：NEKOPLAY 是自己的卡片，高度跟着内容；Spotify 是 9:16 的竖版海报 */
internal val CARD_STYLES = listOf("NEKOPLAY", "Spotify")
internal val CARD_COLORS = listOf(listOf("浅色", "深色", "主色"), listOf("主色", "渐变", "深色"))

/** 导出图片的宽度（px）。卡片一直按这个宽度排版，预览只是缩小了画，所以存下来的图在哪种屏幕上都一样 */
internal const val CARD_PX = 1080

/** 默认勾上正在唱的那句起的三句；开头的作词作曲不算，没在播的歌从第一句开始 */
internal fun sharePicks(all: List<LyricLine>, pos: Long): List<Int> {
    val sung = all.indices.filter { spCreditOf(all[it].text) == null }
    if (sung.isEmpty()) return emptyList()
    return sung.drop(sung.indexOfLast { all[it].t <= pos }.coerceAtLeast(0)).take(3)
}

/** 复制和分享时带的文字，和卡片上的一样 */
internal fun shareText(t: Track, picked: List<LyricLine>, withTr: Boolean): String =
    (picked.flatMap { listOfNotNull(it.text, it.tr.takeIf { withTr }) } + "${t.title} — ${t.artist}").joinToString("\n")

/** 存下来的文件名：歌名里的斜杠、问号这类换掉，不然有的系统存不进去 */
internal fun shareFileName(t: Track, sec: Long): String = "NEKOPLAY_" + t.title.take(20).replace(Regex("""[\\/:*?"<>|]"""), "_") + "_" + sec

/** 把录在 [layer] 里的卡片交给系统分享，或者存成图片 [name] 并提示存到哪 */
internal suspend fun exportCard(nav: Nav, layer: GraphicsLayer, share: Boolean, text: String, name: String) {
    try {
        val img = layer.toImageBitmap()
        if (share) Plat.impl.sharePicture(img, text)
        else nav.toast = tr("已保存到") + " " + withContext(Dispatchers.IO) { Plat.impl.savePicture(img, name) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        nav.toast = "操作失败"
    }
}

/** 手机从底部滑上来，宽屏在中间弹出 */
@Composable fun SharePanel(wide: Boolean) {
    val nav = LocalNav.current
    var last by remember { mutableStateOf<Track?>(null) }
    nav.share?.let { last = it }
    val open = nav.share != null
    val close = { nav.share = null }
    AnimatedVisibility(open, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(0x80000000)).pointerInput(Unit) { detectTapGestures { close() } })
    }
    AnimatedVisibility(open, Modifier.fillMaxSize(),
        enter = if (wide) fadeIn(Motion.standard()) + scaleIn(Motion.standard(), .96f) else slideInVertically(sp) { it },
        exit = if (wide) fadeOut(Motion.quick()) else slideOutVertically(sp) { it }) {
        val t = last ?: return@AnimatedVisibility
        val pull = rememberPanelPull(Unit, open, close = close)
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = if (wide) Alignment.Center else Alignment.BottomCenter) {
            // 手机横过来高度不够上下摆，和宽屏一样左右摆
            val row = wide || maxWidth > maxHeight
            val size = if (wide) Modifier.width(minOf(maxWidth - 48.dp, 860.dp)).height(minOf(maxHeight - 48.dp, 640.dp))
                else Modifier.fillMaxWidth().height(maxHeight * .92f).panelPull(pull)
            Column(size.background(c.sheet).then(if (wide) Modifier.nb(1.dp, c.k) else Modifier).topLine().pointerInput(Unit) { detectTapGestures { } }) {
                if (!wide) PanelGrip()
                key(t.id) { ShareBody(t, row, close) }
                Spacer(Modifier.height(12.dp))
                if (!wide) Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

@Composable private fun ColumnScope.ShareBody(t: Track, row: Boolean, close: () -> Unit) {
    val nav = LocalNav.current
    val lines by rememberLyricLines(t.id)
    val all = remember(lines) { lines.orEmpty().filter { it.text.isNotBlank() } }
    // 从曲目菜单打开的不一定是正在播的那首；打开以后切了歌，位置也不跟着变
    val pos = remember { if (Now.state.value.current?.id == t.id && Now.posKnown.value) Now.position.value + LyricOffset.of(t.id) else 0L }
    val first = remember(all.size) { sharePicks(all, pos) }
    val sel = remember(all.size) { mutableStateListOf<Int>().apply { addAll(first) } }
    // 只放歌曲信息：自己选的，或者这首歌根本没有歌词
    var songOnly by remember { mutableStateOf(false) }
    val song = songOnly || (lines != null && all.isEmpty())
    var style by remember { mutableIntStateOf(if (PlayerLayout.spotify) 1 else 0) }
    val colors = remember { mutableStateListOf(0, 0) }
    var withTr by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val picked = if (song) emptyList() else sel.sorted().mapNotNull { all.getOrNull(it) }
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION") val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val text = shareText(t, picked, withTr)
    val posters = posterBrushes(t.cover)

    fun export(share: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try { exportCard(nav, layer, share, text, shareFileName(t, System.currentTimeMillis() / 1000)) } finally { busy = false }
        }
    }

    val title: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            T(tr("歌词卡片"), 17, w = 800, modifier = Modifier.weight(1f))
            CloseBtn(onClick = close)
        }
    }
    val card: @Composable (Modifier) -> Unit = { m ->
        CardFit(layer, if (style == 0) 340 else 232, m) {
            if (style == 0) LyricCardFace(t, picked, colors[0], withTr) else LyricPoster(t, picked, posters[colors[1]], withTr)
        }
    }
    val options: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (all.isNotEmpty()) ChipBtn("歌词", !song) { songOnly = false }
                ChipBtn("歌曲", song) { songOnly = true }
                Spacer(Modifier.weight(1f))
                if (lines != null && all.isEmpty()) StatusText("NO LYRICS")
                if (!song && all.any { it.tr != null }) ChipBtn("翻译", withTr) { withTr = !withTr }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CARD_STYLES.forEachIndexed { i, s -> ChipBtn(s, style == i) { style = i } }
                Spacer(Modifier.weight(1f))
                val fills = if (style == 0) (0..2).map { SolidColor(cardColors(it).bg) } else posters
                Row { fills.forEachIndexed { i, b -> CardSwatch(b, tr(CARD_COLORS[style][i]), colors[style] == i) { colors[style] = i } } }
            }
        }
    }
    val list: @Composable (Modifier) -> Unit = { m ->
        if (all.isEmpty()) StatusText("LOADING", m.padding(Sz.PAGE))
        else ShareLines(all, sel, first.firstOrNull() ?: 0, m)
    }
    val actions: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
            val each = Modifier.weight(1f)
            OutlineBtn("复制文本", Btn.M, modifier = each) { clipboard.setText(AnnotatedString(text)); nav.toast = tr("已复制") }
            if (Messages.canShare(t.id)) OutlineBtn("私信", Btn.M, modifier = each) { dmShare(nav, DmCard.Song(t), "${t.title} · ${t.artist}") }
            if (Plat.impl.canSharePicture) {
                OutlineBtn("保存图片", Btn.M, modifier = each) { export(false) }
                FillBtn("分享", each) { export(true) }
            } else FillBtn("保存图片", each) { export(false) }
        }
    }

    if (row) Row(Modifier.fillMaxWidth().weight(1f)) {
        card(Modifier.weight(1f).fillMaxHeight().padding(Sz.PAGE))
        Column(Modifier.width(380.dp).fillMaxHeight()) {
            title(); options()
            if (song) Spacer(Modifier.weight(1f)) else list(Modifier.weight(1f).fillMaxWidth())
            actions()
        }
    } else {
        title()
        // 只放歌曲信息时不用勾歌词，位置都给卡片
        card(Modifier.weight(if (song) 1f else .46f).fillMaxWidth().padding(horizontal = Sz.PAGE, vertical = 4.dp))
        options()
        if (!song) list(Modifier.weight(.54f).fillMaxWidth())
        actions()
    }
}

/** 勾歌词的列表，打开时停在默认勾上的那几句 */
@Composable private fun ShareLines(all: List<LyricLine>, sel: MutableList<Int>, from: Int, modifier: Modifier) {
    val nav = LocalNav.current
    val p = c
    val state = rememberLazyListState((from - 1).coerceAtLeast(0))
    LazyColumn(modifier, state, contentPadding = PaddingValues(horizontal = Sz.PAGE)) {
        itemsIndexed(all, key = { i, _ -> i }) { i, l ->
            val on = i in sel
            Row(Modifier.fillMaxWidth().semantics { selected = on }.press(haptic = true, hover = Hov.ROW) {
                if (on) sel -= i else if (sel.size < SHARE_MAX) sel += i else nav.toast = "最多 8 句"
            }.bottomLine().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp).background(if (on) p.p else Color.Transparent).border(1.dp, if (on) p.p else p.s), contentAlignment = Alignment.Center) {
                    if (on) NIcon(NIcons.check, 12.dp, Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    T(l.text, 15, if (on) p.k else p.s, if (on) 700 else 400, lines = 3)
                    if (l.tr != null) T(l.tr, 12, p.s, lines = 2)
                }
            }
        }
    }
}

/** 卡片颜色的小圆块；选中的外面套一圈，中间留条缝，和圆块颜色接近时也看得出来 */
@Composable internal fun CardSwatch(fill: Brush, name: String, on: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(36.dp).semantics { contentDescription = name; selected = on }.press(haptic = true, onClick = onClick).padding(4.dp)
        .then(if (on) Modifier.border(2.dp, c.k, CircleShape) else Modifier).padding(5.dp).clip(CircleShape).background(fill).border(1.dp, c.l3, CircleShape))

/** 按 [CARD_PX] 宽排版（设计稿宽 [w]dp），整块缩小到放得下，画的同时录进 [layer]，导出的就是没缩小的那张 */
@Composable internal fun CardFit(layer: GraphicsLayer, w: Int, modifier: Modifier, content: @Composable () -> Unit) =
    Box(modifier, contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalDensity provides Density(CARD_PX / w.toFloat(), 1f)) {
            Box(Modifier.layout { m, cs ->
                val pl = m.measure(Constraints(minWidth = CARD_PX, maxWidth = CARD_PX))
                val k = minOf(cs.maxWidth / pl.width.toFloat(), cs.maxHeight / pl.height.toFloat(), 1f)
                layout((pl.width * k).roundToInt(), (pl.height * k).roundToInt()) {
                    pl.placeWithLayer(0, 0) { scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0f) }
                }
            }.drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }) { content() }
        }
    }

internal class CardColors(val bg: Color, val fg: Color, val sub: Color)

@Composable internal fun cardColors(i: Int): CardColors = when (i) {
    1 -> CardColors(Color(0xFF16181D), Color(0xFFF2F2F2), Color(0xFF9AA0A8))
    2 -> CardColors(c.p, Color.White, Color.White.copy(alpha = .75f))
    else -> CardColors(Color(0xFFF4F2EC), Color(0xFF111111), Color(0xFF5A5F66))
}

/** NEKOPLAY 卡片。picked 为空（没勾歌词、或这首歌没歌词）时整块歌词区收起，只留封面、歌名、歌手和底部标识 */
@Composable internal fun LyricCardFace(t: Track, picked: List<LyricLine>, color: Int, withTr: Boolean) {
    val col = cardColors(color)
    val bg = col.bg; val fg = col.fg; val sub = col.sub
    Column(Modifier.fillMaxWidth().background(bg).then(if (color == 0) Modifier.border(3.dp, Color(0xFF111111)) else Modifier).padding(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cover(t.cover, 56.dp, t.title); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { T(t.title, 16, fg, 800, lines = 2); T(t.artist, 12, sub, lines = 1) }
        }
        Spacer(Modifier.height(20.dp))
        if (picked.isNotEmpty()) {
            Box(Modifier.width(28.dp).height(4.dp).background(if (color == 2) Color.White else c.p))
            Spacer(Modifier.height(14.dp))
            picked.forEach { l ->
                T(l.text, 20, fg, 800, lines = 4, lh = 1.35f)
                if (withTr && l.tr != null) T(l.tr, 13, sub, lines = 3, lh = 1.4f)
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(fg).padding(horizontal = 6.dp, vertical = 2.dp)) { T("NEKOPLAY", 11, bg, 900, mono = true, ls = .08f) }
            Spacer(Modifier.weight(1f)); T(t.album, 11, sub, lines = 1, modifier = Modifier.widthIn(max = 200.dp))
        }
    }
}

/** 海报的三种底色：封面主色、主色往下变黑、黑。海报上的字一律是白的，所以不跟着应用的深浅色变 */
@Composable private fun posterBrushes(cover: String?): List<Brush> {
    var seed by remember(cover) { mutableStateOf<Int?>(null) }
    LaunchedEffect(cover, Monet.algo) { seed = cover?.let { Monet.fromCover(it) } }
    return remember(seed) {
        val tint = seed?.let { Color(ColorPick.tone(it, .37, 1.35, maxC = .16)) } ?: lerp(Color(0xFF3A3A3A), Color.White, .14f)
        listOf(tint to tint, tint to Color(0xFF101216), Color(0xFF141414) to Color.Black).map { Brush.verticalGradient(listOf(it.first, it.second)) }
    }
}

/** Spotify 样式的竖版海报；picked 为空时放整张封面 */
@Composable internal fun LyricPoster(t: Track, picked: List<LyricLine>, brush: Brush, withTr: Boolean) =
    Column(Modifier.fillMaxWidth().aspectRatio(.5625f).background(brush).padding(12.dp), verticalArrangement = Arrangement.Center) {
        val sub = Color.White.copy(.8f)
        if (picked.isEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(.46f)).padding(9.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(5.dp))) { Cover(t.cover, maxWidth, t.title, border = false) }
                Spacer(Modifier.height(10.dp))
                T(t.title, 15, Color.White, 800)
                T(t.artist, 12, sub)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(t.cover, 34.dp, t.title, border = false)
                Column(Modifier.weight(1f).padding(start = 8.dp)) { T(t.title, 13, Color.White, 700); T(t.artist, 11, sub) }
            }
            PosterLines(picked, withTr, Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp).clipToBounds())
        }
        T("NEKOPLAY", 11, Color.White, 800, modifier = Modifier.padding(top = 12.dp))
    }

/** 海报高度是定死的：句子多、句子长时整体把字缩小，直到放得下 */
@Composable private fun PosterLines(picked: List<LyricLine>, withTr: Boolean, modifier: Modifier) = SubcomposeLayout(modifier) { cs ->
    var k = 1f
    var pl = subcompose(k) { PosterText(picked, withTr, k) }.first().measure(Constraints(maxWidth = cs.maxWidth))
    while (pl.height > cs.maxHeight && k > .42f) {
        k -= .08f
        val at = k
        pl = subcompose(at) { PosterText(picked, withTr, at) }.first().measure(Constraints(maxWidth = cs.maxWidth))
    }
    layout(cs.maxWidth, cs.maxHeight) { pl.place(0, ((cs.maxHeight - pl.height) / 2).coerceAtLeast(0)) }
}

@Composable private fun PosterText(picked: List<LyricLine>, withTr: Boolean, k: Float) = Column {
    val hasTr = withTr && picked.any { it.tr != null }
    picked.forEachIndexed { i, l ->
        if (hasTr && i > 0) Spacer(Modifier.height(7.dp * k))
        T(l.text, 20f * k, Color.White, 800, lines = 4, lh = 1.2f)
        if (withTr && l.tr != null) T(l.tr, 12.5f * k, Color.White.copy(.78f), 500, lines = 3, lh = 1.3f)
    }
}
