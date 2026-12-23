package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.downloadSheet

// ======================= 播放列表：当前播放 / 历史播放（#106） =======================

@Composable fun QueueSheet(startTab: Int = 0) {
    val nav = LocalNav.current
    val p = c
    AnimatedVisibility(nav.queue, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(0x80000000)).pointerInput(Unit) { detectTapGestures { nav.queue = false } })
    }
    AnimatedVisibility(nav.queue, Modifier.fillMaxSize(), enter = slideInVertically(sp) { it }, exit = slideOutVertically(sp) { it }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            val st by Now.state.collectAsState()
            var tab by remember { mutableIntStateOf(startTab) }
            Column(Modifier.fillMaxWidth().fillMaxHeight(.75f).background(p.sheet).drawBehind { if (!Look.flat) drawRect(p.k, size = Size(size.width, 3.dp.toPx())) }
                .pointerInput(Unit) { detectTapGestures { } }) {
                Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 8.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChipBtn(tr("当前播放") + " ${st.queue.size}", tab == 0) { tab = 0 }
                    ChipBtn("历史播放", tab == 1) { tab = 1 }
                    Spacer(Modifier.weight(1f))
                    IconHit(NIcons.close) { nav.queue = false }
                }
                if (tab == 0) CurrentQueue(st) else HistoryQueue { tab = 0 }
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

/** 出对比图用：0 纯图标，1 轻文字，2 小方块，-1 旧样式 */
internal var queueBarStyle = 0

/** 一排工具：左边插槽，右边下载全部 / 存为歌单，最后是额外按钮 */
@Composable private fun QueueTools(tracks: List<Track>, name: String, lead: @Composable RowScope.() -> Unit = {}, pre: @Composable RowScope.() -> Unit = {}, tail: @Composable RowScope.() -> Unit = {}) {
    val nav = LocalNav.current
    val dl = Features.on("dl") && tracks.any { !it.local }
    Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { lead() }
        pre()
        when (queueBarStyle) {
            -1 -> {
                if (dl) IconHit(NIcons.download, 18.dp) { downloadSheet(nav, tracks.filter { !it.local }) }
                if (tracks.isNotEmpty()) IconHit(NIcons.plus, 18.dp) { saveAsPlaylist(nav, tracks, name) }
            }
            1 -> {
                if (dl) BarText("下载", NIcons.download) { downloadSheet(nav, tracks.filter { !it.local }) }
                if (tracks.isNotEmpty()) BarText("存为歌单", NIcons.plus) { saveAsPlaylist(nav, tracks, name) }
            }
            2 -> {
                if (dl) BarSquare(NIcons.download) { downloadSheet(nav, tracks.filter { !it.local }) }
                if (tracks.isNotEmpty()) BarSquare(NIcons.plus) { saveAsPlaylist(nav, tracks, name) }
            }
            else -> {
                if (dl) BarIcon(NIcons.download) { downloadSheet(nav, tracks.filter { !it.local }) }
                if (tracks.isNotEmpty()) BarIcon(NIcons.plus) { saveAsPlaylist(nav, tracks, name) }
            }
        }
        tail()
    }
}

/** 工具条图标：一样大、一样的次要色；on 时主色，下面点一个小点 */
@Composable private fun BarIcon(icon: String, on: Boolean = false, onClick: () -> Unit) {
    val p = c
    val col by androidx.compose.animation.animateColorAsState(if (on) p.p else p.s, Motion.standard(), label = "barIcon")
    Box(Modifier.size(Sz.HIT).press(onClick = onClick), contentAlignment = Alignment.Center) {
        NIcon(icon, 20.dp, col)
        if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(4.dp).background(p.p, androidx.compose.foundation.shape.CircleShape))
    }
}

@Composable private fun BarText(text: String, icon: String, on: Boolean = false, onClick: () -> Unit) {
    val p = c
    val col = if (on) p.p else p.s
    Row(Modifier.heightIn(min = Sz.HIT).press(onClick = onClick).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        NIcon(icon, 15.dp, col); Spacer(Modifier.width(4.dp)); T(tr(text), Fs.SUB, col, if (on) 700 else 500, lines = 1)
    }
}

@Composable private fun BarSquare(icon: String, on: Boolean = false, onClick: () -> Unit) {
    val p = c
    Box(Modifier.size(Sz.HIT).press(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(32.dp).then(if (on) Modifier.background(p.p) else Modifier.nbf(1.dp, p.l3)), contentAlignment = Alignment.Center) {
            NIcon(icon, 17.dp, if (on) Color.White else p.k)
        }
    }
}

/** 把整张列表存成本地歌单（不同音源的歌也能放在一起） */
internal fun saveAsPlaylist(nav: Nav, tracks: List<Track>, name: String) {
    if (tracks.isEmpty()) return
    nav.input = InputSpec("存为本地歌单", name) { n ->
        val l = LocalLib.create(n.ifBlank { name }); LocalLib.add(l.id, tracks)
        nav.toast = tr("已存为本地歌单") + " · ${l.name}"
    }
}

@Composable private fun ColumnScope.CurrentQueue(st: PlayState) {
    val nav = LocalNav.current
    val p = c
    val ls = rememberLazyListState((st.index - 2).coerceAtLeast(0))
    val src by QueueHistory.current.collectAsState()
    // FM、心动模式、远程控制、识曲这类没记来源的队列不是从某个页面来的，不显示「来源」
    val showSrc = src?.page() != null && !st.fm && st.mode != Mode.HEARTBEAT && !Now.remote && QueueHistory.owns(st)
    val hbOn = st.mode == Mode.HEARTBEAT
    QueueTools(st.queue, src?.name ?: tr("播放列表"), lead = {
        if (queueBarStyle == -1 && (hbOn || (!Now.remote && Heartbeat.available(st.current))))
            SmallBtn("心动模式", icon = NIcons.modeHeart, on = hbOn) { Ctl.setMode(if (hbOn) Mode.LOOP_ALL else Mode.HEARTBEAT); nav.toast = tr(if (hbOn) "列表循环" else "心动模式") }
        if (queueBarStyle == 1 && (hbOn || (!Now.remote && Heartbeat.available(st.current))))
            BarText("心动模式", NIcons.modeHeart, hbOn) { Ctl.setMode(if (hbOn) Mode.LOOP_ALL else Mode.HEARTBEAT); nav.toast = tr(if (hbOn) "列表循环" else "心动模式") }
        // 队列来源：「专辑：xxx ›」，点了回到那一页
        if (showSrc) src?.let { s ->
            Row(Modifier.weight(1f, fill = false).heightIn(min = Sz.HIT).press { s.page()?.let { pg -> nav.queue = false; nav.player = false; nav.push(pg) } }
                .padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                T(trKnown(s.label()), Fs.SUB, p.s, modifier = Modifier.weight(1f, fill = false))
                NIcon(NIcons.chevronRight, 14.dp, p.s)
            }
        }
    }, pre = {
        val hbShow = hbOn || (!Now.remote && Heartbeat.available(st.current))
        val toggleHb = { Ctl.setMode(if (hbOn) Mode.LOOP_ALL else Mode.HEARTBEAT); nav.toast = tr(if (hbOn) "列表循环" else "心动模式") }
        if (hbShow) when (queueBarStyle) { 0 -> BarIcon(NIcons.modeHeart, hbOn, toggleHb); 2 -> BarSquare(NIcons.modeHeart, hbOn, toggleHb); else -> {} }
    }) {
        val clear = { Ctl.clearUpcoming(); nav.toast = tr("已清空待播") }
        when (queueBarStyle) {
            -1 -> if (st.queue.size > 1) { LinkBtn("清空待播") { Ctl.clearUpcoming() }; Spacer(Modifier.width(10.dp)) }
            1 -> if (st.queue.size > 1) BarText("清空待播", NIcons.queueClear, onClick = clear)
            2 -> if (st.queue.size > 1) BarSquare(NIcons.queueClear, onClick = clear)
            else -> if (st.queue.size > 1) BarIcon(NIcons.queueClear, onClick = clear)
        }
    }
    val rec by Heartbeat.recommended.collectAsState()
    val info by Engine.info.collectAsState()
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (Look.flat) Color.Transparent else p.l2))
    if (st.queue.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { StatusText("EMPTY") }
        return
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        // 底部多留出定位按钮的高度，翻到最后一首时它不会压住时长和删除键
        LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = PaddingValues(start = Sz.PAGE, end = 6.dp, bottom = LOCATE_CLEARANCE)) {
            itemsIndexed(st.queue, key = { i, t -> rowKey(i, t.id) }, contentType = { _, _ -> "queue" }) { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val cur = i == st.index
                    val tag = (if (cur && st.format.isNotEmpty()) AudioQuality.shortLabel(st, info, Engine.quality) else null) ?: (if (hbOn && t.id in rec) tr("荐") else null)
                    Box(Modifier.weight(1f)) { TrackRow(t, cur, tag) { Ctl.playAt(i) } }
                    IconHit(NIcons.close, Sz.ICON_ROW, p.s) { Ctl.removeAt(i) }
                }
            }
        }
        // 定位按钮对齐行尾的删除键那一列，不盖住时长
        LocateBtn(ls, st.index, end = 6.dp)
    }
}

@Composable private fun ColumnScope.HistoryQueue(onPlayed: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val list by QueueHistory.entries.collectAsState()
    LaunchedEffect(Unit) { QueueHistory.ensureLoaded() }
    if (list.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { StatusText("NO HISTORY") }
        return
    }
    var selKey by remember { mutableStateOf(list.first().src.key) }
    val sel = list.firstOrNull { it.src.key == selKey } ?: list.first()
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentPadding = PaddingValues(horizontal = Sz.PAGE), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // 第一次点选中这张列表看它的歌；已经选中的再点一下，跳到对应的歌单 / 专辑页
        itemsIndexed(list, key = { _, e -> e.src.key }) { _, e ->
            HistoryCard(e, e.src.key == sel.src.key) { openHistory(nav, e, e.src.key == sel.src.key) { selKey = e.src.key } }
        }
    }
    QueueTools(sel.tracks, sel.src.name, lead = { T(tr("全部歌曲") + " ${sel.tracks.size}", Fs.SUB, p.k, 700) }) {
        val del = { QueueHistory.remove(sel.src.key) }
        when (queueBarStyle) { -1 -> IconHit(NIcons.trash, 18.dp, onClick = del); 1 -> BarText("删除", NIcons.trash, onClick = del); 2 -> BarSquare(NIcons.trash, onClick = del); else -> BarIcon(NIcons.trash, onClick = del) }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (Look.flat) Color.Transparent else p.l2))
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = Sz.PAGE, end = Sz.PAGE, bottom = 12.dp)) {
        itemsIndexed(sel.tracks, key = { i, t -> rowKey(i, t.id) }, contentType = { _, _ -> "hist" }) { i, t ->
            // 点哪首就把整张历史队列恢复回来，从这首开始
            TrackRow(t, i == sel.index) { Ctl.playList(sel.tracks, i, src = sel.src); onPlayed() }
        }
    }
}

/** 点历史卡片：没选中时选中；已选中且能跳时关掉播放列表和播放页，打开来源页面 */
internal fun openHistory(nav: Nav, e: QueueEntry, selected: Boolean, select: () -> Unit) {
    val pg = e.src.page()
    if (!selected || pg == null) { select(); return }
    nav.queue = false; nav.player = false; nav.push(pg)
}

/** 历史播放顶上的横向卡片：封面 + 「歌单：xxx」 */
@Composable private fun HistoryCard(e: QueueEntry, on: Boolean, onClick: () -> Unit) {
    val p = c
    Row(Modifier.height(48.dp).widthIn(max = 220.dp).press(onClick = onClick).background(if (on) p.l2 else Color.Transparent).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(e.src.cover ?: e.tracks.firstOrNull()?.cover, 48.dp, e.src.name, border = false)
        Spacer(Modifier.width(8.dp))
        T(trKnown(e.src.label()), Fs.SUB, if (on) p.k else p.s, if (on) 700 else 400, modifier = Modifier.weight(1f, fill = false))
        // 选中且能跳回来源页时带个 ›，提示再点一下会打开歌单 / 专辑
        if (on && e.src.page() != null) NIcon(NIcons.chevronRight, 14.dp, p.k)
    }
}
