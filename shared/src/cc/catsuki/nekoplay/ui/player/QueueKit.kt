package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ======================= 播放队列能做的事，四种队列共用一套 =======================
// 手机的播放列表（QueueSheet）、YT Music（YtmQueue）、Spotify（SpQueueBody）、电脑侧栏（QueueList）只管自己长什么样，
// 移除、清空待播、存为歌单、拖动排序、长按菜单都从这里拿。控制别的设备时，对方不支持的那几样不显示。

internal class QueueKit(
    /** 每行固定的 key，见 [queueKeys] */
    val keys: List<String>,
    val sort: DragSort,
    val canRemove: Boolean,
    val canClear: Boolean,
) {
    /** 定位按钮的目标：拖着的时候先收起来，免得盖住三横线 */
    fun locate(i: Int) = if (sort.dragging) -1 else i
}

/** [from]：从第几首开始列出来（Spotify 只列后面的歌），前面的不能拖过去。[edit] 为 false 时只能看（停着的、插件锁住的队列） */
@Composable internal fun rememberQueueKit(st: PlayState, ls: LazyListState, from: Int = 0, edit: Boolean = true): QueueKit {
    val remote by Remote.active.collectAsState()
    val q = st.queue
    val items = remote?.items
    val keys = remember(q, items) { queueKeys(q, items) }
    fun can(op: String) = edit && remote?.let { op in it.ops } ?: true
    val sort = rememberDragSort(ls, keys, if (can("move")) from..q.lastIndex else IntRange.EMPTY) { a, b -> Ctl.moveAt(q, a, b) }
    return QueueKit(keys, sort, can("remove"), can("clearUpcoming") && q.size > 1)
}

/**
 * 每行的 key 跟着歌走（同一首歌出现几次就按第几次分），挪位置、移除一首时别的行还是原来那行，不会整片重建。
 * 别的设备的队列按那边给的队列项编号，不为了 key 把整张列表都解析一遍。
 */
internal fun queueKeys(q: List<Track>, remoteItems: List<String>? = null): List<String> {
    if (remoteItems != null || q is RemoteTracks) {
        val ok = remoteItems != null && remoteItems.size == q.size && remoteItems.toHashSet().size == q.size
        return if (ok) remoteItems!!.map { "r:$it" } else q.indices.map { "r#$it" }
    }
    val seen = HashMap<String, Int>()
    return q.map { t -> val n = seen[t.id] ?: 0; seen[t.id] = n + 1; rowKey(n, t.id) }
}

/** 移出第 [i] 首（[t] 用来核对还是不是这首）：5 秒内能放回来；控制别的设备时那边放不回来 */
internal fun removeFromQueue(i: Int, t: Track) {
    if (Remote.active.value != null) { Ctl.removeAt(i); return }
    val before = Engine.state.value
    if (i == before.index || before.queue.getOrNull(i)?.id != t.id) return
    Ctl.removeAt(i)
    Undo.offer("已移出队列", t.title) { Engine.undoRemove(before, i) }
}

/** 队列里长按一首：平常的歌曲菜单，固定的前几项后面多一项「移出队列」。正在放的这首不能移，没有这一项 */
internal fun queueTrackMenu(nav: Nav, i: Int, t: Track, current: Boolean, k: QueueKit) {
    trackActions(nav, t)
    if (current || !k.canRemove) return
    val items = trackItems(nav, t)
    items.add(items.indexOfLast { it.first in TRACK_MENU_HEAD } + 1, "removeFromQueue" to SheetItem("移出队列", danger = true, icon = NIcons.trash) { removeFromQueue(i, t) })
    nav.sheet = nav.sheet?.copy(items = withPluginMenu(nav, t, items))
}

/** 行尾：移除 ×（正在放的这首空着）和拖动用的三横线 */
@Composable internal fun QueueTail(k: QueueKit, i: Int, t: Track, current: Boolean, color: Color = c.s) {
    if (k.canRemove) Box(if (current) Modifier.size(36.dp, Sz.HIT) else Modifier.size(36.dp, Sz.HIT).press(haptic = true) { removeFromQueue(i, t) },
        contentAlignment = Alignment.Center) { if (!current) NIcon(NIcons.close, Sz.ICON_ROW, color) }
    SortHandle(k.sort, i, color)
}

/** 标题行上的两个图标：存为歌单、清空待播 */
@Composable internal fun QueueHeadTools(k: QueueKit, st: PlayState, name: String, size: Dp = 20.dp, color: Color = c.k) {
    val nav = LocalNav.current
    if (!rememberQueueTabs().plain) return
    if (st.queue.isNotEmpty()) IconHit(NIcons.plus, size, color) { saveAsPlaylist(nav, st.queue, name) }
    if (k.canClear) IconHit(NIcons.queueClear, size, color) { clearUpcoming(nav) }
}
