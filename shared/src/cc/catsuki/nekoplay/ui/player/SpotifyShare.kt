package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 固定打开分享时的歌词，预览和导出使用同一段文字。 */
internal fun spExcerpt(lines: List<LyricLine>, index: Int) =
    lines.asSequence().drop(index.coerceAtLeast(0)).take(3).joinToString("\n") { it.text }

@Composable private fun SpPoster(t: Track, lyrics: String?, brush: Brush, modifier: Modifier) {
    Column(modifier.background(brush).padding(12.dp), verticalArrangement = Arrangement.Center) {
        if (lyrics == null) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(.46f)).padding(9.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(5.dp))) {
                    Cover(t.cover, maxWidth, t.title, border = false)
                }
                Spacer(Modifier.height(10.dp))
                T(t.title, 15, Color.White, 800)
                T(t.artist, 12, Color.White.copy(.8f))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(t.cover, 34.dp, t.title, border = false)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    T(t.title, 13, Color.White, 700)
                    T(t.artist, 11, Color.White.copy(.8f))
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                T(lyrics, 20, Color.White, 800, lines = 9, lh = 1.2f)
            }
        }
        T("NEKOPLAY", 11, Color.White, 800, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable internal fun SpSharePanel(t: Track, top: Dp, bottom: Dp) {
    val p = c
    val sp = LocalSp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val raw by rememberLyricLines(t.id)
    val pos = remember { if (Now.posKnown.value) Now.position.value + LyricOffset.of(t.id) else 0L }
    val excerpt = remember(raw) {
        val lines = spSungLines(raw)
        if (lines.isEmpty()) "" else spExcerpt(lines, Lrc.indexAt(lines, pos))
    }
    val pages = if (excerpt.isBlank()) listOf("歌曲") else listOf("歌曲", "歌词")
    val pager = rememberPagerState { pages.size }
    val song = rememberGraphicsLayer()
    val lyric = rememberGraphicsLayer()
    var theme by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val tint = if (sp.dark) spLyricBg(sp) else androidx.compose.ui.graphics.lerp(sp.top, Color.Black, .54f)
    val brushes = listOf(tint to tint, tint to Color(0xFF101216), Color(0xFF141414) to Color.Black)
        .map { Brush.verticalGradient(listOf(it.first, it.second)) }
    val caption = (if (pager.currentPage == 1) excerpt + "\n" else "") + t.title + " — " + t.artist
    @Suppress("DEPRECATION") val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun export(share: Boolean) {
        if (busy || pager.isScrollInProgress) return
        val layer = if (pager.currentPage == 1) lyric else song
        busy = true
        scope.launch {
            try {
                val image = layer.toImageBitmap()
                if (share) Plat.impl.sharePicture(image, caption)
                else nav.toast = tr("已保存到") + Plat.impl.savePicture(image, "NEKOPLAY-" + System.currentTimeMillis())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                nav.toast = tr("操作失败")
            } finally {
                busy = false
            }
        }
    }
    // 宽屏是居中的一块，手机从底部弹出、铺满宽度
    val wide = Screen.wide
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(.55f))
        .pointerInput(Unit) { detectTapGestures { SpPanel.share = false } }, contentAlignment = if (wide) Alignment.Center else Alignment.BottomCenter) {
        val panelW = if (wide) minOf(maxWidth, 460.dp) else maxWidth
        val width = minOf(panelW * .56f, (maxHeight - top - bottom - (if (wide) 243.dp else 215.dp)) * .5625f, 280.dp).coerceAtLeast(96.dp)
        val inset = (panelW - width) / 2
        val shape = if (wide) RoundedCornerShape(16.dp) else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        val pull = rememberPanelPull(Unit, SpPanel.share) { SpPanel.share = false }
        Column(Modifier.width(panelW).then(if (wide) Modifier else Modifier.panelPull(pull)).clip(shape).background(spCard(sp))
            .pointerInput(Unit) { detectTapGestures { } }.padding(bottom = bottom + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (wide) CloseBtn(Modifier.align(Alignment.End).padding(4.dp)) { SpPanel.share = false }
            else Box(Modifier.fillMaxWidth().height(48.dp)) {
                SpGrip()
                CloseBtn(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) { SpPanel.share = false }
            }
            HorizontalPager(pager, pageSize = PageSize.Fixed(width), contentPadding = PaddingValues(horizontal = inset), pageSpacing = 12.dp) { page ->
                val layer = if (page == 0) song else lyric
                SpPoster(t, if (page == 0) null else excerpt, brushes[theme], Modifier.width(width).aspectRatio(.5625f)
                    .clip(RoundedCornerShape(14.dp)).drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    })
            }
            Row(Modifier.padding(top = 14.dp).width(290.dp).clip(CircleShape).background(p.l2)) {
                pages.forEachIndexed { i, label ->
                    val on = pager.currentPage == i
                    Box(Modifier.weight(1f).height(36.dp).clip(CircleShape).background(if (on) p.k else Color.Transparent)
                        .press { scope.launch { pager.animateScrollToPage(i) } }, contentAlignment = Alignment.Center) {
                        T(tr(label), 13, if (on) spOnK(sp) else p.k, 700)
                    }
                }
            }
            Row {
                brushes.forEachIndexed { i, brush ->
                    Box(Modifier.size(52.dp).press { theme = i }.padding(10.dp).clip(CircleShape).background(brush)
                        .border(2.dp, if (theme == i) p.k else p.l3, CircleShape))
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                SmallBtn(tr("复制文本")) { clipboard.setText(AnnotatedString(caption)); nav.toast = tr("已复制") }
                SmallBtn(tr("保存图片")) { export(false) }
                if (Plat.impl.canSharePicture) SmallBtn(tr("分享")) { export(true) }
            }
        }
    }
}
