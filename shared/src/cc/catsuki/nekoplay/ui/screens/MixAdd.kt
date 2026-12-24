package cc.catsuki.nekoplay.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.catsuki.nekoplay.*
import cc.catsuki.nekoplay.mix.MixSet
import kotlinx.coroutines.launch

/** 整单混音页里的「添加歌曲」：搜当前音源，或者从最近播放里挑；点 + 加到混音最后 */
@Composable fun MixAddPanel(onClose: () -> Unit) {
    val p = c
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<List<Track>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val recents by Store.recents.collectAsState()
    fun go() {
        val k = q.trim()
        if (k.isEmpty()) { res = null; err = null; return }
        SearchSource.fix()
        val pid = SearchSource.plugin ?: run { err = tr("没有可用的音源：到 设置 → 插件 导入"); return }
        busy = true; err = null
        scope.launch {
            try {
                @Suppress("UNCHECKED_CAST")
                res = (Plugins.search(pid, k, "track") as List<Track>).take(30)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                err = tr("搜索失败：") + (e.message ?: "")
            } finally { busy = false }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagRow("ADD", 0.dp)
            Box(Modifier.weight(1f))
            IconHit(NIcons.close) { onClose() }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fieldBox(), contentAlignment = Alignment.CenterStart) {
                if (q.isEmpty()) T(tr("搜歌名、歌手，加到混音最后"), 13, p.s)
                BasicTextField(q, { q = it; if (it.isBlank()) res = null }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(color = p.k, fontSize = 14.sp), cursorBrush = SolidColor(p.p),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
            }
            Spacer(Modifier.width(8.dp))
            SmallBtn("搜索", on = q.isNotBlank()) { go() }
        }
        Spacer(Modifier.height(6.dp))
        val list = res ?: recents.take(12)
        when {
            busy -> StatusText("SEARCHING", Modifier.padding(vertical = 12.dp))
            err != null -> Column(Modifier.padding(vertical = 12.dp)) { T(err!!, 13, p.bad, lines = 2); SmallBtn("重试") { go() } }
            list.isEmpty() -> EmptyNote(if (res == null) "EMPTY" else "NO RESULTS", if (res == null) "搜一首歌加进来" else null, Modifier.padding(vertical = 12.dp))
            else -> {
                StatusText(if (res == null) "RECENT" else "RESULTS", Modifier.padding(top = 8.dp, bottom = 2.dp))
                list.forEach { t -> AddRow(t) { MixSet.add(t); nav.toast = tr("已加到混音最后：") + t.title } }
            }
        }
    }
}

@Composable private fun AddRow(t: Track, onAdd: () -> Unit) {
    val p = c
    Row(Modifier.fillMaxWidth().height(56.dp).press(onClick = onAdd), verticalAlignment = Alignment.CenterVertically) {
        Cover(t.cover, 40.dp, t.title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { T(t.title, 15, p.k, 600); T(t.artist, 12, p.s) }
        T(if (t.durationMs > 0) fmt(t.durationMs) else "--:--", 12, p.s, mono = true)
        Spacer(Modifier.width(6.dp))
        IconHit(NIcons.plus, 16.dp, p.p) { onAdd() }
    }
}
