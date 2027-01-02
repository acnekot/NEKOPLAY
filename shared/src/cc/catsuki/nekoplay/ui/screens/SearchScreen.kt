package cc.catsuki.nekoplay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.catsuki.nekoplay.ui.settings.dirSheet
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import cc.catsuki.nekoplay.ui.settings.menu
import coil3.SingletonImageLoader
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import kotlin.math.roundToInt

/** 底部细线 */
private val SEARCH_TYPES = listOf("单曲", "专辑", "歌手", "歌单", "用户", "歌词", "播客声音")
private val SEARCH_KINDS = listOf("track", "album", "artist", "playlist", "user", "lyric", "voice")
/** 不选类型时的综合页：几类一起搜，每类先列几条 */
internal const val SEARCH_ALL = -1
internal val AGG_KINDS = listOf("track" to 5, "artist" to 3, "album" to 3, "playlist" to 3, "user" to 3)

@Composable fun SearchPage() {
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    val prefs = remember { Plat.prefs("ui") }
    var history by remember { mutableStateOf(prefs.getString("history", "")!!.split('\n').filter { it.isNotBlank() }) }
    var q by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableIntStateOf(SEARCH_ALL) }
    fun memoKey(k: String, t: Int) = "search:${SearchSource.key}:$t:${k.trim()}"
    var res by remember { mutableStateOf(if (q.isNotBlank()) PageMemo.peek<SearchRes>(memoKey(q, type)) else null) }
    fun updateRes(v: SearchRes?, k: String = q) {
        res = v
        if (v != null && k.isNotBlank()) PageMemo.put(memoKey(k, v.type), v)
    }
    var busy by remember { mutableStateOf(false) }
    /** 综合页还在等的类型 */
    var pending by remember { mutableStateOf(emptySet<String>()) }
    /** 搜索失败的原因；有部分结果时不显示 */
    var fail by remember { mutableStateOf<String?>(null) }
    var sugg by remember { mutableStateOf<List<String>>(emptyList()) }
    val hot by produceState<List<String>>(emptyList(), SearchSource.key) {
        value = emptyList()
        runCatching { value = SourceApi.hotSearch().distinct() }
    }
    val defaultKw by produceState<Pair<String, String>?>(null, SearchSource.key) {
        value = null
        runCatching { value = SourceApi.defaultSearchKeyword() }
    }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    LaunchedEffect(Unit) { if (SearchBus.query == null && q.isEmpty()) fr.requestFocus() }
    // 输入时 250ms 防抖取联想词
    LaunchedEffect(q, res) {
        if (res != null || q.isBlank()) { sugg = emptyList(); return@LaunchedEffect }
        delay(250); runCatching { sugg = SourceApi.suggest(q.trim()).distinct().take(10) }
    }
    fun saveHistory(l: List<String>) { history = l; prefs.edit().putString("history", l.joinToString("\n")).apply() }
    /** 综合：音源支持的几类同时搜，哪类先回来先显示；全失败才提示 */
    fun runAll(k: String, pid: String, kinds: Set<String>) {
        val want = AGG_KINDS.map { it.first }.filter { it in kinds }
        type = SEARCH_ALL
        updateRes(SearchRes(SEARCH_ALL, mine = myPlaylists(k)), k)
        pending = want.toSet(); busy = want.isNotEmpty()
        if (want.isEmpty()) return
        job = scope.launch {
            var err: String? = null
            coroutineScope {
                want.forEach { kind ->
                    launch {
                        try {
                            @Suppress("UNCHECKED_CAST") val v = Plugins.search(pid, k, kind) as List<Any>
                            val cur = res; if (isActive && cur != null && cur.type == SEARCH_ALL) updateRes(cur.plus(v, kind, 1), k)
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (err == null) err = e.message ?: tr("未知错误") }
                        if (isActive) pending = pending - kind
                    }
                }
            }
            if (isActive) { busy = false; if (res?.empty != false) fail = err }
        }
    }
    fun run(k: String, t: Int) {
        job?.cancel()
        pending = emptySet(); fail = null
        val pid = SearchSource.plugin
        type = usableType(t, pid)
        if (type == SEARCH_ALL && pid != null) { runAll(k, pid, Plugins.get(pid)?.searchTypes.orEmpty()); return }
        val kind = SEARCH_KINDS[type]
        val initial = SearchRes(type, mine = if (kind == "playlist") myPlaylists(k) else emptyList())
        updateRes(initial, k)
        busy = false
        if (pid == null || !supportsKind(kind, pid) || (kind == "playlist" && "playlist" !in Plugins.get(pid)?.searchTypes.orEmpty())) return
        busy = true
        job = scope.launch {
            try {
                @Suppress("UNCHECKED_CAST")
                val v = when (kind) {
                    "voice" -> SourceApi.searchVoices(pid, k, 1) as List<Any>
                    "lyric" -> SourceApi.searchLyric(pid, k, 1) as List<Any>
                    else -> Plugins.search(pid, k, kind) as List<Any>
                }
                if (isActive) updateRes(initial.plus(v, kind, 1), k)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (isActive) fail = e.message ?: tr("未知错误") }
            if (isActive) busy = false
        }
    }
    /** 滚到底时拉下一页 */
    fun more() {
        val r = res ?: return; if (busy || !r.more || r.type == SEARCH_ALL) return
        val pid = SearchSource.plugin ?: return; val kind = SEARCH_KINDS[r.type]; val k = q.trim()
        busy = true
        job = scope.launch {
            try {
                @Suppress("UNCHECKED_CAST")
                val v = when (kind) {
                    "voice" -> SourceApi.searchVoices(pid, k, r.page + 1) as List<Any>
                    "lyric" -> SourceApi.searchLyric(pid, k, r.page + 1) as List<Any>
                    else -> Plugins.search(pid, k, kind, r.page + 1) as List<Any>
                }
                if (res === r) updateRes(r.plus(v, kind, r.page + 1), k)
            }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (res === r) updateRes(r.stopped(), k) }
            if (isActive) busy = false
        }
    }
    fun go(text: String = q) {
        val k = text.trim().ifEmpty { defaultKw?.second?.trim().orEmpty() }
        if (k.isEmpty()) return
        q = k; fm.clearFocus(); sugg = emptyList()
        saveHistory((listOf(k) + history.filter { it != k }).take(10))
        run(k, type)
    }
    LaunchedEffect(SearchBus.query) { val k = SearchBus.query ?: return@LaunchedEffect; SearchBus.query = null; go(k) }
    val p = c
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = room.page), verticalAlignment = Alignment.CenterVertically) {
            // 不要外框：只留文字输入，下方的分隔线就是边界
            Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.CenterStart) {
                if (q.isEmpty()) {
                    val hint = defaultKw?.first?.ifBlank { null }
                    T(hint ?: "SEARCH", 13, p.s, mono = hint == null, ls = if (hint == null) .08f else 0f)
                }
                BasicTextField(q, { q = it; res = null; busy = false; pending = emptySet(); job?.cancel() }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                    textStyle = TextStyle(color = p.k, fontSize = Fs.SUB.sp, fontFamily = Mono, letterSpacing = (Fs.SUB * .08f).sp), cursorBrush = SolidColor(p.p),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.defaultMinSize(44.dp, 44.dp).press { fm.clearFocus(); nav.pageBack() }, contentAlignment = Alignment.Center) { T(tr("取消"), 15) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(if (Look.flat) Color.Transparent else p.l2))
        val r = res
        val searching = r != null || busy
        // 结果类型切换
        // 搜索来源：网易云 / QQ 音乐
        if (SearchSource.labels.size > 1) LazyRow(Modifier.fillMaxWidth().padding(top = 10.dp), contentPadding = PaddingValues(horizontal = room.page),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(SearchSource.options) { _, (l, key) ->
                val on = key == SearchSource.plugin
                ChipBtn(l, on) {
                    if (!on) { SearchSource.key = key; if (q.isNotBlank() && (res != null || busy)) run(q.trim(), type) }
                }
            }
        }
        LazyRow(Modifier.fillMaxWidth().padding(top = 10.dp), contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // 歌单始终可以在本机搜索
            val kinds = SearchSource.plugin?.let { Plugins.get(it)?.searchTypes } ?: emptySet()
            val cur = usableType(type, SearchSource.plugin)
            fun pick(i: Int) { if (searching && q.isNotBlank()) run(q.trim(), i) else type = i }
            if (kinds.isNotEmpty()) item { ChipBtn(tr("综合"), cur == SEARCH_ALL) { if (cur != SEARCH_ALL) pick(SEARCH_ALL) } }
            items(SEARCH_TYPES.indices.filter { supportsKind(SEARCH_KINDS[it], SearchSource.plugin) }) { i ->
                val l = SEARCH_TYPES[i]
                val on = i == cur
                ChipBtn(tr(l), on) { if (!on) pick(i) }
            }
        }
        val ls = rememberLazyListState()
        val atEnd by remember { derivedStateOf { val li = ls.layoutInfo; li.totalItemsCount > 0 && (li.visibleItemsInfo.lastOrNull()?.index ?: 0) >= li.totalItemsCount - 4 } }
        LaunchedEffect(atEnd, res) { if (atEnd) more() }
        LazyColumn(Modifier.weight(1f), state = ls, contentPadding = PaddingValues(start = room.page, end = room.page, top = room.s(8.dp), bottom = 24.dp)) {
            if (!searching && q.isNotBlank() && sugg.isNotEmpty()) {
                itemsIndexed(sugg, key = { i, k -> "s$i:$k" }) { _, k ->
                    Row(Modifier.fillMaxWidth().height(48.dp).press { go(k) }.bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                        NIcon(NIcons.search, 14.dp, p.s); Spacer(Modifier.width(10.dp)); T(k, 16)
                    }
                }
            } else if (!searching) {
                item { TagRow("HISTORY", 12.dp) { if (history.isNotEmpty()) LinkBtn("清空", 14) { confirmDanger(nav, "清空搜索历史？", "清空") { saveHistory(emptyList()) } } } }
                if (history.isEmpty()) item { StatusText("NO HISTORY", Modifier.padding(vertical = 18.dp)) }
                items(history, key = { "h$it" }) { h ->
                    Row(Modifier.fillMaxWidth().height(48.dp).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).fillMaxHeight().press { go(h) }, verticalAlignment = Alignment.CenterVertically) { NIcon(NIcons.clockSmall, 14.dp, p.s)
                        Spacer(Modifier.width(10.dp)); T(h, 16) }
                        IconHit(NIcons.close, Sz.ICON_ROW) { saveHistory(history - h) }
                    }
                }
                if (hot.isNotEmpty()) {
                    item { Box(Modifier.padding(top = room.s(26.dp), bottom = 4.dp)) { TagRow("TRENDING", 12.dp) } }
                    itemsIndexed(hot.take(20), key = { i, h -> "t$i:$h" }) { i, h ->
                        Row(Modifier.fillMaxWidth().height(48.dp).press { go(h) }.bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                            T(two(i + 1), 13, if (i < 3) p.p else p.s, 700, mono = true, modifier = Modifier.width(34.dp)); T(h, 16, w = if (i < 3) 700 else 400)
                        }
                    }
                }
            } else if (r != null && r.type == SEARCH_ALL) {
                aggResults(r, busy, pending, fail, st.current?.id, q, nav) { run(q.trim(), it) }
            } else {
                if (r != null && r.mine.isNotEmpty()) {
                    item { TagRow("MY PLAYLISTS", 12.dp) }
                    items(r.mine, key = { "m" + it.id }, contentType = { "row" }) { pl ->
                        val sub = "${two(pl.count)} 首 · ${Plugins.sourceName(pl.id) ?: tr("我的")}"
                        val route = if (pl.id.startsWith("lpl:")) "lpl" else "pl"
                        ListRow({ Cover(pl.cover, 56.dp, pl.name) }, pl.name, sub, onLong = { playlistActions(nav, pl) }) { nav.push(Page.Detail(route, pl.id, pl.name, pl.cover)) }
                    }
                    if (r.playlists.isNotEmpty()) item { Box(Modifier.padding(top = 18.dp)) { TagRow("ONLINE", 12.dp) } }
                }
                if (busy && (r == null || r.empty)) item { StatusText("SEARCHING", Modifier.padding(vertical = 18.dp)) }
                else if (fail != null && r?.empty != false) item { LoadFail(fail, Modifier.padding(vertical = 24.dp)) { run(q.trim(), type) } }
                else if (r != null && r.empty) item { StatusText("NO RESULTS", Modifier.padding(vertical = 24.dp)) }
                if (r != null) {
                    itemsIndexed(r.tracks, key = { i, t -> rowKey(i, t.id) }, contentType = { _, _ -> "track" }) { i, t ->
                        TrackRow(t, st.current?.id == t.id, onLong = { trackActions(nav, t) }) { Ctl.playList(r.tracks, i, src = QueueSrc("search", q, q)) } }
                    items(r.albums, key = { "a" + it.id }, contentType = { "row" }) { al -> AlbumHit(al, nav) }
                    items(r.artists, key = { "r" + it.id }, contentType = { "row" }) { ar ->
                        ListRow({ Cover(ar.pic, 56.dp, ar.name) }, ar.name, "${two(ar.songs)} 首 · ${two(ar.albums)} 张专辑") { nav.push(Page.Artist(ar.id, ar.name)) } }
                    items(r.playlists, key = { "p" + it.id }, contentType = { "row" }) { pl -> PlaylistHit(pl, nav) }
                    items(r.users, key = { "u" + it.uid }, contentType = { "row" }) { u ->
                        ListRow({ Cover(u.avatar, 56.dp, u.name) }, u.name, u.signature.ifBlank { "${Plugins.sourceName(u.uid) ?: "在线"}用户" }) { nav.push(Page.User(u.uid, u.name)) } }
                    items(r.radios, key = { "v" + it.id }, contentType = { "row" }) { rd ->
                        val sub = listOf("${two(rd.count)} ${tr("期")}", rd.desc).filter { it.isNotBlank() }.joinToString(" · ")
                        ListRow({ Cover(rd.pic, 56.dp, rd.name) }, rd.name, sub) { nav.push(Page.Detail("radio", rd.id, rd.name, rd.pic)) }
                    }
                    if (busy && !r.empty) item { StatusText("LOADING", Modifier.padding(vertical = 24.dp)) }
                }
            }
        }
    }
}

@Composable private fun AlbumHit(al: Album, nav: Nav) =
    ListRow({ Cover(al.pic, 56.dp, al.name) }, al.name, listOf(al.artist, al.year).filter { it.isNotEmpty() }.joinToString(" · "),
        onLong = { albumActions(nav, al) }) { nav.push(Page.Album(al.id, al.name, al.pic)) }

@Composable private fun PlaylistHit(pl: Playlist, nav: Nav) =
    ListRow({ Cover(pl.cover, 56.dp, pl.name) }, pl.name, "${two(pl.count)} 首",
        onLong = { playlistActions(nav, pl) }) { nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover)) }

private fun supportsKind(kind: String, pid: String?): Boolean {
    if (kind == "playlist") return true
    val s = pid?.let { Plugins.get(it) } ?: return false
    return when (kind) {
        "voice" -> "voice" in s.searchTypes || s.has("searchVoices")
        "lyric" -> "lyric" in s.searchTypes || s.has("searchLyric")
        else -> kind in s.searchTypes
    }
}

/** 选的类型在这个音源上能不能用：音源不支持就回到综合，没有音源只能搜本机歌单 */
private fun usableType(t: Int, pid: String?) = when {
    pid == null -> SEARCH_KINDS.indexOf("playlist")
    t == SEARCH_ALL || supportsKind(SEARCH_KINDS[t], pid) -> t
    else -> SEARCH_ALL
}

/** 综合页：单曲 / 歌手 / 专辑 / 我的歌单 / 歌单 / 用户 分区列出，每区「全部」进对应类型 */
private fun LazyListScope.aggResults(r: SearchRes, busy: Boolean, pending: Set<String>, fail: String?, playing: String?, q: String, nav: Nav, open: (Int) -> Unit) {
    var first = true
    fun head(tag: String, kind: String) {
        val top = if (first) 0.dp else 22.dp; first = false
        item(key = "agg-$tag", contentType = "head") {
            Box(Modifier.padding(top = room.s(top), bottom = 2.dp)) { TagRow(tag, 12.dp) { LinkBtn(tr("全部")) { open(SEARCH_KINDS.indexOf(kind)) } } }
        }
    }
    fun cap(kind: String) = AGG_KINDS.first { it.first == kind }.second
    if (r.tracks.isNotEmpty()) {
        head("TRACKS", "track")
        itemsIndexed(r.tracks.take(cap("track")), key = { i, t -> "at" + rowKey(i, t.id) }, contentType = { _, _ -> "track" }) { i, t ->
            TrackRow(t, playing == t.id, onLong = { trackActions(nav, t) }) { Ctl.playList(r.tracks, i, src = QueueSrc("search", q, q)) }
        }
    }
    if (r.artists.isNotEmpty()) {
        head("ARTISTS", "artist")
        items(r.artists.take(cap("artist")), key = { "ar" + it.id }, contentType = { "row" }) { ar ->
            ListRow({ Cover(ar.pic, 56.dp, ar.name) }, ar.name, "${two(ar.songs)} 首 · ${two(ar.albums)} 张专辑") { nav.push(Page.Artist(ar.id, ar.name)) }
        }
    }
    if (r.albums.isNotEmpty()) {
        head("ALBUMS", "album")
        items(r.albums.take(cap("album")), key = { "aa" + it.id }, contentType = { "row" }) { al ->
            AlbumHit(al, nav)
        }
    }
    if (r.mine.isNotEmpty()) {
        head("MY PLAYLISTS", "playlist")
        items(r.mine.take(cap("playlist")), key = { "am" + it.id }, contentType = { "row" }) { pl ->
            val route = if (pl.id.startsWith("lpl:")) "lpl" else "pl"
            ListRow({ Cover(pl.cover, 56.dp, pl.name) }, pl.name, "${two(pl.count)} 首 · ${Plugins.sourceName(pl.id) ?: tr("我的")}",
                onLong = { playlistActions(nav, pl) }) { nav.push(Page.Detail(route, pl.id, pl.name, pl.cover)) }
        }
    }
    if (r.playlists.isNotEmpty()) {
        head("PLAYLISTS", "playlist")
        items(r.playlists.take(cap("playlist")), key = { "ap" + it.id }, contentType = { "row" }) { pl ->
            PlaylistHit(pl, nav)
        }
    }
    if (r.users.isNotEmpty()) {
        head("USERS", "user")
        items(r.users.take(cap("user")), key = { "au" + it.uid }, contentType = { "row" }) { u ->
            ListRow({ Cover(u.avatar, 56.dp, u.name) }, u.name, u.signature.ifBlank { "${Plugins.sourceName(u.uid) ?: "在线"}用户" }) { nav.push(Page.User(u.uid, u.name)) }
        }
    }
    when {
        busy && r.empty -> item(key = "agg-wait") { StatusText("SEARCHING", Modifier.padding(vertical = 18.dp)) }
        busy && pending.isNotEmpty() -> item(key = "agg-more") { StatusText("LOADING", Modifier.padding(vertical = 24.dp)) }
        r.empty && fail != null -> item(key = "agg-fail") { LoadFail(fail, Modifier.padding(vertical = 24.dp)) { open(SEARCH_ALL) } }
        r.empty -> item(key = "agg-none") { StatusText("NO RESULTS", Modifier.padding(vertical = 24.dp)) }
    }
}

// ======================= 设置 =======================
