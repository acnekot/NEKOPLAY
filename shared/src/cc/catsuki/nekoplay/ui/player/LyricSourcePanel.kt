package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 曲目菜单里「歌词来源」的文字：选了别的音源时带上音源名 */
fun lyricSourceLabel(t: Track): String = LyricPick.of(t.id)?.let { Plugins.sourceName(it) }?.let { tr("歌词来源") + "（$it）" } ?: tr("歌词来源")

/** 歌词来源面板：各音源找到的同一首歌的歌词（选一个用），下面可以按关键词手动搜 */
fun lyricSourceSheet(nav: Nav, t: Track) {
    nav.sheet = SheetSpec("歌词来源", listOf(t.title, t.artist).filter { it.isNotBlank() }.joinToString(" · "), emptyList(), body = { LyricSourcePanel(t) })
}

/** 面板测试和截图用：跳过加载，直接给结果 */
internal var lyricCandidatesOverride: (suspend (Track) -> List<LyricCandidate>)? = null
internal var lyricSearchOverride: (suspend (String, Track) -> List<LyricCandidate>)? = null
private suspend fun findLyrics(t: Track): List<LyricCandidate> = lyricCandidatesOverride?.invoke(t) ?: LyricSources.candidates(t)
private suspend fun searchLyrics(q: String, t: Track): List<LyricCandidate> = lyricSearchOverride?.invoke(q, t) ?: LyricSources.search(q, t)

@Composable fun LyricSourcePanel(t: Track, initialQuery: String? = null) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val picked = LyricPick.of(t.id)
    var found by remember(t.id) { mutableStateOf<List<LyricCandidate>?>(null) }
    var q by remember(t.id) { mutableStateOf(initialQuery ?: listOf(t.title, t.artist).filter { it.isNotBlank() && it != "未知艺人" }.joinToString(" ")) }
    var results by remember(t.id) { mutableStateOf<List<LyricCandidate>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(t.id) { found = runCatching { findLyrics(t) }.getOrDefault(emptyList()) }
    LaunchedEffect(initialQuery) { if (initialQuery != null) { searching = true; results = runCatching { searchLyrics(initialQuery, t) }.getOrDefault(emptyList()); searching = false } }

    fun use(cand: LyricCandidate?) {
        LyricPick.set(t.id, cand?.takeIf { !it.own }?.track?.id)
        nav.sheet = null
        nav.toast = if (cand == null || cand.own) tr("已换回歌曲自己的歌词") else tr("已换成「%s」的歌词").replace("%s", cand.source)
    }
    fun pick(cand: LyricCandidate) {
        if (cand.lyric != null) { use(cand); return }
        busy = cand.track.id
        scope.launch {
            val full = runCatching { LyricSources.load(cand) }.getOrNull()
            busy = null
            if (full == null) nav.toast = tr("这首没有歌词") else use(full)
        }
    }
    fun search() {
        if (q.isBlank()) return
        searching = true
        scope.launch { results = runCatching { searchLyrics(q, t) }.getOrDefault(emptyList()); searching = false }
    }

    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.padding(horizontal = Sz.PAGE).padding(top = 4.dp, bottom = 6.dp)) { NavLabel("SOURCES") }
        val f = found
        when {
            f == null -> Hint("LOADING", mono = true)
            f.isEmpty() && !t.local -> Hint(tr("各个音源都没找到这首歌的歌词"))
            else -> {
                // 本地 / 网盘的歌：自己的 .lrc 也算一个来源
                if (t.local) SourceRow(tr("本地歌词"), null, picked == null, false) { use(null) }
                f.forEach { cand ->
                    val on = if (cand.own) picked == null else picked == cand.track.id
                    SourceRow(cand.source, cand, on, busy == cand.track.id) { if (cand.own) use(null) else pick(cand) }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.padding(horizontal = Sz.PAGE).padding(bottom = 6.dp)) { NavLabel("SEARCH") }
        LyricSearchField(q, { q = it }) { search() }
        Spacer(Modifier.height(6.dp))
        val r = results
        when {
            searching -> Hint("LOADING", mono = true)
            r == null -> {}
            r.isEmpty() -> Hint(tr("没有搜到"))
            else -> r.forEach { cand -> SourceRow(cand.source, cand, picked == cand.track.id, busy == cand.track.id) { pick(cand) } }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable private fun Hint(text: String, mono: Boolean = false) {
    Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Sz.PAGE), contentAlignment = Alignment.CenterStart) {
        T(text, if (mono) 12 else Fs.SUB, c.s, mono = mono, ls = if (mono) .08f else 0f)
    }
}

/** 一个来源：音源名 + 逐字 / 翻译标记，下面是对上的歌名歌手和第一句歌词；用着的那个右边打勾 */
@Composable private fun SourceRow(name: String, cand: LyricCandidate?, on: Boolean, busy: Boolean, onClick: () -> Unit) {
    val p = c
    Row(Modifier.fillMaxWidth().press(onClick = onClick).topLine(p.l1, 1.dp).padding(horizontal = Sz.PAGE, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(name, Fs.BODY, if (on) p.p else p.k, 700)
                if (cand?.words == true) { Spacer(Modifier.width(8.dp)); SourceTag(tr("逐字")) }
                if (cand?.translated == true) { Spacer(Modifier.width(6.dp)); SourceTag(tr("翻译")) }
            }
            if (cand != null) {
                T(listOf(cand.track.title, cand.track.artist).filter { it.isNotBlank() }.joinToString(" · "), Fs.META, p.s, lines = 1)
                cand.preview.takeIf { it.isNotBlank() }?.let { T(it, Fs.META, p.s.copy(alpha = .7f), lines = 1) }
            }
        }
        Spacer(Modifier.width(10.dp))
        when {
            busy -> T("…", Fs.BODY, p.s, 700, mono = true)
            on -> T("✓", Fs.TITLE, p.p, 800)
        }
    }
}

@Composable private fun SourceTag(text: String) {
    val p = c
    Box(Modifier.background(p.l1).padding(horizontal = 6.dp, vertical = 1.dp)) { T(text, Fs.TAG, p.s, 700, ls = .04f) }
}

@Composable private fun LyricSearchField(q: String, onChange: (String) -> Unit, onSearch: () -> Unit) {
    val p = c
    val fm = LocalFocusManager.current
    Row(Modifier.padding(horizontal = Sz.PAGE).fillMaxWidth().height(44.dp).nbf(1.dp, p.k).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        NIcon(NIcons.search, 16.dp, p.s)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (q.isEmpty()) T(tr("歌名、歌手"), 13, p.s)
            BasicTextField(
                q, onChange, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(color = p.k, fontSize = 14.sp, fontFamily = Typo.family), cursorBrush = SolidColor(p.p),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { fm.clearFocus(); onSearch() }),
            )
        }
        Box(Modifier.height(36.dp).press { fm.clearFocus(); onSearch() }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            T(tr("搜索"), 13, if (q.isBlank()) p.s else p.p, 700)
        }
    }
}
