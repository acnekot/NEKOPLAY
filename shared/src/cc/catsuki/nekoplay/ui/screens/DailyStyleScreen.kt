package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 风格日推：上面选风格（先选组，再在组里点几个标签），保存后音源按这些风格另推一份日推。
 * 选择存在账号上，下次打开直接是上次选的。
 */
@Composable fun DailyStylePage() {
    val nav = LocalNav.current
    val p = c
    val st by Now.state.collectAsState()
    val scope = rememberCoroutineScope()
    var rev by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf<List<StyleGroup>?>(null) }
    var songs by remember { mutableStateOf<List<Track>?>(null) }
    var picked by remember { mutableStateOf<StylePick?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var gi by remember { mutableIntStateOf(0) }
    var sel by remember { mutableStateOf(emptySet<String>()) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { groups = SourceApi.dailyStyles() } catch (e: Exception) { err = e.message; groups = emptyList() } }
    LaunchedEffect(rev) {
        songs = null
        try { val (l, pk) = SourceApi.dailyStyleSongs(); songs = l; picked = pk } catch (e: Exception) { err = e.message; songs = emptyList() }
    }
    // 两份数据都到了：停在账号选的那组，标签按账号选的勾上
    LaunchedEffect(groups, picked) {
        val g = groups ?: return@LaunchedEffect
        val pk = picked ?: return@LaunchedEffect
        val i = g.indexOfFirst { it.id == pk.group }
        if (i >= 0) { gi = i; sel = pk.tags.toSet() }
    }
    val group = groups?.getOrNull(gi)
    val list = songs.orEmpty()
    val dirty = group != null && sel.isNotEmpty() && (picked?.group != group.id || picked?.tags?.toSet() != sel)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 18.dp)) {
        item {
            Column {
                Tag("STYLE MIX"); Spacer(Modifier.height(4.dp))
                T(tr("风格日推"), Fs.HERO, w = 800, lh = 1.3f)
                T(picked?.let { pk -> groups?.firstOrNull { it.id == pk.group }?.let { g -> g.name + " · " + g.tags.filter { it.first in pk.tags }.joinToString(" / ") { it.second } } }
                    ?: tr("选几个喜欢的风格，每天按这些风格推荐一份歌"), 13, p.s, lines = 2)
                Spacer(Modifier.height(14.dp))
                val gs = groups.orEmpty()
                if (gs.isNotEmpty()) {
                    ChipRow(gs.map { it.name }, gi) { gi = it; sel = if (gs[it].id == picked?.group) picked?.tags.orEmpty().toSet() else emptySet() }
                    Spacer(Modifier.height(10.dp))
                    val tags = group?.tags.orEmpty()
                    MultiChipRow(tags.map { it.second }, { tags[it].first in sel }) { i -> val id = tags[i].first; sel = if (id in sel) sel - id else sel + id }
                    Spacer(Modifier.height(6.dp))
                    T(tr("一次只能选同一组里的标签"), 12, p.s)
                    Spacer(Modifier.height(14.dp))
                }
                ActionRow {
                    PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { if (list.isNotEmpty()) Ctl.playList(list, 0) }
                    if (dirty) {
                        Spacer(Modifier.width(10.dp))
                        OutlineBtn(if (saving) "保存中…" else "保存风格", pad = 14.dp) {
                            val g = group ?: return@OutlineBtn
                            if (saving) return@OutlineBtn
                            saving = true
                            scope.launch {
                                try { SourceApi.setDailyStyle(g.id, sel.toList()); err = null; rev++; nav.toast = "已换成新风格" }
                                catch (e: Exception) { nav.toast = "保存失败：${e.message}" }
                                saving = false
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp)); Rule()
                when {
                    err != null && list.isEmpty() -> T(tr("加载失败：") + err, 13, p.bad, lines = if (Debug.on) 12 else 3, modifier = Modifier.padding(vertical = 24.dp))
                    songs == null -> T("LOADING", 13, p.s, mono = true, ls = .08f, modifier = Modifier.padding(vertical = 24.dp))
                    list.isEmpty() -> T(if (picked == null) tr("还没选风格") else "NO TRACKS", 13, p.s, mono = true, ls = .08f, modifier = Modifier.padding(vertical = 24.dp))
                }
            }
        }
        items(list, key = { "ds" + it.id }) { t ->
            TrackRow(t, st.current?.id == t.id, onLong = { trackActions(nav, t) }) { Ctl.playList(list, list.indexOf(t)) }
        }
    }
}

/** 每日推荐页标题下的两个入口：风格日推、历史日推（音源支持、已登录时才出现） */
@Composable fun DailyExtras(nav: Nav) {
    val style = SourceApi.loggedIn && HomeSrc.has("dailyStyleSongs")
    val hist = SourceApi.loggedIn && HomeSrc.has("historyDates")
    if (!style && !hist) return
    Spacer(Modifier.height(10.dp))
    Row {
        if (style) OutlineBtn("风格日推", height = 40.dp, size = 13, pad = 14.dp) { nav.push(Page.DailyStyle) }
        if (style && hist) Spacer(Modifier.width(10.dp))
        if (hist) OutlineBtn("历史日推", height = 40.dp, size = 13, pad = 14.dp) { nav.push(Page.History) }
    }
}

/**
 * 心动模式：从「我喜欢」里以一首歌为起点（正在放的那首在歌单里就用它，否则随便挑一首），
 * 音源挑出歌单里的歌并夹着相似推荐；快放完时以最后一首为起点再要一批接在后面。
 * 换了别的列表播放就自动停。
 */
object Heartbeat {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private var job: kotlinx.coroutines.Job? = null
    /** 正在心动模式里放的那串歌的第一首；队列第一首变了说明用户换了列表 */
    private var head: String? = null

    fun start(nav: Nav, playlist: String, list: List<Track>, cur: Track?) {
        val seed = cur?.takeIf { c -> list.any { it.id == c.id } } ?: list.random()
        job?.cancel(); head = null
        nav.toast = "心动模式：正在挑歌…"
        job = scope.launch {
            val more = try { SourceApi.heartbeat(seed.id, playlist) } catch (e: Exception) { nav.toast = "心动模式没开成：${e.message}"; return@launch }
            val q = (listOf(seed) + more).distinctBy { it.id }
            Ctl.playList(q, 0)
            head = seed.id
            nav.toast = "心动模式：${q.size} 首"
            Now.state.collect { s ->
                if (s.queue.firstOrNull()?.id != head) { head = null; job?.cancel(); return@collect }
                if (s.index + 2 < s.queue.size) return@collect
                val last = s.queue.lastOrNull() ?: return@collect
                val add = runCatching { SourceApi.heartbeat(last.id, playlist) }.getOrNull().orEmpty()
                val have = Now.state.value.queue.map { it.id }.toSet()
                add.filter { it.id !in have }.forEach { Ctl.enqueue(it) }
            }
        }
    }
}

fun startHeartbeat(nav: Nav, playlist: String, list: List<Track>, cur: Track?) = Heartbeat.start(nav, playlist, list, cur)
