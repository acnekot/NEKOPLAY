package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import kotlin.math.roundToInt

// ======================= Spotify 样式播放页的队列面板（从底部弹出，布局见 SpotifyPlayer.kt） =======================
// 「队列」标题；「正在播放」下面是当前这首（强调色）；「接下来播放自 / 正在随机播放」下面是后面的歌，本地可拖动排序，长按移出队列；
// 最下面两个大按钮：随机播放、定时器。点面板外面或把顶上的抓手往下拉收起，往上拉展开。

/** 上滑展开，下滑收起。 */
@Composable internal fun SpHandle(onExpand: () -> Unit = {}, onClose: () -> Unit) {
    val p = c
    Box(Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
        var dy = 0f
        detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = {
            if (dy > 34.dp.toPx()) onClose() else if (dy < -34.dp.toPx()) onExpand()
        }) { ch, delta -> ch.consume(); dy += delta }
    }, contentAlignment = Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(p.l3)) }
}

@Composable internal fun SpSleepMenu(spec: SheetSpec) {
    val nav = LocalNav.current
    val p = c
    val bg = if (p.dark) Color(0xFF202020) else p.sheet
    Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
        .background(bg).pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        SpHandle { nav.sheet = null }
        T(tr("睡眠定时器"), 16, p.k, 700, modifier = Modifier.padding(bottom = 10.dp))
        if (Sleep.active) spec.sub?.let { T(trKnown(it), 13, p.s) }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            spec.items.forEach { item ->
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).press { nav.sheet = null; item.run() }
                    .padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    T(trKnown(item.label), 16, if (item.danger) p.bad else p.k, 600, lines = 2)
                }
            }
        }
    }
}

/** 队列面板里的一行歌：小封面、歌名歌手；current 时歌名用强调色 */
@Composable private fun SpQueueRow(x: Track, st: PlayState, index: Int, local: Boolean, onClick: () -> Unit) {
    val sp = LocalSp.current
    val p = c
    val current = index == st.index
    var dy by remember(st.index, st.queue, local) { mutableFloatStateOf(0f) }
    val nav = LocalNav.current
    val remove: () -> Unit = {
        nav.sheet = SheetSpec(x.title, x.artist, listOf(SheetItem("移出队列", danger = true) {
            val now = Now.state.value
            if (Remote.active.value == null && now.queue === st.queue && index > now.index) Ctl.removeAt(index)
        }))
    }
    Row(Modifier.fillMaxWidth().height(64.dp).zIndex(if (dy == 0f) 0f else 1f)
        .graphicsLayer { translationY = dy }.press(onLong = if (current || !local) null else remove, onClick = onClick)
        .padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(4.dp))) { Cover(x.cover, 48.dp, x.title, border = false) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            T(x.title, 15, if (current) sp.accent else p.k, if (current) 700 else 500)
            T(x.artist, 13, p.s)
        }
        if (current) {
            Box(Modifier.size(44.dp).press { Ctl.toggle() }.padding(5.dp).clip(CircleShape).background(p.k), contentAlignment = Alignment.Center) {
                NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 16.dp, spOnK(sp))
            }
        } else if (local) {
            Box(Modifier.size(44.dp).pointerInput(st.queue, st.index, index) {
                detectVerticalDragGestures(onDragCancel = { dy = 0f }, onDragEnd = {
                    val to = (index + (dy / 64.dp.toPx()).roundToInt()).coerceIn(st.index + 1, st.queue.lastIndex)
                    if (Remote.active.value == null) Engine.moveUpcoming(st.queue, index, to)
                    dy = 0f
                }) { ch, delta ->
                    ch.consume()
                    dy = (dy + delta).coerceIn((st.index + 1 - index) * 64.dp.toPx(), (st.queue.lastIndex - index) * 64.dp.toPx())
                }
            }, contentAlignment = Alignment.Center) { NIcon("s|M4 9h16M4 15h16", 20.dp, p.s) }
        } else IconHit(NIcons.close, 18.dp, p.s) { Ctl.removeAt(index) }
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
    Column(Modifier.weight(1f).height(62.dp).clip(RoundedCornerShape(9.dp)).background(p.l1).press(.96f, true, onClick = onClick),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        NIcon(icon, 22.dp, fg); Spacer(Modifier.height(3.dp)); T(label, 12, fg, 700)
    }
}

@Composable internal fun SpQueuePanel(st: PlayState, top: Dp, bottom: Dp) {
    val nav = LocalNav.current
    val sp = LocalSp.current
    val p = c
    val open = SpPanel.queue
    val a by animateFloatAsState(if (open) 1f else 0f, tween(if (AnimStyle.off) 0 else 260), label = "spQueue")
    if (!open && a <= 0f) return
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (!open) expanded = false }
    val fraction by animateFloatAsState(if (expanded) 1f else .69f, label = "queueHeight")
    BoxWithConstraints(Modifier.zIndex(4f).fillMaxSize()) {
        val d = LocalDensity.current
        val sheetH = (maxHeight - top - 12.dp) * fraction
        val sheetPx = with(d) { sheetH.toPx() }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }.background(Color.Black.copy(alpha = .5f)).pointerInput(Unit) { detectTapGestures { SpPanel.queue = false } })
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetH).graphicsLayer { translationY = (1f - a) * sheetPx }
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(spCard(sp)).pointerInput(Unit) { detectTapGestures { } }) {
            SpHandle(onExpand = { expanded = true }) { SpPanel.queue = false }
            T(tr("队列"), 20, p.k, 800, modifier = Modifier.padding(horizontal = 20.dp))
            val src by QueueHistory.current.collectAsState()
            val srcName = src?.name?.takeIf { !st.fm && QueueHistory.owns(st) }
            val cur = st.current
            val start = (st.index + 1).coerceIn(0, st.queue.size)
            val remote by Remote.active.collectAsState()
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (cur != null) {
                    item(key = "nowHead") { SpQueueHead(tr("正在播放"), srcName) }
                    item(key = "now") { SpQueueRow(cur, st, st.index, false) { Ctl.toggle() } }
                }
                if (start < st.queue.size) item(key = "nextHead") {
                    SpQueueHead(tr(if (st.mode == Mode.SHUFFLE) "正在随机播放" else "接下来播放"))
                }
                items(st.queue.size - start, key = { k -> "${start + k}:${st.queue[start + k].id}" }) { k ->
                    val i = start + k
                    SpQueueRow(st.queue[i], st, i, remote == null) { Ctl.playAt(i) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val shuf = st.mode == Mode.SHUFFLE
                SpBigBtn(NIcons.modeShuffle, tr("随机播放"), shuf) {
                    val m = if (shuf) Mode.LOOP_ALL else Mode.SHUFFLE; Ctl.setMode(m); nav.toast = tr(m.label())
                }
                if (Features.on("sleep")) SpBigBtn(SP_TIMER, if (Sleep.active) Sleep.left() else tr("定时器"), Sleep.active) { sleepSheet(nav) }
            }
            Spacer(Modifier.height(bottom))
        }
    }
}
