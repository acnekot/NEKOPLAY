package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 场景自适应页内搜索：按空格拆词、不区分大小写匹配歌曲 / 专辑 / MV 等内容。
 * 歌单 / 专辑 / 歌手页里点歌仍按原列表播放，不破坏原有队列。
 */
internal object TrackFilter {
    fun match(t: Track, query: String): Boolean {
        val words = words(query)
        if (words.isEmpty()) return true
        val hay = hay(t)
        return words.all { it in hay }
    }

    fun matchText(vararg fields: String, query: String): Boolean {
        val words = words(query)
        if (words.isEmpty()) return true
        val hay = fields.joinToString("\n").lowercase()
        return words.all { it in hay }
    }

    fun indices(list: List<Track>, query: String): List<Int> {
        val words = words(query)
        if (words.isEmpty()) return list.indices.toList()
        return list.indices.filter { i -> val hay = hay(list[i]); words.all { it in hay } }
    }

    private fun words(q: String) = q.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun hay(t: Track) = buildString {
        append(t.title).append('\n').append(t.artist).append('\n').append(t.album)
        t.artists.forEach { append('\n').append(it.second) }
    }.lowercase()
}

/** 顶部搜索图标是否走当前页面的页内筛选（歌单、歌手、专辑页）；其余页面直接进全站搜索 */
internal fun Page?.supportsPageSearch(): Boolean = this is Page.Detail || this is Page.Artist || this is Page.Album

/**
 * Ctrl+F：歌单、歌手、专辑页里先开页内搜索，已经开着就去全站搜索；别的页面直接去全站搜索。
 * 来时的页面留在下面，按返回能回去（以前会整个清掉）
 */
internal fun Nav.openSearch() {
    player = false; comments = null
    val top = stack.lastOrNull()
    // Spotify 主题的「搜索」是底栏第三个标签，已经在那里就不用再开一页
    val onTab = top == null && tab == 2 && AppTheme.spotify
    if (top.supportsPageSearch() && !pageFilterOn) pageFilterOn = true
    else if (top !is Page.Search && !onTab) push(Page.Search)
}

internal fun Page?.searchPlaceholder(): String = when (this) {
    is Page.Artist -> "搜索歌手的歌曲、专辑或 MV"
    is Page.Album -> "搜索专辑内歌曲"
    else -> "搜索歌名、歌手或专辑"
}

/** 页内搜索输入行：方框、无圆角，右边显示命中数与可选「全站」跳转；打开时自动聚焦 */
@Composable fun TrackFilterBar(
    q: String,
    hits: Int,
    total: Int,
    placeholder: String = "搜索歌名、歌手或专辑",
    onGlobalSearch: (() -> Unit)? = null,
    onChange: (String) -> Unit,
) {
    val p = c
    val fr = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    Row(Modifier.fillMaxWidth().height(44.dp).nbf(1.dp, p.k).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        NIcon(NIcons.search, 16.dp, p.s)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (q.isEmpty()) T(tr(placeholder), 13, p.s)
            BasicTextField(
                q, onChange, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                textStyle = TextStyle(color = p.k, fontSize = 14.sp, fontFamily = Typo.family), cursorBrush = SolidColor(p.p),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { fm.clearFocus() }),
            )
        }
        if (q.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            T("${two(hits)} / ${two(total)}", 12, p.s, mono = true, ls = .04f)
            Box(Modifier.size(36.dp).press { onChange("") }, contentAlignment = Alignment.Center) { NIcon(NIcons.close, 12.dp, p.s) }
        } else if (onGlobalSearch != null) {
            Box(Modifier.height(36.dp).press(onClick = onGlobalSearch).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                T(tr("全站"), 12, p.p, 700)
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
}
