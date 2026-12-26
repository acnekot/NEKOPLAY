package cc.catsuki.nekoplay

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ======================= 几份播放队列并排（QueueSlots）：四种队列界面共用的切换和「不是平常那份」时的内容 =======================
// 没有插件开队列时什么都不显示，各个队列界面照旧画自己的。看哪份只是看，点里面的歌或「切回」才真的换。

internal object QueueView {
    /** 用户点开看的那份，和点的时候正在用的那份；正在用的一变就作废，回到跟着走 */
    private var pick by mutableStateOf<Pair<String, String>?>(null)
    /** 正在看哪个插件的队列（插件要复制文字、打开页面时，得是用户正看着它） */
    var pane by mutableStateOf("")
    fun of(active: String) = pick?.takeIf { it.second == active }?.first ?: active
    fun show(key: String, active: String) { pick = key to active }
    fun reset() { pick = null }
}

internal class QueueTabs(val decls: List<PluginQueues.Decl>, val slots: QueueSlots.Slots, val view: String) {
    /** 平常那样：只有自己的列表，或者正在用、也正在看自己的列表 */
    val plain get() = decls.isEmpty() || (view == QueueSlots.OWN && slots.active == QueueSlots.OWN)
    fun size(key: String, st: PlayState) = if (key == slots.active) st.queue.size else slots.parked[key]?.tracks?.size ?: 0
    fun title(key: String) = decls.firstOrNull { it.key == key }?.title ?: tr("我的列表")
}

@Composable internal fun rememberQueueTabs(): QueueTabs {
    Plugins.rev
    val remote by Remote.active.collectAsState()
    val slots by QueueSlots.state.collectAsState()
    val decls = if (remote != null) emptyList() else PluginQueues.shown()
    val view = QueueView.of(slots.active).takeIf { v -> decls.any { it.key == v } } ?: QueueSlots.OWN
    return QueueTabs(decls, slots, view)
}

/** 每份一个标签；[on] 是现在整个面板有没有在看这几份（手机上旁边还有「历史播放」） */
@Composable internal fun QueueChips(t: QueueTabs, st: PlayState, on: Boolean = true, onPick: () -> Unit = {}) {
    DisposableEffect(Unit) { onDispose { QueueView.reset() } }
    for (key in listOf(QueueSlots.OWN) + t.decls.map { it.key }) {
        val n = t.size(key, st)
        val status = t.slots.info[key]?.status?.takeIf { it.tone.isNotEmpty() }
        // 正常时灯旁边写歌数；不正常时换成状态的字，光看颜色分不清也知道怎么了
        val tail = status?.text?.takeIf { status.tone != "ok" && it.isNotEmpty() } ?: if (n > 0) "$n" else ""
        ChipBtn("${t.title(key)} $tail".trim(), on && t.view == key, tone = status?.tone.orEmpty()) { QueueView.show(key, t.slots.active); onPick() }
    }
}

/** 独占一行的切换；没有插件队列时不占地方 */
@Composable internal fun QueueSwitch(t: QueueTabs, st: PlayState, start: Dp) {
    if (t.decls.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = start, end = start, top = 4.dp, bottom = 6.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { QueueChips(t, st) }
}

/** 插件的那一块 + 那份列表。自己的列表停着时没有插件那块，多一个「切回」 */
@Composable internal fun QueueSlotView(t: QueueTabs, st: PlayState, bg: Color, modifier: Modifier = Modifier, start: Dp = Sz.PAGE, round: Boolean = false) = key(t.view) {
    val nav = LocalNav.current
    val live = t.view == t.slots.active
    val locked = t.slots.locked(t.view)
    val decl = t.decls.firstOrNull { it.key == t.view }
    // 停着的那份可能还在按时间往下走：每秒看一眼，进了下一首列表就跟着动
    if (!live) LaunchedEffect(Unit) { while (true) { QueueSlots.parked(t.view); delay(1_000) } }
    val q = if (live) st else t.slots.parked[t.view]?.state() ?: PlayState()
    val pane = decl?.let { rememberPluginPane(it.pid, it.route) { nav.queue = false; nav.player = false } }
    if (decl != null) DisposableEffect(decl.pid) { QueueView.pane = decl.pid; onDispose { if (QueueView.pane == decl.pid) QueueView.pane = "" } }
    val back = !live && q.queue.isNotEmpty()
    val head = listOf(pane != null, back).count { it }
    val ls = rememberLazyListState(if (pane != null) 0 else (q.index - 2).coerceAtLeast(0))
    val kit = rememberQueueKit(q, ls, edit = live && !locked)
    // 行尾有移除、拖动按钮时它们自己带着留白，只能看的列表和左边一样宽
    val tailPad = if (live && !locked) 6.dp else start
    Box(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().dragSort(kit.sort), ls, contentPadding = PaddingValues(start = start, end = tailPad, bottom = LOCATE_CLEARANCE)) {
            if (pane != null) item(key = "slotPane") {
                Box(Modifier.fillMaxWidth().padding(end = start - tailPad, top = 4.dp, bottom = 12.dp)) {
                    val tree = pane.tree
                    if (tree != null) PluginNodeView(tree, decl.pid, pane.dispatch) else pane.err?.let { T(it, Fs.SUB, c.bad, lines = 4) }
                }
            }
            if (back) item(key = "slotBack") {
                Box(Modifier.padding(top = 4.dp, bottom = 12.dp)) { FillBtn(tr("切回") + " " + t.title(t.view)) { QueueSlots.use(t.view, play = t.view == QueueSlots.OWN) } }
            }
            sortItems(kit.sort, kit.keys, contentType = "slotTrack", bg = bg) { _, i ->
                val x = q.queue[i]
                val cur = i == q.index
                TrackRow(x, cur, onLong = { queueTrackMenu(nav, i, x, cur, kit) }, tapToggles = live, tail = { QueueTail(kit, i, x, cur) }) {
                    when {
                        locked && live -> nav.toast = tr("这份列表不能自己切歌")
                        locked -> QueueSlots.use(t.view)
                        live -> Ctl.playAt(i)
                        else -> QueueSlots.use(t.view, index = i)
                    }
                }
            }
        }
        LocateBtn(ls, if (q.index < 0) -1 else kit.locate(head + q.index), end = 6.dp, round = round)
    }
}
