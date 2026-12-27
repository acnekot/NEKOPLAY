package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * 插件页面的整页布局（nodes.page）：render 返回 { type: 'page', header, children, footer, stick }。
 * header 钉在上面，footer 钉在下面（写一个 input 就是聊天那种输入栏），中间一段滚动、一行一行地画，长列表不卡；
 * stick: 'end' 时贴着底部，新的在下面，往上翻是更早的（对话用）。children 里能放一个 queue：自己那份播放队列（nodes.queue）。
 */
@Composable internal fun PluginFrame(root: JSONObject, pid: String, dispatch: (String, JSONObject?) -> Unit) {
    val nav = LocalNav.current
    val bg = c.page
    val kids = children(root)
    val end = root.optString("stick") == "end"
    val gap = root.optInt("gap", 12).coerceIn(0, 32).dp
    // 换了一段内容（比如切标签）从头看起
    val ls = key(root.optString("key")) { rememberLazyListState() }
    val at = if (end) -1 else kids.indexOfFirst { it.optString("type") == "queue" }
    val rows = if (at < 0) null else rememberSlotRows(QueueSlots.keyOf(pid, kids[at].optString("id")), ls)
    val notes = if (at < 0) null else kids[at].optJSONObject("notes")
    val named = at >= 0 && kids[at].optBoolean("source")
    val last = kids.lastOrNull()?.let { it.optString("key").ifEmpty { it.toString() } }
    LaunchedEffect(last) { if (end && last != null && ls.firstVisibleItemIndex <= 2) ls.scrollToItem(0) }
    Column(Modifier.fillMaxSize().widthIn(max = 900.dp)) {
        root.optJSONObject("header")?.let { h -> Box(Modifier.fillMaxWidth().bottomLine().padding(horizontal = room.page, vertical = 10.dp)) { PluginNodeView(h, pid, dispatch) } }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val tail = if (rows?.editable == true) 6.dp else room.page
            LazyColumn(Modifier.fillMaxSize().then(if (rows != null) Modifier.dragSort(rows.kit.sort) else Modifier), ls, reverseLayout = end,
                contentPadding = PaddingValues(start = room.page, end = tail, top = 14.dp, bottom = if (rows != null) LOCATE_CLEARANCE else 14.dp)) {
                fun LazyListScope.node(i: Int) {
                    val n = kids[i]
                    if (i == at && rows != null) slotRows(rows, nav, bg) { t -> notes?.optString(t.id).orEmpty().ifEmpty { if (named) sourceLabel(t) else null } }
                    else if (n.optString("type") != "queue") item(key = n.optString("key").ifEmpty { "node$i" }) {
                        Box(Modifier.fillMaxWidth().padding(end = room.page - tail, bottom = if (i == kids.lastIndex) 0.dp else gap)) { PluginNodeView(n, pid, dispatch) }
                    }
                }
                (if (end) kids.indices.reversed() else kids.indices).forEach { node(it) }
            }
            if (rows != null) LocateBtn(ls, if (rows.q.index < 0) -1 else rows.kit.locate(at + rows.q.index), end = 6.dp)
        }
        root.optJSONObject("footer")?.let { f ->
            if (f.optString("type") == "input") FrameInput(f, dispatch)
            else Box(Modifier.fillMaxWidth().padding(horizontal = room.page, vertical = 10.dp)) { PluginNodeView(f, pid, dispatch) }
        }
    }
}

/** 这首歌来自哪里：本地、网盘或音源名 */
private fun sourceLabel(t: Track): String? = when { t.id.startsWith("dav:") -> "WebDAV"; t.local -> tr("本地"); else -> Plugins.sourceName(t.id) }

/** 钉在底下的输入栏：点发送就清空；没发成时插件把原文放回 value、rev 加一 */
@Composable private fun FrameInput(f: JSONObject, dispatch: (String, JSONObject?) -> Unit) {
    var text by remember(f.optString("value"), f.optInt("rev")) { mutableStateOf(f.optString("value")) }
    val fr = remember { FocusRequester() }
    val max = f.optInt("max", 500).coerceIn(1, 2000)
    Box(Modifier.padding(horizontal = (room.page - 10.dp).coerceAtLeast(0.dp))) {
        CommentInputBar(text, { text = it.take(max) }, true, f.optString("hint"), null, {}, false, fr, c.bar, insets = false) {
            val v = text.trim(); val act = f.optString("action")
            if (v.isNotEmpty() && act.isNotEmpty()) { text = ""; dispatch(act, JSONObject((f.optJSONObject("payload") ?: JSONObject()).toString()).put("value", v)) }
        }
    }
}

/** 一句话（nodes.bubble）：和私信里一样，自己的靠右、主色底，别人的靠左、浅底，上面写名字；system 是中间一行小字。长按复制 */
@Composable internal fun PluginBubble(n: JSONObject) {
    val p = c
    val text = n.optString("text")
    if (n.optBoolean("system")) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { T(text, 12, p.s, lines = 2, lh = 1.4f) }
        return
    }
    val mine = n.optBoolean("mine")
    val copy = rememberCopy()
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(.82f), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            n.optString("name").takeIf { it.isNotEmpty() && !mine }?.let { T(it, 12, p.s, 600, modifier = Modifier.padding(bottom = 4.dp)) }
            SpeechBox(mine, { copy(text, "消息") }) { T(text, 15, if (mine) p.onP else p.k, lines = 60, lh = 1.45f) }
        }
    }
}

/** 一句话的底：自己的主色，别人的浅底（和按钮、输入框同一层，深浅色都和页面分得开）。私信和插件页面共用 */
@Composable internal fun SpeechBox(mine: Boolean, onLong: () -> Unit, content: @Composable () -> Unit) =
    Box(Modifier.press(onLong = onLong, hover = Hov.OFF) {}.background(if (mine) c.p else c.k.copy(alpha = .07f)).padding(horizontal = 12.dp, vertical = 9.dp)) { content() }
