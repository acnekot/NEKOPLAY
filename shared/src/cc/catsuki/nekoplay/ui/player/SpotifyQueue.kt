package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import cc.catsuki.nekoplay.ui.player.sleepSheet

// ======================= Spotify 样式播放页的队列面板（从底部弹出，布局见 SpotifyPlayer.kt） =======================
// 「队列」标题；「正在播放」下面是当前这首（强调色）；「接下来播放自 / 正在随机播放」下面是后面的歌，右边能移出队列；
// 最下面两个大按钮：随机播放、定时器。点面板外面或把顶上的抓手往下拉收起。

/** 队列面板里的一行歌：小封面、歌名歌手；current 时歌名用强调色 */
@Composable private fun SpQueueRow(x: Track, current: Boolean, onRemove: (() -> Unit)?, onClick: () -> Unit) {
    val sp = LocalSp.current
    val p = c
    Row(Modifier.fillMaxWidth().height(64.dp).press(onClick = onClick).padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(4.dp))) { Cover(x.cover, 48.dp, x.title, border = false) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            T(x.title, 15, if (current) sp.accent else p.k, if (current) 700 else 500)
            T(x.artist, 13, p.s)
        }
        if (onRemove != null) IconHit(NIcons.close, 18.dp, p.s, onRemove)
    }
}

@Composable private fun SpQueueHead(text: String, sub: String? = null) {
    val p = c
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp)) {
        T(text, 15, p.k, 700)
        if (!sub.isNullOrBlank()) T(sub, 13, p.s)
    }
}

/** 底部两个大按钮之一：图标 + 字，开着时用强调色 */
@Composable private fun RowScope.SpBigBtn(icon: String, label: String, on: Boolean, onClick: () -> Unit) {
    val sp = LocalSp.current
    val p = c
    val fg = if (on) sp.accent else p.k
    Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(p.l1).press(.96f, true, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        NIcon(icon, 18.dp, fg); Spacer(Modifier.width(8.dp)); T(label, 14, fg, 700)
    }
}

@Composable internal fun SpQueuePanel(st: PlayState, top: Dp, bottom: Dp) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val open = SpPanel.queue
    val a by animateFloatAsState(if (open) 1f else 0f, tween(if (AnimStyle.off) 0 else 260), label = "spQueue")
    if (!open && a <= 0f) return
    var dragY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) { if (open) dragY = 0f }
    BoxWithConstraints(Modifier.zIndex(4f).fillMaxSize()) {
        val d = LocalDensity.current
        val sheetH = maxHeight - top - 24.dp
        val sheetPx = with(d) { sheetH.toPx() }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }.background(Color.Black.copy(alpha = .5f)).pointerInput(Unit) { detectTapGestures { SpPanel.queue = false } })
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetH).graphicsLayer { translationY = (1f - a) * sheetPx + dragY }
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(spCard(sp)).pointerInput(Unit) { detectTapGestures { } }) {
            // 抓手：往下拉跟手，拉过 80dp 松手收起
            Box(Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
                detectVerticalDragGestures(onDragEnd = { if (dragY > 80.dp.toPx()) SpPanel.queue = false else dragY = 0f }, onDragCancel = { dragY = 0f }) { ch, dy ->
                    ch.consume(); dragY = (dragY + dy).coerceAtLeast(0f)
                }
            }, contentAlignment = Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(p.l3)) }
            T(tr("队列"), 20, p.k, 800, modifier = Modifier.padding(horizontal = 20.dp))
            val src by QueueHistory.current.collectAsState()
            val srcName = src?.name?.takeIf { !st.fm && QueueHistory.owns(st) }
            val cur = st.current
            val upcoming = remember(st.queue, st.index) { (st.index + 1 until st.queue.size).map { it to st.queue[it] } }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (cur != null) {
                    item(key = "nowHead") { SpQueueHead(tr("正在播放"), srcName) }
                    item(key = "now") { SpQueueRow(cur, true, null) { SpPanel.queue = false } }
                }
                if (upcoming.isNotEmpty()) item(key = "nextHead") {
                    SpQueueHead(tr(if (st.mode == Mode.SHUFFLE) "正在随机播放" else "接下来播放"))
                }
                items(upcoming, key = { (i, x) -> "$i:${x.id}" }) { (i, x) -> SpQueueRow(x, false, { Ctl.removeAt(i) }) { Ctl.playAt(i) } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val shuf = st.mode == Mode.SHUFFLE
                SpBigBtn(NIcons.modeShuffle, tr("随机播放"), shuf) {
                    val m = if (shuf) Mode.LOOP_ALL else Mode.SHUFFLE; Ctl.setMode(m); nav.toast = tr(m.label())
                }
                if (Features.on("sleep")) SpBigBtn(NIcons.moon, if (Sleep.active) Sleep.left() else tr("定时器"), Sleep.active) { sleepSheet(nav) }
            }
            Spacer(Modifier.height(bottom))
        }
    }
}
