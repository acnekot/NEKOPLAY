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
 * 歌单内搜索：按歌名 / 歌手 / 专辑过滤当前列表。
 * 关键词按空格拆开，每个词都要在某个字段里出现（不分大小写），返回命中歌曲在原列表里的下标，
 * 点歌时仍按原列表播放，队列保持整张歌单。
 */
internal object TrackFilter {
    fun match(t: Track, query: String): Boolean {
        val words = words(query)
        if (words.isEmpty()) return true
        val hay = hay(t)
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

/** 详情页按钮行里的放大镜：开 / 关歌单内搜索 */
@Composable fun FilterToggleBtn(on: Boolean, onClick: () -> Unit) {
    val p = c
    Box(Modifier.size(48.dp).press(.96f, true, onClick = onClick).nbf(1.dp, if (on) p.p else p.k), contentAlignment = Alignment.Center) {
        NIcon(if (on) NIcons.close else NIcons.search, if (on) 16.dp else 20.dp, if (on) p.p else p.k)
    }
}

/** 歌单内搜索输入行：方框、无圆角，右边显示命中数；打开时自动聚焦 */
@Composable fun TrackFilterBar(q: String, hits: Int, total: Int, onChange: (String) -> Unit) {
    val p = c
    val fr = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    Row(Modifier.fillMaxWidth().height(44.dp).nbf(1.dp, p.k).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        NIcon(NIcons.search, 16.dp, p.s)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (q.isEmpty()) T(tr("搜索歌名、歌手或专辑"), 13, p.s)
            BasicTextField(q, onChange, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                textStyle = TextStyle(color = p.k, fontSize = 14.sp, fontFamily = Typo.family), cursorBrush = SolidColor(p.p),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { fm.clearFocus() }))
        }
        if (q.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            T("${two(hits)} / ${two(total)}", 12, p.s, mono = true, ls = .04f)
            Box(Modifier.size(36.dp).press { onChange("") }, contentAlignment = Alignment.Center) { NIcon(NIcons.close, 12.dp, p.s) }
        } else Spacer(Modifier.width(8.dp))
    }
}
