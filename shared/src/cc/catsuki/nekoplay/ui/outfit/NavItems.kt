package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * 手机底栏放哪些入口、按什么顺序（新主题系统开着时才管用，关着时底栏照旧）。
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
        Entry("explore", "探索", NIcons.globe, tab = { 2 }, ok = { AppTheme.ytm }),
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

    /** 编辑页列出来的：「探索」只有 YT Music 主题有 */
    val listed get() = rows.filter { it.first != "explore" || AppTheme.ytm }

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

    /** 标签在底栏上的先后，决定往哪边横移；没放进底栏的排在后面 */
    fun tabPos(tab: Int): Int {
        val l = shown.mapNotNull { it.tab() }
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

    /** 主页、曲库、私人 FM 每套各画了一个图标，其余入口用通用的 */
    fun icon(id: String, outfit: String): String = ICONS["$outfit|$id"] ?: byId.getValue(id).icon
    private val ICONS = mapOf(
        // 夜航：灯塔、帆船、罗盘
        "night|home" to "s|M9 9L7 21M15 9l2 12M5 21h14M8 9h8M9.5 9V5.5L12 3.5l2.5 2V9M8 15h8",
        "night|library" to "s|M3 16h18M3 16l3 4.5h12l3-4.5M11 16V3M11 3.5l7 9h-7M11 7l-5 5.5h5",
        "night|fm" to "s|M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 6.5l1.6 3.9L17.5 12l-3.9 1.6L12 17.5l-1.6-3.9L6.5 12l3.9-1.6z",
        // 晚霞：落日、远山、归鸟
        "sunset|home" to "s|M3 18h18M6.5 18a5.5 5.5 0 0 1 11 0M12 8.5V5M5 11.5l-2-2M19 11.5l2-2M7 21.5h10",
        "sunset|library" to "s|M2.5 19L9 7.5l4 7 2.2-3.2L21.5 19z",
        "sunset|fm" to "s|M3 11.5c3-4.5 6-4.5 9 1 3-5.5 6-5.5 9-1M7.5 18c1.5-2.2 3-2.2 4.5.5 1.5-2.7 3-2.7 4.5-.5",
        // 松雾：松树、松林、雾
        "pine|home" to "s|M12 3l5 6.5h-3l4.5 6.5h-13L10 9.5H7zM12 16.5V21",
        "pine|library" to "s|M8 4.5L12 13H4zM8 13.5V20M16.5 9l4 7h-8zM16.5 16.5V20M3 21h18",
        "pine|fm" to "s|M3.5 7.5c2.8-2.6 5.7 2.6 8.5 0s5.7 2.6 8.5 0M3.5 12.5c2.8-2.6 5.7 2.6 8.5 0s5.7 2.6 8.5 0M3.5 17.5c2.8-2.6 5.7 2.6 8.5 0s5.7 2.6 8.5 0",
    )
}

/** 新主题系统的底栏：没有色块，选中的染成重点色、后面一团淡光，画从底下透上来 */
@Composable internal fun OutfitBottomNav(preview: Boolean = false) {
    val nav = LocalNav.current
    val p = c
    val root = preview || nav.stack.isEmpty()
    val glow = remember(p.p) { listOf(p.p.copy(alpha = .26f), p.p.copy(alpha = .10f), p.p.copy(alpha = 0f)) }
    Row(Modifier.fillMaxWidth().background(barBg()).then(if (preview) Modifier else Modifier.navigationBarsPadding()).height(59.dp)) {
        NavItems.shown.forEach { e ->
            val on = root && e.tab() == (if (preview) 0 else nav.tab)
            val sel = animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "onb${e.id}")
            val fg = if (on) p.p else p.s
            Column(
                Modifier.weight(1f).fillMaxHeight().drawBehind {
                    val at = Offset(size.width / 2, size.height * .4f); val r = 34.dp.toPx()
                    if (sel.value > .01f) drawCircle(Brush.radialGradient(glow, at, r), r, at, alpha = sel.value)
                }.press { if (!preview) NavItems.open(nav, e) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.graphicsLayer { val s = 1f + .08f * sel.value; scaleX = s; scaleY = s }) { NIcon(NavItems.icon(e.id, Outfit.id), 23.dp, fg) }
                Spacer(Modifier.height(3.dp))
                T(tr(e.name), 11, if (on) p.k else p.s, if (on) 700 else 500, lines = 1)
            }
        }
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
                Box(Modifier.fillMaxWidth().background(p.k.copy(alpha = .05f)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) { OutfitBottomNav(preview = true) }
                Spacer(Modifier.height(12.dp))
            }
        }
        sortItems(sort, keys, bg = p.sheet) { _, i ->
            val (id, on) = rows[i]; val e = NavItems.ALL.first { it.id == id }
            val kept = id == NavItems.SETTINGS && NavItems.keptSettings
            Row(Modifier.fillMaxWidth().height(58.dp).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                SortHandle(sort, i, height = 58.dp)
                NIcon(NavItems.icon(id, Outfit.id), 20.dp, if (on || kept) p.p else p.s)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f).fillMaxHeight().switchRow(on) { flip(id) }, verticalArrangement = Arrangement.Center) {
                    T(tr(e.name), 16, if (on || kept) p.k else p.s, 700, lines = 1)
                    if (kept) T(tr("顶栏和曲库都没有时会留着"), 11, p.s)
                    else if (!e.ok()) T(tr("现在用不了，不显示"), 11, p.s)
                }
                if (id != NavItems.HOME) NSwitch(on) { flip(id) } else NIcon(NIcons.lock, 16.dp, p.s)
            }
        }
        if (NavItems.changed) item {
            Row(Modifier.padding(top = 16.dp)) { OutlineBtn("恢复默认", Btn.M) { Undo.offer(tr("已恢复默认底栏"), undo = NavItems.reset()) } }
        }
    }
}
