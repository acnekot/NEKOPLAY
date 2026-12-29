package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 风格推荐这一页上次拿到的结果（同一天、同一个账号）：在「默认推荐 / 风格推荐」之间来回切时直接显示，
 * 不再先闪一下「选择风格」和 LOADING、再整列表重新入场
 */
private object StyleCache {
    var key: String? = null
    var groups: List<StyleGroup>? = null
    var songs: List<Track>? = null
    var picked: StylePick? = null
    fun keyNow(): String {
        val main = Plugins.main()?.id.orEmpty()
        return main + "|" + PluginStore.accounts.value[main].orEmpty().hashCode() + "|" + Stats.today()
    }
    /** 拿这次的缓存；换了天或账号就清掉 */
    fun take(k: String): StyleCache { if (key != k) { key = k; groups = null; songs = null; picked = null }; return this }
}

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
    val ck = remember { StyleCache.keyNow() }
    val cache = remember { StyleCache.take(ck) }
    var rev by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf(cache.groups) }
    var songs by remember { mutableStateOf(cache.songs) }
    var picked by remember { mutableStateOf(cache.picked) }
    var err by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) {
        if (groups != null && tries == 0) return@LaunchedEffect
        keepFresh({ groups != null }, { SourceApi.dailyStyles() }, { e -> if (groups == null) { err = e.message ?: "$e"; groups = emptyList() } }) { g, fresh ->
            groups = g; if (fresh) StyleCache.take(ck).groups = g
        }
    }
    LaunchedEffect(rev) {
        // 第一次进来有今天的缓存就直接用；确认了新风格（rev 变了）才重新拿
        if (rev == 0 && songs != null) return@LaunchedEffect
        songs = null
        // 刚换了风格时存下的还是上一个风格的，不拿出来
        keepFresh({ rev > 0 || songs != null }, { SourceApi.dailyStyleSongs() }, { e -> if (songs.isNullOrEmpty()) { err = e.message ?: "$e"; songs = emptyList() } }) { (l, pk), fresh ->
            songs = l; picked = pk; err = null
            if (fresh) StyleCache.take(ck).also { it.songs = l; it.picked = pk }
        }
    }
    // 还没选过风格：直接打开选择面板
    LaunchedEffect(songs, picked) { if (songs != null && picked == null && err == null) open = true }
    val list = songs.orEmpty()
    val pickedNames = picked?.let { pk -> groups?.firstOrNull { it.id == pk.group }?.tags?.filter { it.first in pk.tags }?.map { it.second } }.orEmpty()
    val ls = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding(bottom = LOCATE_CLEARANCE)) {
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
                        // 保存成功马上把上面那一条换成新选的风格，不用等歌单拿回来才变
                        try { SourceApi.setDailyStyle(g, tags); picked = StylePick(g, tags); open = false; rev++ }
                        catch (e: Exception) { nav.toast = tr("保存失败：") + e.message }
                    }
                }
                Spacer(Modifier.height(12.dp)); Rule()
                when {
                    err != null && list.isEmpty() -> LoadFail(err, Modifier.padding(vertical = 24.dp)) { err = null; tries++; rev++ }
                    songs == null -> StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    list.isEmpty() -> EmptyNote("NO TRACKS", if (picked == null) "先在上面选风格" else null, Modifier.padding(vertical = 24.dp))
                }
            }
        }
        items(list, key = { "ds" + it.id }) { t ->
            TrackRow(t, st.current?.id == t.id, onLong = { trackActions(nav, t) }) { Ctl.playList(list, list.indexOf(t)) }
        }
    }
    LocateTail(ls, list.size, list.indexOfFirst { it.id == st.current?.id })
    }
}

/** 风格选择面板：组标签 + 四列标签格 + 取消 / 确认 */
@Composable internal fun StylePanel(groups: List<StyleGroup>, picked: StylePick?, onCancel: () -> Unit, onOk: (String, List<String>) -> Unit) {
    val nav = LocalNav.current
    val p = c
    var gi by remember(groups, picked) { mutableIntStateOf(groups.indexOfFirst { it.id == picked?.group }.coerceAtLeast(0)) }
    // 选择跟着组走：在另一组点标签会换成那一组
    var selGroup by remember(picked) { mutableStateOf(picked?.group) }
    var sel by remember(picked) { mutableStateOf(picked?.tags.orEmpty()) }
    val g = groups[gi.coerceIn(0, groups.lastIndex)]
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).nbf(1.dp, p.k).padding(14.dp)) {
        // 组切换和页顶「默认推荐 / 风格推荐」一个样式：框里一排 chip，选中的墨色底
        Row(Modifier.nbf(1.dp, p.k)) {
            groups.forEachIndexed { i, x -> ChipBtn(x.name, i == gi, border = false) { gi = i } }
        }
        Spacer(Modifier.height(14.dp))
        g.tags.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (id, name) ->
                    val on = selGroup == g.id && id in sel
                    // 四列等宽格子：左右只留 6dp，「嘻哈/说唱」「华语流行」这类长名字放得下；再长就缩字号，不出省略号
                    ChipBtn(name, on, Modifier.weight(1f), pad = 6.dp, fit = true) {
                        when {
                            selGroup != g.id -> { selGroup = g.id; sel = listOf(id) }
                            on -> sel = sel - id
                            sel.size >= STYLE_MAX_TAGS -> nav.toast = tr("最多选 5 个标签")
                            else -> sel = sel + id
                        }
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        val ok = selGroup != null && sel.isNotEmpty()
        DialogBtns("取消", "确认", onCancel = onCancel) { if (ok) onOk(selGroup!!, sel) else nav.toast = tr("至少选 1 个标签") }
    }
}

/** 每日推荐页顶上的「默认推荐 / 风格推荐」切换；音源不支持风格推荐时不显示。切换时替换当前页，不叠一层 */
@Composable fun DailyTabs(nav: Nav, sel: Int) {
    if (!(SourceApi.loggedIn && HomeSrc.has("dailyStyleSongs"))) return
    val p = c
    Row(Modifier.nbf(1.dp, p.k)) {
        listOf("默认推荐", "风格推荐").forEachIndexed { i, l ->
            val on = i == sel
            ChipBtn(l, on, border = false) {
                if (on) return@ChipBtn
                val to = if (i == 0) Page.Detail("daily", "daily", "每日推荐", Store.daily.value.firstOrNull()?.cover) else Page.DailyStyle
                if (nav.stack.isNotEmpty()) nav.stack[nav.stack.lastIndex] = to else nav.push(to)
            }
        }
    }
}

/**
 * 每日推荐的「默认推荐 / 风格推荐」两个标签页：切换时只换下面的内容，顶部返回栏和标签条位置不变。
 * 以前按进新页面那样整页横滑，两页一样的标签条会跟着左右晃一下
 */
fun Page?.isDailyTab() = this == Page.DailyStyle || (this is Page.Detail && kind == "daily")

/** 两页之间是不是同一页里换标签（默认推荐 ↔ 风格推荐、本机 ↔ 账号最近播放）：只淡入淡出，不横滑 */
fun dailyTabSwap(from: Page?, to: Page?) = from != to && ((from.isDailyTab() && to.isDailyTab()) || (from.isRecentTab() && to.isRecentTab()))

/** 「最近播放」的本机 / 账号两份也是同一页的标签 */
private fun Page?.isRecentTab() = this is Page.Detail && kind == "recent"

/** 每日推荐页能不能进「历史日推」（音源支持、已登录时才有） */
fun dailyHistoryOn() = SourceApi.loggedIn && HomeSrc.has("historyDates")

/** 每日推荐页封面右侧底部的「历史日推」入口：小方块按钮，底边和封面底边对齐 */
@Composable fun DailyHistoryBtn(nav: Nav) = SmallBtn("历史日推", trailing = NIcons.chevronRight, hit = false) { nav.push(Page.History) }
