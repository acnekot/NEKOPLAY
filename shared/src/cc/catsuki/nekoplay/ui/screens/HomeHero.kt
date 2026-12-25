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
@Composable internal fun FadeCover(url: String, edges: PixelFade.Edges, modifier: Modifier) =
    AsyncImage(img(url, 1080), null, modifier.clipToBounds().pixelFade(url, edges), contentScale = ContentScale.Crop)

/** 往外扩到页边（列表四周留了边距），[top] 是往上再多贴多少 */
private fun Modifier.bleedOut(side: Dp, top: Dp) = layout { m, cons ->
    val s = side.roundToPx(); val t = top.roundToPx()
    val pl = m.measure(Constraints(minWidth = cons.maxWidth + s * 2, maxWidth = cons.maxWidth + s * 2, maxHeight = cons.maxHeight))
    layout(cons.maxWidth, (pl.height - t).coerceAtLeast(0)) { pl.place(-s, -t) }
}

/** 封面裁切铺满时整张封面实际占的那块正方形：和图一样大、居中，会伸到图外面一点。飞进播放页从这里起飞才对得上 */
private fun Modifier.coverSquare() = layout { m, cons ->
    val w = cons.maxWidth; val h = cons.maxHeight; val side = maxOf(w, h)
    val pl = m.measure(Constraints.fixed(side, side))
    layout(w, h) { pl.place((w - side) / 2, (h - side) / 2) }
}

/**
 * 首页「继续收听」选「像素大图」时的样子：封面铺开，手机向下、宽屏向左消失进页面底色，歌名和进度落在已经变稀的那一段或底色上。
 * [first] 是排在最前的那一块，图直接贴到页面顶上。
 */
@Composable internal fun HomeHero(cur: Track, st: PlayState, daily: List<Track>, first: Boolean) {
    val nav = LocalNav.current
    val wide = Screen.wide
    val url = cur.cover ?: return
    val now = st.current != null
    val playDaily: () -> Unit = { if (daily.isNotEmpty()) Ctl.playList(daily, 0, src = QueueSrc.DAILY) }
    val open: () -> Unit = {
        if (now) { SharedHero.capture("now:${cur.id}", url, cur.title, tag = "home"); nav.lyrics = false; nav.player = true } else playDaily()
    }
    Box(Modifier.padding(top = if (first) 0.dp else room.s(32.dp)).bleedOut(room.page, if (first) room.top else 0.dp).then(if (wide) Modifier.height(HERO_WIDE) else Modifier)) {
        val art = if (wide) Modifier.align(Alignment.TopEnd).fillMaxWidth(.6f).fillMaxHeight() else Modifier.fillMaxWidth().height(HERO_PHONE)
        Box(art.press(onClick = open)) {
            FadeCover(url, if (wide) PixelFade.Edges(left = .66f, down = .3f) else PixelFade.Edges(down = .68f), Modifier.matchParentSize())
            Box(Modifier.matchParentSize().coverSquare().heroAnchor(if (now) "now:${cur.id}" else null, url, cur.title, tag = "home", priority = 1, unclipped = true))
        }
        Column(
            if (wide) Modifier.align(Alignment.BottomStart).fillMaxWidth(.38f).padding(start = room.page)
            else Modifier.fillMaxWidth().padding(start = room.page, end = room.page, top = HERO_PHONE - 66.dp),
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
            Row(Modifier.fillMaxWidth()) {
                val label = if (st.playing) "暂停" else if (now) "继续播放" else "播放"
                PrimaryBar(label, if (st.playing) NIcons.pause else NIcons.play, Modifier.weight(1f)) { if (now) Ctl.toggle() else playDaily() }
                Spacer(Modifier.width(8.dp))
                OutlineBtn("打开队列") { if (!now) playDaily(); nav.queue = true }
            }
        }
    }
}
