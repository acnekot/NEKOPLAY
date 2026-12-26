package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

/** 找人时最多往下翻多少个关注 */
private const val PICK_MAX = 600

/**
 * 从 [pid] 这个账号里挑一个人：最近联系的在前，再是关注的人；上面能按名字找。
 * 没翻到的关注，找的时候会接着往下读。选中的交给 [onPick]，这里不发任何东西。
 */
@Composable internal fun PeoplePick(pid: String, picked: String, onPick: (DmPeer) -> Unit) {
    val p = c
    var recent by remember(pid) { mutableStateOf<List<DmPeer>>(emptyList()) }
    val follows = remember(pid) { mutableStateListOf<DmPeer>() }
    var me by remember(pid) { mutableStateOf<String?>(null) }
    var cursor by remember(pid) { mutableStateOf<Any?>(null) }
    var offset by remember(pid) { mutableIntStateOf(0) }
    var more by remember(pid) { mutableStateOf(true) }
    var err by remember(pid) { mutableStateOf<String?>(null) }
    var tries by remember(pid) { mutableIntStateOf(0) }
    var started by remember(pid) { mutableStateOf(false) }
    var q by remember(pid) { mutableStateOf("") }
    val ls = rememberLazyListState()
    val near = ls.nearEnd()
    LaunchedEffect(pid, tries) {
        try {
            me = SourceApi.accountOf(pid)?.uid
            recent = runCatching { Messages.contacts(pid) }.getOrDefault(emptyList()).filter { it.uid != me }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: "" }
        started = true
    }
    // 拉到底、或者正在按名字找：接着读下一页关注
    LaunchedEffect(started, near, q.isNotBlank(), follows.size, tries) {
        val u = me
        if (!started || !more || err != null) return@LaunchedEffect
        if (u == null || Plugins.get(pid)?.has("userFollows") != true) { more = false; return@LaunchedEffect }
        if (follows.isNotEmpty() && !near && q.isBlank()) return@LaunchedEffect
        try {
            val r = SourceApi.userFollows(u, false, offset, 50, cursor)
            offset += r.items.size; cursor = r.cursor
            more = r.more && r.items.isNotEmpty() && offset < PICK_MAX
            follows += r.items.filter { x -> !x.artist && follows.none { it.uid == x.id } }.map { DmPeer(it.id, it.name, it.avatar) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: "" }
    }
    val hit = { x: DmPeer -> q.isBlank() || x.name.contains(q.trim(), ignoreCase = true) }
    val a = recent.filter(hit)
    val b = follows.filter { x -> recent.none { it.uid == x.uid } }.filter(hit)
    Box(Modifier.fieldBox(), contentAlignment = Alignment.CenterStart) {
        if (q.isEmpty()) T(tr("按名字找"), 15, p.s)
        BasicTextField(q, { q = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
            textStyle = TextStyle(color = p.k, fontSize = 15.sp, fontFamily = Typo.family), cursorBrush = SolidColor(p.p))
    }
    LazyColumn(Modifier.fillMaxWidth().padding(top = 6.dp).height(300.dp), ls) {
        if (a.isNotEmpty()) item(key = "h1") { T(tr("最近联系"), 12, p.s, 600, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) }
        items(a, key = { "r" + it.uid }) { PickRow(it, it.uid == picked) { onPick(it) } }
        if (b.isNotEmpty()) item(key = "h2") { T(tr("我关注的人"), 12, p.s, 600, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
        items(b, key = { "f" + it.uid }) { PickRow(it, it.uid == picked) { onPick(it) } }
        item(key = "tail") { ListTail(err, !started || more, a.isEmpty() && b.isEmpty(), false, Modifier.padding(vertical = 12.dp), "NO ONE") { err = null; tries++ } }
    }
}

@Composable private fun PickRow(x: DmPeer, on: Boolean, onClick: () -> Unit) {
    val p = c
    Row(Modifier.fillMaxWidth().background(if (on) p.p else Color.Transparent).press(hover = Hov.FILL, onClick = onClick).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(x.avatar, 36.dp, x.name)
        Spacer(Modifier.width(12.dp))
        T(x.name, 15, if (on) p.onP else p.k, if (on) 700 else 500, modifier = Modifier.weight(1f))
        if (on) NIcon(NIcons.check, 16.dp, p.onP)
    }
}
