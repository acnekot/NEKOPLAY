package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import cc.catsuki.nekoplay.ui.player.sleepSheet

// ======================= Spotify 样式播放页的队列面板（从底部弹出，布局见 SpotifyPlayer.kt） =======================
// 「队列」标题；「正在播放」下面是当前这首（强调色）；「接下来播放自 / 正在随机播放」下面是后面的歌；能做的事和别的队列一样（QueueKit.kt）。
// 最下面两个大按钮：随机播放、定时关闭。点面板外面、右上角 × 或往下拉收起，把标题往上拉展开。

/** 圆角面板顶上的抓手；拖动由整块面板认（PanelPull.kt） */
@Composable internal fun SpGrip(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(c.l3)) }

@Composable internal fun SpSleepMenu(spec: SheetSpec, pull: PanelPull) {
    val nav = LocalNav.current
    val p = c
    val bg = if (p.dark) Color(0xFF202020) else p.sheet
    Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).panelPull(pull).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
        .background(bg).pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        SpGrip()
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(trKnown(spec.title), 20, p.k, 800)
                if (Sleep.active) spec.sub?.let { T(trKnown(it), 13, p.s) }
            }
            CloseBtn { nav.sheet = null }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            spec.items.forEach { item ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { if (item.on) selected = true }.press { nav.sheet = null; item.run() }
                    .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(trKnown(item.label), 16, when { item.danger -> p.bad; item.on -> p.p; else -> p.k }, 600, lines = 2, modifier = Modifier.weight(1f))
                    if (item.on) CheckMark()
                }
            }
        }
    }
}

/** 队列面板里的一行歌：小封面、歌名歌手；current 时歌名用强调色 */
@Composable private fun SpQueueRow(x: Track, st: PlayState, index: Int, kit: QueueKit, onClick: () -> Unit) {
    val sp = LocalSp.current
    val p = c
    val current = index == st.index
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().height(64.dp).press(onLong = { queueTrackMenu(nav, index, x, current, kit) }, onClick = onClick)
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
        } else QueueTail(kit, index, x, false)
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
    val sp = LocalSp.current
    val p = c
    val open = SpPanel.queue
    val a by animateFloatAsState(if (open) 1f else 0f, Motion.standard(), label = "spQueue")
    if (!open && a <= 0f) return
    val pull = rememberPanelPull(Unit, open, expandable = true) { SpPanel.queue = false }
    val fraction by animateFloatAsState(if (pull.expanded) 1f else .69f, Motion.standard(), label = "queueHeight")
    BoxWithConstraints(Modifier.zIndex(4f).fillMaxSize()) {
        val d = LocalDensity.current
        val sheetH = (maxHeight - top - 12.dp) * fraction
        val sheetPx = with(d) { sheetH.toPx() }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }.background(Color.Black.copy(alpha = .5f)).pointerInput(Unit) { detectTapGestures { SpPanel.queue = false } })
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetH).graphicsLayer { translationY = (1f - a) * sheetPx }
            .panelPull(pull).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(spCard(sp)).pointerInput(Unit) { detectTapGestures { } }) {
            SpGrip()
            val ls = rememberLazyListState()
            val kit = rememberQueueKit(st, ls, st.index + 1)
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                T(tr("队列"), 20, p.k, 800, modifier = Modifier.weight(1f))
                QueueHeadTools(kit, st, playerSource(st)?.displayName() ?: tr("播放列表"))
                CloseBtn { SpPanel.queue = false }
            }
            SpQueueBody(st, ls, kit)
            Spacer(Modifier.height(bottom))
        }
    }
}

/** 队列面板标题以下的内容：正在播放、接下来播放和底下两个大按钮；手机的弹出面板和宽屏右边那块共用 */
@Composable internal fun ColumnScope.SpQueueBody(st: PlayState, ls: LazyListState, kit: QueueKit) {
    val nav = LocalNav.current
    val srcName = playerSource(st)?.displayName()
    val cur = st.current
    val start = (st.index + 1).coerceIn(0, st.queue.size)
    val bg = spCard(LocalSp.current)
    val tabs = rememberQueueTabs()
    QueueSwitch(tabs, st, 20.dp)
    if (!tabs.plain) { QueueSlotView(tabs, st, bg, Modifier.weight(1f), 20.dp, round = true); return }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().dragSort(kit.sort), ls, contentPadding = PaddingValues(bottom = LOCATE_CLEARANCE)) {
            if (cur != null) {
                item(key = "nowHead") { SpQueueHead(tr("正在播放"), srcName) }
                item(key = "now") { SpQueueRow(cur, st, st.index, kit) { Ctl.toggle() } }
            }
            if (start < st.queue.size) item(key = "nextHead") {
                SpQueueHead(tr(if (st.mode == Mode.SHUFFLE) "正在随机播放" else "接下来播放"))
            }
            sortItems(kit.sort, kit.keys, start..st.queue.lastIndex, bg = bg) { _, i -> SpQueueRow(st.queue[i], st, i, kit) { Ctl.playAt(i) } }
        }
        // 正在播放的这首固定在第二格，往下翻远了点一下回来
        LocateBtn(ls, kit.locate(if (cur != null) 1 else -1), end = 10.dp, round = true)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val shuf = st.mode == Mode.SHUFFLE
        SpBigBtn(NIcons.modeShuffle, tr("随机播放"), shuf) {
            val m = if (shuf) Mode.LOOP_ALL else Mode.SHUFFLE; Ctl.setMode(m); nav.toast = tr(m.label())
        }
        if (Features.on("sleep")) SpBigBtn(SP_TIMER, if (Sleep.active) Sleep.left() else tr("定时关闭"), Sleep.active) { sleepSheet(nav) }
    }
}
