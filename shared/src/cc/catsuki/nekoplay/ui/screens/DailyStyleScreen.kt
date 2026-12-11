package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 风格推荐最多选几个标签（和网易云 App 一样） */
const val STYLE_MAX_TAGS = 5

/**
 * 风格推荐：和「默认推荐」是每日推荐页顶上的两个标签。
 * 上面一条显示选中的风格，点开是选择面板（曲风 / 情绪 / 场景… 分组，每组一格格标签），确认后马上按新风格刷新。
 * 一次只能选同一组里的标签，最多 [STYLE_MAX_TAGS] 个；选择存在账号上。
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
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { groups = SourceApi.dailyStyles() } catch (e: Exception) { err = e.message; groups = emptyList() } }
    LaunchedEffect(rev) {
        songs = null
        try { val (l, pk) = SourceApi.dailyStyleSongs(); songs = l; picked = pk; err = null } catch (e: Exception) { err = e.message; songs = emptyList() }
    }
    // 还没选过风格：直接打开选择面板
    LaunchedEffect(songs, picked) { if (songs != null && picked == null && err == null) open = true }
    val list = songs.orEmpty()
    val pickedNames = picked?.let { pk -> groups?.firstOrNull { it.id == pk.group }?.tags?.filter { it.first in pk.tags }?.map { it.second } }.orEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 18.dp)) {
        item {
            Column {
                DailyTabs(nav, 1)
                Spacer(Modifier.height(18.dp))
                T(tr("风格推荐"), Fs.HERO, w = 800, lh = 1.3f)
                T(tr("按选的风格推荐一份今天的歌"), 13, p.s)
                Spacer(Modifier.height(14.dp))
                ActionRow { PrimaryBar("播放全部", NIcons.play, Modifier.weight(1f)) { if (list.isNotEmpty()) Ctl.playList(list, 0) } }
                Spacer(Modifier.height(14.dp))
                // 选中的风格；点一下展开 / 收起选择面板
                Row(Modifier.fillMaxWidth().press { if (groups.orEmpty().isNotEmpty()) open = !open }.nbf(1.dp, p.k).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    T(if (pickedNames.isEmpty()) tr("选择风格") else pickedNames.joinToString("  ·  "), 14, w = 700, lines = 1, modifier = Modifier.weight(1f))
                    Box(Modifier.rotate(if (open) 180f else 0f)) { NIcon(NIcons.chevronDown, 18.dp) }
                }
                val gs = groups.orEmpty()
                if (open && gs.isNotEmpty()) StylePanel(gs, picked, onCancel = { open = false }) { g, tags ->
                    scope.launch {
                        try { SourceApi.setDailyStyle(g, tags); open = false; rev++ }
                        catch (e: Exception) { nav.toast = tr("保存失败：") + e.message }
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

/** 风格选择面板：组标签 + 四列标签格 + 取消 / 确认 */
@Composable private fun StylePanel(groups: List<StyleGroup>, picked: StylePick?, onCancel: () -> Unit, onOk: (String, List<String>) -> Unit) {
    val nav = LocalNav.current
    val p = c
    var gi by remember(groups, picked) { mutableIntStateOf(groups.indexOfFirst { it.id == picked?.group }.coerceAtLeast(0)) }
    // 选择跟着组走：在另一组点标签会换成那一组
    var selGroup by remember(picked) { mutableStateOf(picked?.group) }
    var sel by remember(picked) { mutableStateOf(picked?.tags.orEmpty()) }
    val g = groups[gi.coerceIn(0, groups.lastIndex)]
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).nbf(1.dp, p.k).padding(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            groups.forEachIndexed { i, x ->
                val on = i == gi
                Column(Modifier.press { gi = i }, horizontalAlignment = Alignment.CenterHorizontally) {
                    T(x.name, 15, if (on) p.k else p.s, if (on) 800 else 500)
                    Box(Modifier.padding(top = 3.dp).width(18.dp).height(2.dp).background(if (on) p.p else Color.Transparent))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        g.tags.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (id, name) ->
                    val on = selGroup == g.id && id in sel
                    Box(Modifier.weight(1f).height(36.dp).press {
                        when {
                            selGroup != g.id -> { selGroup = g.id; sel = listOf(id) }
                            on -> sel = sel - id
                            sel.size >= STYLE_MAX_TAGS -> nav.toast = tr("最多选 5 个标签")
                            else -> sel = sel + id
                        }
                    }.background(if (on) p.p.copy(alpha = .16f) else Color.Transparent).nbf(1.dp, if (on) p.p else p.s.copy(alpha = .4f)),
                        contentAlignment = Alignment.Center) { T(name, 13, if (on) p.p else p.k, if (on) 700 else 500, lines = 1) }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row {
            Box(Modifier.weight(1f).height(42.dp).press { onCancel() }.nbf(1.dp, p.k), contentAlignment = Alignment.Center) { T(tr("取消"), 14, w = 700) }
            Spacer(Modifier.width(12.dp))
            val ok = selGroup != null && sel.isNotEmpty()
            Box(Modifier.weight(1f).height(42.dp).press { if (ok) onOk(selGroup!!, sel) else nav.toast = tr("至少选 1 个标签") }.background(p.p), contentAlignment = Alignment.Center) {
                T(tr("确认"), 14, Color.White, 700)
            }
        }
    }
}

/** 每日推荐页顶上的「默认推荐 / 风格推荐」切换；音源不支持风格推荐时不显示。切换时替换当前页，不叠一层 */
@Composable fun DailyTabs(nav: Nav, sel: Int) {
    if (!(SourceApi.loggedIn && HomeSrc.has("dailyStyleSongs"))) return
    val p = c
    Row(Modifier.nbf(1.dp, p.k)) {
        listOf("默认推荐", "风格推荐").forEachIndexed { i, l ->
            val on = i == sel
            Box(Modifier.press {
                if (on) return@press
                val to = if (i == 0) Page.Detail("daily", "daily", "每日推荐", Store.daily.value.firstOrNull()?.cover) else Page.DailyStyle
                if (nav.stack.isNotEmpty()) nav.stack[nav.stack.lastIndex] = to else nav.push(to)
            }.background(if (on) p.k else Color.Transparent).padding(horizontal = 16.dp, vertical = 7.dp)) {
                T(trKnown(l), 13, if (on) p.tagFg else p.k, 700)
            }
        }
    }
}

/** 每日推荐页能不能进「历史日推」（音源支持、已登录时才有） */
fun dailyHistoryOn() = SourceApi.loggedIn && HomeSrc.has("historyDates")

/** 每日推荐页封面右侧底部的「历史日推」入口：小方块按钮，底边和封面底边对齐 */
@Composable fun DailyHistoryBtn(nav: Nav) {
    val p = c
    Row(Modifier.press(.96f) { nav.push(Page.History) }.height(30.dp).nbf(1.dp, p.k).padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        T(tr("历史日推"), 12, p.k, 700, ls = .04f)
        Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 12.dp, p.k)
    }
}
