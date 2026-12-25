package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

private val HERO_PHONE = 336.dp
private val HERO_WIDE = 320.dp

/** 一张封面当头图：裁切铺满，边缘用像素点消失进页面底色 */
@Composable internal fun FadeCover(url: String, edges: PixelFade.Edges, modifier: Modifier) = Box(modifier.clipToBounds()) {
    AsyncImage(img(url, 1080), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    PixelFadeEdge(url, edges, c.page, Modifier.matchParentSize())
}

/** 往外扩到页边（列表四周留了边距），[top] 是往上再多贴多少 */
private fun Modifier.bleedOut(side: Dp, top: Dp) = layout { m, cons ->
    val s = side.roundToPx(); val t = top.roundToPx()
    val pl = m.measure(Constraints(minWidth = cons.maxWidth + s * 2, maxWidth = cons.maxWidth + s * 2, maxHeight = cons.maxHeight))
    layout(cons.maxWidth, (pl.height - t).coerceAtLeast(0)) { pl.place(-s, -t) }
}

/**
 * 主页「继续听」的头图：封面铺开，手机向下、宽屏向左消失进页面底色，歌名和进度落在已经变稀的那一段或底色上。
 * [first] 是排在最前的那一块，图直接贴到页面顶上。
 */
@Composable internal fun HomeHero(cur: Track, now: Boolean, first: Boolean, onOpen: () -> Unit, buttons: @Composable () -> Unit) {
    val wide = Screen.wide
    val anchor = Modifier.heroAnchor(if (now) "now:${cur.id}" else null, cur.cover, cur.title, tag = "home", priority = 1)
    val url = cur.cover ?: return
    Box(Modifier.padding(top = if (first) 0.dp else 32.dp).bleedOut(Sz.PAGE, if (first) Sz.PAGE_TOP else 0.dp).then(if (wide) Modifier.height(HERO_WIDE) else Modifier)) {
        val art = if (wide) Modifier.align(Alignment.TopEnd).fillMaxWidth(.66f).fillMaxHeight() else Modifier.fillMaxWidth().height(HERO_PHONE)
        Box(art.press(onClick = onOpen)) {
            FadeCover(url, if (wide) PixelFade.Edges(left = .72f, down = .3f) else PixelFade.Edges(down = .68f), Modifier.matchParentSize())
            // 飞进播放页的起点：占一块正方形，自己不画东西
            Box(Modifier.align(Alignment.Center).size(if (wide) HERO_WIDE else HERO_PHONE).then(anchor))
        }
        Column(
            if (wide) Modifier.align(Alignment.BottomStart).fillMaxWidth(.46f).padding(start = Sz.PAGE)
            else Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = Sz.PAGE, top = HERO_PHONE - 66.dp),
        ) {
            Tag("CONTINUE LISTENING")
            Spacer(Modifier.height(10.dp))
            T(cur.title, Fs.HERO, w = 800, lines = 2, lh = 1.15f)
            Spacer(Modifier.height(4.dp)); T(cur.artist, 14, c.s2)
            Spacer(Modifier.height(16.dp))
            if (now) { TimeRow(cur.durationMs); Spacer(Modifier.height(8.dp)); ScrubBar(cur.durationMs, 4.dp, interactive = false) }
            else {
                Row { T("00:00", 12, c.p, mono = true, modifier = Modifier.weight(1f)); T(fmt(cur.durationMs), 12, c.s, mono = true) }
                Spacer(Modifier.height(8.dp)); Box(Modifier.fillMaxWidth().height(4.dp).background(c.l3))
            }
            Spacer(Modifier.height(16.dp))
            buttons()
        }
    }
}
