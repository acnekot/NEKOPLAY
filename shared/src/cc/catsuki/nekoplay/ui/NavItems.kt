package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * 手机底栏放哪些入口、按什么顺序；没改过时跟着外观主题走。
 * 主页一定在；顶栏关掉、曲库也没放时会留一个「设置」，怎么改都回得去
 */
internal object NavItems {
    const val MIN = 2
    const val MAX = 5
    const val HOME = "home"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    private const val PODIUM = "s|M3.5 20v-7h5.5v7M9 20V5h6v15M15 20v-10h5.5v10z"

    /** [tab] 不为 null 的是主界面上左右横移的标签，其余打开一个页面 */
    class Entry(val id: String, val name: String, val icon: String, val tab: () -> Int? = { null }, val page: () -> Page = { Page.Settings }, val ok: () -> Boolean = { true })

    val ALL = listOf(
        Entry(HOME, "主页", NIcons.home, tab = { 0 }),
        Entry("fm", "私人 FM", NIcons.radio, page = { Page.Fm }, ok = { HomeSrc.has("fm") }),
        Entry(LIBRARY, "曲库", NIcons.library, tab = { 1 }),
        Entry("search", "搜索", NIcons.search, tab = { if (AppTheme.spotify) 2 else null }, page = { Page.Search }),
        Entry("explore", "探索", NIcons.globe, tab = { if (AppTheme.ytm) 2 else null }, ok = { AppTheme.ytm }),
        Entry("daily", "每日推荐", NIcons.heartLine, page = { Page.Detail("daily", "daily", "每日推荐") }, ok = { HomeSrc.has("daily") }),
        Entry("charts", "排行榜", PODIUM, page = { Page.Playlists("top", "", "排行榜") }, ok = { HomeSrc.has("toplists") }),
        Entry("square", "歌单广场", NIcons.layout, page = { Page.Square }, ok = { HomeSrc.has("square") }),
        Entry("recent", "最近播放", NIcons.clock, page = { Page.Detail("recent", "recent", "最近播放") }),
        Entry("local", "本地音乐", NIcons.folder, page = { Page.Local }, ok = { Features.on("local") }),
        Entry("stats", "听歌统计", NIcons.chart, page = { Page.Stats }, ok = { Features.on("stats") }),
        Entry("recog", "听歌识曲", NIcons.mic, page = { Page.Recognize }, ok = { Features.on("recog") && Plat.impl.mic != null }),
        Entry(SETTINGS, "设置", NIcons.gear, page = { Page.Settings }),
    )
    private val byId = ALL.associateBy { it.id }

    /** 存着的顺序和开关；null 是没改过，跟着外观主题走 */
    private var saved by mutableStateOf<List<Pair<String, Boolean>>?>(null)
    val changed get() = saved != null

    fun load() {
        saved = parse(Plat.prefs("ui").getString("nav_items", "") ?: "")
    }

    private fun parse(s: String): List<Pair<String, Boolean>>? {
        val l = s.split(',').mapNotNull { e -> e.substringBefore(':').takeIf { it in byId }?.let { it to (e.substringAfter(':', "") == "1") } }.distinctBy { it.first }
        return if (l.isEmpty()) null else l
    }

    private fun defaults(): List<Pair<String, Boolean>> {
        val on = if (AppTheme.spotify) listOf(HOME, "search", LIBRARY) else if (AppTheme.ytm) listOf(HOME, "explore", LIBRARY) else listOf(HOME, LIBRARY)
        return on.map { it to true }
    }

    /** 编辑页列出来的：现在用不了的（音源没有、功能关了、别的外观主题才有）不列；已经放进底栏的照列，好关掉 */
    val listed get() = rows.filter { it.second || byId.getValue(it.first).ok() }

    /** 全部入口：以后新加的排在最后，默认不放进底栏 */
    val rows: List<Pair<String, Boolean>> get() = (saved ?: defaults()).let { l -> l + ALL.filter { e -> l.none { it.first == e.id } }.map { it.id to false } }

    /** 底栏上真正显示的 */
    val shown: List<Entry> get() {
        val l = rows.filter { it.second || it.first == HOME }.mapNotNull { byId[it.first] }.filter { it.ok() }.take(MAX)
        return if (!mustKeepSettings(l.map { it.id })) l else l.filter { it.id == HOME }.let { h -> h + (l - h.toSet()).take(MAX - 2) } + byId.getValue(SETTINGS)
    }

    /** 顶栏关着时，设置只能从曲库最底下或底栏进：两个都没有就得留一个 */
    private fun mustKeepSettings(ids: List<String>) = !UiPref.showTopBar && !AppTheme.custom && LIBRARY !in ids && SETTINGS !in ids
    val keptSettings get() = rows.none { it.first == SETTINGS && it.second } && shown.any { it.id == SETTINGS }

    /** 标签在底栏上的先后，决定往哪边横移；没放进底栏的排在后面。宽屏用侧栏，不看底栏的顺序 */
    fun tabPos(tab: Int): Int {
        val l = (if (Screen.wide) defaults().map { byId.getValue(it.first) } else shown).mapNotNull { it.tab() }
        return (l + listOf(0, 1, 2).filter { it !in l }).indexOf(tab).coerceAtLeast(0)
    }

    enum class Refuse { MIN, MAX, HOME }

    /** 开关一个入口；不能再多、再少或者是主页时不动，返回原因 */
    fun toggle(id: String): Refuse? {
        val l = rows; val on = l.first { it.first == id }.second; val n = listed.count { it.second }
        if (id == HOME) return Refuse.HOME
        if (on && n <= MIN) return Refuse.MIN
        if (!on && n >= MAX) return Refuse.MAX
        store(l.map { if (it.first == id) id to !on else it }); return null
    }

    /** 位置按 [listed] 数；没列出来的排到最后，不影响看得见的顺序 */
    fun move(from: Int, to: Int) {
        val l = listed.toMutableList(); if (from !in l.indices || to !in l.indices) return
        l.add(to, l.removeAt(from)); store(l + rows.filter { r -> l.none { it.first == r.first } })
    }

    /** 恢复默认；返回的函数用来放回原来的 */
    fun reset(): () -> Unit { val old = saved; store(null); return { store(old) } }

    private fun store(l: List<Pair<String, Boolean>>?) {
        saved = l
        Plat.prefs("ui").edit().putString("nav_items", l?.joinToString(",") { "${it.first}:${if (it.second) 1 else 0}" } ?: "").apply()
    }

    fun open(nav: Nav, e: Entry) {
        val t = e.tab()
        nav.stack.clear()
        if (t != null) nav.tab = t else nav.push(e.page())
    }
}

/** 设置 → 首页与曲库 → 底栏：上面是改完的样子，下面开关和拖动排序 */
@Composable internal fun NavItemsPage() {
    val p = c
    val nav = LocalNav.current
    val ls = rememberLazyListState()
    val rows = NavItems.listed
    val keys = remember(rows) { rows.map { it.first } }
    val sort = rememberDragSort(ls, keys) { a, b -> NavItems.move(a, b); true }
    fun flip(id: String) {
        when (NavItems.toggle(id)) {
            NavItems.Refuse.MAX -> nav.toast = tr("底栏最多放 5 个")
            NavItems.Refuse.MIN -> nav.toast = tr("底栏至少留 2 个")
            NavItems.Refuse.HOME -> nav.toast = tr("主页要一直留着")
            null -> {}
        }
    }
    LazyColumn(Modifier.fillMaxSize().dragSort(sort), ls, contentPadding = pagePadding()) {
        item {
            Column {
                T(tr("底栏"), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().background(p.k.copy(alpha = .05f)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) { BottomNav(preview = true) }
                Spacer(Modifier.height(12.dp))
            }
        }
        sortItems(sort, keys, bg = p.sheet) { _, i ->
            val (id, on) = rows[i]; val e = NavItems.ALL.first { it.id == id }
            val kept = id == NavItems.SETTINGS && NavItems.keptSettings
            Row(Modifier.fillMaxWidth().height(58.dp).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                SortHandle(sort, i, height = 58.dp)
                NIcon(e.icon, 20.dp, if (on || kept) p.p else p.s)
                Spacer(Modifier.width(14.dp))
                Box(Modifier.weight(1f).fillMaxHeight().switchRow(on) { flip(id) }, contentAlignment = Alignment.CenterStart) {
                    T(tr(e.name), 16, if (on || kept) p.k else p.s, 700, lines = 1)
                }
                // 锁：主页一直在；顶栏和曲库都没有时，设置会自动留着
                if (id == NavItems.HOME || kept) NIcon(NIcons.lock, 16.dp, p.s) else NSwitch(on) { flip(id) }
            }
        }
        if (NavItems.changed) item {
            Row(Modifier.padding(top = 16.dp)) { OutlineBtn("恢复默认", Btn.M) { Undo.offer(tr("已恢复默认底栏"), undo = NavItems.reset()) } }
        }
    }
}
