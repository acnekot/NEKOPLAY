package cc.catsuki.nekoplay

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 首页布局：模块的顺序和开关，存成 "id:1,id:0,…" */
object HomeLayout {
    val ALL = listOf(
        "continue" to "继续收听", "daily" to "每日推荐", "fm" to "私人 FM", "discover" to "发现",
        "foryou" to "推荐歌单", "collections" to "推荐合集", "stats" to "统计",
        "charts" to "排行榜", "newalbums" to "新碟",
    )
    /** 模块要求首页来源里有插件实现的功能（QQ / 酷狗没有日推、FM 这些） */
    private val NEED = mapOf("daily" to "daily", "fm" to "fm", "foryou" to "recPlaylists", "charts" to "toplists", "newalbums" to "newAlbums")
    fun available(id: String): Boolean = when (id) {
        in NEED -> HomeSrc.has(NEED.getValue(id))
        "discover" -> HomeSrc.has("square") || HomeSrc.has("toplists") || Features.on("local")
        "stats" -> Features.on("stats")
        else -> pairOf(id)?.let { (a, b) -> available(a) || available(b) } ?: true
    }
    fun availableNow(id: String) = available(id)
    /** 新加的可选布局默认关着 */
    private val OFF_BY_DEFAULT = emptySet<String>()
    private val names = ALL.toMap()
    /** 并排组合：「pair:左+右」，两块各占一半 */
    fun pairOf(id: String): Pair<String, String>? = id.takeIf { it.startsWith("pair:") }?.removePrefix("pair:")?.split('+')?.takeIf { it.size == 2 && it.all { x ->
        x in names } }?.let { it[0] to it[1] }
    fun label(id: String) = pairOf(id)?.let { (a, b) -> "${names[a]} ＋ ${names[b]}" } ?: names[id] ?: id
    val items = mutableStateListOf<Pair<String, Boolean>>()
    val visible: List<String> get() = items.filter { it.second }.map { it.first }
    /** 「继续收听」的样子：0 小封面在左边 / 1 封面铺成大图，边缘用像素点消失（只管单独一行的，并排组合照旧） */
    val CONT_STYLES = listOf("小封面", "像素大图")
    var cont by mutableIntStateOf(0); private set
    fun pickCont(v: Int) { cont = v.coerceIn(0, CONT_STYLES.lastIndex); prefs?.edit()?.putInt("home_continue", cont)?.apply() }
    private var prefs: KV? = null

    fun init() {
        prefs = Plat.prefs("ui")
        cont = (prefs?.getInt("home_continue", 0) ?: 0).coerceIn(0, CONT_STYLES.lastIndex)
        val saved = prefs?.getString("home_layout", "").orEmpty().split(',').mapNotNull { e ->
            val on = e.substringAfterLast(':') == "1"
            // 旧的按音源分开的模块换成通用的
            when (val id = e.substringBeforeLast(':').replace("qqcharts", "charts").replace("kgcharts", "charts").replace("qqnew", "newalbums")) {
                "combo" -> "pair:continue+daily" to on          // 旧的固定组合
                in names -> id to on
                else -> if (pairOf(id) != null) id to on else null
            }
        }.distinctBy { it.first }
        items.clear(); items += saved
        // 新增的模块：QQ / 酷狗的放在「发现」后面，其它排在最后
        ALL.forEach { (id, _) ->
            if (items.none { it.first == id }) {
                val after = items.indexOfFirst { it.first == "discover" }
                if (id in setOf("charts", "newalbums") && after >= 0) items.add(after + 1 + items.drop(after + 1).takeWhile { it.first in setOf("charts", "newalbums") }.size, id to true)
                else items += id to (id !in OFF_BY_DEFAULT)
            }
        }
    }
    private fun save() { prefs?.edit()?.putString("home_layout", items.joinToString(",") { "${it.first}:${if (it.second) 1 else 0}" })?.apply() }
    fun toggle(i: Int) { items[i] = items[i].first to !items[i].second; save() }
    fun move(i: Int, d: Int) { val j = i + d; if (j !in items.indices) return; val x = items[i]; items[i] = items[j]; items[j] = x; save() }
    /** 恢复默认；返回的函数用来放回原来的布局 */
    fun reset(): () -> Unit {
        val old = items.toList()
        val oldCont = cont
        pickCont(0)
        replace(ALL.map { it.first to (it.first !in OFF_BY_DEFAULT) })
        return { replace(old); pickCont(oldCont) }
    }
    private fun replace(l: List<Pair<String, Boolean>>) { items.clear(); items += l; save() }
    /** 加一个并排组合（放在最前面，默认打开） */
    fun addPair(a: String, b: String) { val id = "pair:$a+$b"; if (items.none { it.first == id }) { items.add(0, id to true); save() } }
    fun remove(i: Int) { if (i in items.indices && pairOf(items[i].first) != null) { items.removeAt(i); save() } }
    fun moveTo(from: Int, to: Int) { if (from == to || from !in items.indices || to !in items.indices) return; val x = items.removeAt(from); items.add(to, x); save() }
}

@Composable fun HomeLayoutPage() {
    val p = c
    val ls = rememberLazyListState()
    val rows = HomeLayout.items.toList()
    val keys = remember(rows) { rows.map { it.first } }
    val sort = rememberDragSort(ls, keys) { a, b -> HomeLayout.moveTo(a, b); true }
    LazyColumn(Modifier.fillMaxSize().dragSort(sort), ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag("HOME LAYOUT"); Spacer(Modifier.height(4.dp))
                T(tr("首页布局"), Fs.HERO, w = 800, lh = 1.3f); T(tr("开关控制显示；按住左边的把手上下拖动排序"), 13, p.s)
                Spacer(Modifier.height(12.dp)); Rule()
            }
        }
        sortItems(sort, keys, bg = p.page) { at, i ->
            val (id, on) = rows[i]
            Column(Modifier.fillMaxWidth().bottomLine()) {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                SortHandle(sort, i, height = 64.dp)
                T(two(at + 1), 13, if (on) p.p else p.s, 700, mono = true, modifier = Modifier.width(32.dp))
                Column(Modifier.weight(1f).fillMaxHeight().switchRow(on) { HomeLayout.toggle(i) }, verticalArrangement = Arrangement.Center) {
                    T(HomeLayout.label(id), 16, if (on) p.k else p.s, 700, lines = 2)
                    if (!HomeLayout.availableNow(id)) T(tr("当前首页来源没有这个，不显示"), 11, p.s)
                    else if (HomeLayout.pairOf(id) != null) T(tr("并排 · 各占一半"), 11, p.s, mono = true)
                }
                if (HomeLayout.pairOf(id) != null) Box(Modifier.size(40.dp).press { HomeLayout.remove(HomeLayout.items.indexOfFirst { it.first == id }) }, contentAlignment = Alignment.Center) {
                    NIcon(NIcons.close, 12.dp, p.s) }
                NSwitch(on) { HomeLayout.toggle(i) }
            }
            if (id == "continue" && on) Row(Modifier.padding(start = 72.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeLayout.CONT_STYLES.forEachIndexed { k, n -> ChipBtn(tr(n), k == HomeLayout.cont) { HomeLayout.pickCont(k) } }
            }
            }
        }
        item {
            val nav = LocalNav.current
            Spacer(Modifier.height(16.dp))
            ActionRow {
                PrimaryBar("添加并排组合", NIcons.plus, Modifier.weight(1f)) {
                    // 先选左边，再选右边
                    // 只列出当前首页来源有的模块（比如 QQ 音乐没有日推、私人 FM）
                    val opts = HomeLayout.ALL.filter { HomeLayout.availableNow(it.first) }
                    fun pickRight(a: String) { nav.sheet = SheetSpec("右边放什么", "左边：${HomeLayout.label(a)}", opts.filter { it.first != a }.map { (id, n) ->
                        SheetItem(n) { HomeLayout.addPair(a, id) } }) }
                    nav.sheet = SheetSpec("左边放什么", "两块并排各占一半；只列出当前首页来源（${HomeSrc.options.firstOrNull { it.second == HomeSrc.current }?.first ?: ""}）有的模块", opts.map { (id, n) ->
                        SheetItem(n) { pickRight(id) } })
                }
                Spacer(Modifier.width(10.dp)); OutlineBtn("恢复默认") { Undo.offer("已恢复默认布局", undo = HomeLayout.reset()) }
            }
        }
    }
}
