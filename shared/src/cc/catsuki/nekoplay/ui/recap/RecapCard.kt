package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 最后一页：和歌词卡片同一套排版、颜色和导出，存下来的就是看到的这张 */
@Composable internal fun CardSlide(r: YearRecap, v: SlideView) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var color by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    fun export(share: Boolean) {
        if (busy) return
        busy = true
        scope.launch { try { exportCard(nav, layer, share, recapShareText(r), "NEKOPLAY_${r.year}_" + System.currentTimeMillis() / 1000) } finally { busy = false } }
    }
    val card: @Composable (Modifier) -> Unit = { m -> CardFit(layer, 340, m) { RecapCardFace(r, color) } }
    val swatches: @Composable () -> Unit = {
        Row { CARD_COLORS[0].forEachIndexed { i, name -> CardSwatch(SolidColor(cardColors(i).bg), tr(name), color == i) { color = i } } }
    }
    val actions: @Composable (Modifier) -> Unit = { m ->
        Row(m, horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
            if (Plat.impl.canSharePicture) {
                OutlineBtn("保存图片", Btn.M, modifier = Modifier.weight(1f)) { export(false) }
                FillBtn("分享", Modifier.weight(1f)) { export(true) }
            } else FillBtn("保存图片", Modifier.weight(1f)) { export(false) }
        }
    }
    if (v.row) Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 10.dp), Arrangement.Center, Alignment.CenterVertically) {
        card(Modifier.weight(1f, fill = false).fillMaxHeight())
        Spacer(Modifier.width(48.dp))
        Column(Modifier.width(300.dp)) {
            Tag("SHARE"); Spacer(Modifier.height(14.dp))
            T(tr("把这一年存成图片"), Fs.HERO, w = 800, lines = 2, lh = 1.3f)
            Spacer(Modifier.height(18.dp)); swatches()
            Spacer(Modifier.height(18.dp)); actions(Modifier.fillMaxWidth())
        }
    } else Column(Modifier.fillMaxSize().padding(horizontal = Sz.PAGE).padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        card(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp))
        Spacer(Modifier.height(8.dp)); swatches()
        Spacer(Modifier.height(8.dp)); actions(Modifier.fillMaxWidth())
    }
}

@Composable private fun Ranks(title: String, names: List<String>, col: CardColors, modifier: Modifier) = Column(modifier) {
    T(tr(title), 11, col.sub, 700)
    Spacer(Modifier.height(4.dp))
    names.forEachIndexed { i, n ->
        Row {
            T("${i + 1}", 13, col.fg, 800, lh = 1.6f, modifier = Modifier.width(16.dp).alignByBaseline())
            T(n, 13, col.fg, if (i == 0) 800 else 600, lh = 1.6f, modifier = Modifier.alignByBaseline())
        }
    }
}

/** 分享图（设计稿宽 340）：没有的项整块不画 */
@Composable internal fun RecapCardFace(r: YearRecap, color: Int) {
    val col = cardColors(color)
    val accent = if (color == 2) Color.White else c.p
    Column(Modifier.fillMaxWidth().background(col.bg).then(if (color == 0) Modifier.border(3.dp, Color(0xFF111111)) else Modifier).padding(22.dp)) {
        PixelDigits("${r.year}", accent)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(tr("年度总结"), 20, col.fg, 800, modifier = Modifier.weight(1f))
            T(spanText(r), 11, col.sub, 600)
        }
        Spacer(Modifier.height(16.dp))
        BigTime(r.total, 50f, accent, col.fg)
        T(listOf(trf("听歌 %s 天", r.activeDays), trf("%s 首歌", r.songCount), trf("%s 位歌手", r.artists.size)).joinToString(" · "), 13, col.fg, 700)
        Spacer(Modifier.height(16.dp))
        YearMap(r, col.fg, accent)
        r.songs.firstOrNull()?.let { s ->
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(s.t.cover, 72.dp, s.t.title, border = false); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    T(tr("最常听的歌"), 11, col.sub, 700)
                    T(s.t.title, 16, col.fg, 800, lines = 2, lh = 1.25f)
                    T("${s.t.artist} · ${trKnown("${s.plays} 次")}", 12, col.sub)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Ranks("常听的歌", r.songs.take(3).map { it.t.title }, col, Modifier.weight(1f))
                if (r.artists.isNotEmpty()) Ranks("常听的歌手", r.artists.take(3).map { it.name }, col, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(col.fg).padding(horizontal = 6.dp, vertical = 2.dp)) { T("NEKOPLAY", 11, col.bg, 900, mono = true, ls = .08f) }
            Spacer(Modifier.weight(1f)); T(tr("本机听歌统计"), 11, col.sub)
        }
    }
}
