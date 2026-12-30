package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// 私信的会话列表和它的入口（设置 → 尝鲜功能 → 私信）。数据都在 data/Messages.kt

/** 打开私信：直接进第一个能用的账号，页面里能切 */
internal fun openInbox(nav: Nav, sources: List<JsSource>) { sources.firstOrNull()?.let { nav.push(Page.Inbox(it.id)) } }

/** 能用私信的账号一共有几条没看；没有能用的账号时是 null，入口不显示。露出来的时候顺带刷新 */
@Composable internal fun rememberUnread(): Pair<List<JsSource>, Int>? {
    val accounts by PluginStore.accounts.collectAsState()
    val src = Messages.sources(accounts)
    if (src.isEmpty()) return null
    LaunchedEffect(src.map { it.id }) { src.forEach { Messages.refreshUnread(it.id) } }
    return src to src.sumOf { Messages.unread[it.id] ?: 0 }
}

/** 没看的条数：主色方块 */
@Composable internal fun UnreadMark(n: Int, modifier: Modifier = Modifier) {
    if (n <= 0) return
    Box(modifier.defaultMinSize(minWidth = 18.dp).height(18.dp).background(c.p).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
        T(if (n > 99) "99+" else "$n", 11, c.onP, 800, mono = true)
    }
}

/** 曲库里的那一行 */
@Composable internal fun InboxRow() {
    val nav = LocalNav.current
    val (src, n) = rememberUnread() ?: return
    ListRow({ Box { IconCover(NIcons.comment, 56.dp); UnreadMark(n, Modifier.align(Alignment.TopEnd)) } }, "私信", src.joinToString(" · ") { it.name }) { openInbox(nav, src) }
}

@Composable fun InboxPage(pg: Page.Inbox) {
    val nav = LocalNav.current
    val accounts by PluginStore.accounts.collectAsState()
    val src = Messages.sources(accounts)
    val folder = pg.folder
    val key = "inbox:${pg.pid}" + if (folder != null) ":" + folder.folder else ""
    val list = remember(pg) { mutableStateListOf<DmThread>().apply { addAll(PageMemo.peek<List<DmThread>>(key) ?: folder?.inside.orEmpty()) } }
    // 已经翻过多少条（去重前），下一页从这里开始
    var offset by remember(pg) { mutableIntStateOf(0) }
    var more by remember(pg) { mutableStateOf(false) }
    var busy by remember(pg) { mutableStateOf(false) }
    var err by remember(pg) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun load(first: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val r = if (folder != null) DmPage(Messages.folder(pg.pid, folder.folder), false) else Messages.threads(pg.pid, if (first) 0 else offset)
                if (first) { list.clear(); offset = 0 }
                val from = offset
                offset = if (r.next >= 0) r.next else offset + r.items.size
                list += r.items.filter { x -> list.none { it.peer.uid == x.peer.uid } }
                more = r.more && offset > from; err = null
                if (first) PageMemo.put(key, list.toList())
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { err = e.message ?: "" }
            busy = false
        }
    }
    LaunchedEffect(pg) { load(true) }
    val ls = rememberLazyListState()
    val end = ls.nearEnd()
    LaunchedEffect(end, offset) { if (end && more && err == null && list.isNotEmpty()) load(false) }
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag("MESSAGES"); Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    T(folder?.peer?.name ?: tr("私信"), Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                    LinkBtn("刷新", 14) { load(true) }
                }
                if (src.size > 1 && folder == null) Row(Modifier.padding(top = 10.dp).nbf(1.dp, c.k)) {
                    src.forEach { s ->
                        ChipBtn(s.name, s.id == pg.pid, border = false) { if (s.id != pg.pid && nav.stack.isNotEmpty()) nav.stack[nav.stack.lastIndex] = Page.Inbox(s.id) }
                    }
                }
                Spacer(Modifier.height(10.dp)); Rule()
            }
        }
        items(list, key = { "dm" + it.peer.uid }) { t -> ThreadRow(t) { nav.push(if (t.folder.isNotEmpty()) Page.Inbox(pg.pid, t) else Page.Chat(t.peer, t.time, Messages.left(t))) } }
        item { ListTail(err, busy, list.isEmpty(), more, emptyTag = "NO MESSAGES") { load(list.isEmpty()) } }
    }
}

@Composable private fun ThreadRow(t: DmThread, onClick: () -> Unit) {
    val p = c
    val n = Messages.left(t)
    Row(Modifier.fillMaxWidth().height(room.list).press(hover = Hov.ROW, onClick = onClick).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
        if (t.folder.isNotEmpty() && t.peer.avatar == null) IconCover(NIcons.folder, 52.dp) else Cover(t.peer.avatar, 52.dp, t.peer.name)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(t.peer.name, 16, w = 700, lh = 1.35f, modifier = Modifier.weight(1f))
                if (t.time > 0) T(trKnown(timeAgo(t.time)), 11, p.s, mono = true, modifier = Modifier.padding(start = 10.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (Outbox.boxes[t.peer.uid]?.items.orEmpty().any { it.stuck }) T(tr("有消息没发出去"), 13, p.bad, 600, modifier = Modifier.weight(1f))
                else T(t.text.replace('\n', ' '), 13, if (n > 0) p.k else p.s, if (n > 0) 600 else 400, modifier = Modifier.weight(1f))
                UnreadMark(n, Modifier.padding(start = 10.dp))
            }
        }
    }
}

/** 别人主页名字右边的「发私信」 */
@Composable internal fun WriteBtn(uid: String, name: String, avatar: String?) {
    val nav = LocalNav.current
    val accounts by PluginStore.accounts.collectAsState()
    if (!Messages.canWrite(uid, accounts)) return
    Box(Modifier.padding(end = 8.dp)) { OutlineBtn("发私信", Btn.M) { nav.push(Page.Chat(DmPeer(uid, name, avatar))) } }
}
