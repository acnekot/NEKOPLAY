package cc.catsuki.nekoplay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import kotlin.math.roundToInt

/** 底部细线 */
@Composable fun Modifier.bottomLine(color: Color = c.l1, w: Dp = 1.dp, ext: Dp = 0.dp) = if (Look.flat) this else drawBehind {
    drawRect(color, Offset(-ext.toPx(), size.height - w.toPx()), Size(size.width + ext.toPx() * 2, w.toPx()))
}
@Composable fun Modifier.topLine(color: Color = c.k, w: Dp = 3.dp) = if (Look.flat) this else drawBehind { drawRect(color, Offset.Zero, Size(size.width, w.toPx())) }

// ======================= 主页 =======================
@Composable fun HomePage() {
    if (ThemedHome()) return
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    val daily by Store.daily.collectAsState()
    val pls by Store.playlists.collectAsState()
    val rec by Store.recents.collectAsState()
    val cur = st.current ?: daily.firstOrNull()
    val now = remember { Calendar.getInstance() }
    val mix = daily.take(10)
    val liked = pls.firstOrNull { it.liked }
    // 首页内容来源：一个插件或混合；歌单来自这些插件的账号
    val homePl = HomeSrc.plugins
    val allPls by PluginStore.playlists.collectAsState()
    val homePls = homePl.flatMap { allPls[it.id].orEmpty() }
    val mainId = Plugins.main()?.id
    val likedLists = homePl.mapNotNull { s -> allPls[s.id]?.firstOrNull { it.liked }?.let { s to it } }
    val showRec = HomeSrc.has("recPlaylists")
    val recPl = if (showRec) rememberRecPlaylists() else emptyList()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        // 首页模块：按「首页布局」里的顺序和开关排列；只有网易云有的模块在别的来源下不显示
        HomeLayout.visible.forEachIndexed { mi, m ->
            // 并排组合：两块各占一半
            HomeLayout.pairOf(m)?.let { (a, b) -> item(key = m) { HomePair(a, b, mi > 0) }; return@forEachIndexed }
            if (!HomeLayout.available(m)) return@forEachIndexed
            when (m) {
                "charts" -> homePl.filter { it.has("toplists") }.forEachIndexed { i, pl -> item(key = m + pl.id) { PluginCharts(pl.id, pl.name, mi == 0 && i == 0) } }
                "newalbums" -> homePl.filter { it.has("newAlbums") }.forEach { pl -> item(key = m + pl.id) { PluginNewAlbums(pl.id, pl.name) } }
                "continue" -> {
                // ---- CONTINUE LISTENING
                item {
                    if (HomeLayout.cont == 1 && cur?.cover != null) { HomeHero(cur, st, daily, mi == 0); return@item } // 首页布局里选了「像素大图」
                    Column(Modifier.padding(top = if (mi > 0) room.s(32.dp) else 0.dp)) {
                        Tag("CONTINUE LISTENING"); Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Box(Modifier.press { if (st.current != null) { SharedHero.capture("now:${st.current!!.id}", st.current!!.cover, st.current!!.title, tag = "home"); nav.lyrics = false
                            nav.player = true } else if (daily.isNotEmpty()) Ctl.playList(daily, 0, src = QueueSrc.DAILY) }) {
                                Cover(cur?.cover, 128.dp, cur?.title ?: "", modifier = Modifier.heroAnchor(st.current?.let {
                                    "now:${it.id}" }, cur?.cover, cur?.title ?: "", tag = "home", priority = 1)) }
                            Spacer(Modifier.width(room.s(16.dp)))
                            Column(Modifier.weight(1f)) {
                                T(cur?.title ?: tr("还没有曲目"), Fs.PAGE, w = 800, lines = 3, lh = 1.1f)
                                Spacer(Modifier.height(4.dp)); T(cur?.artist ?: tr("选择一首歌开始播放"), 14, c.s2)
                                Spacer(Modifier.height(16.dp))
                                if (st.current != null) { TimeRow(st.current!!.durationMs); Spacer(Modifier.height(8.dp)); ScrubBar(st.current!!.durationMs, 4.dp, interactive = false) }
                                else { Row { T("00:00", 12, c.p, mono = true, modifier = Modifier.weight(1f)); T(fmt(cur?.durationMs ?: 0), 12, c.s, mono = true) }; Spacer(Modifier.height(8.dp))
                                Box(Modifier.fillMaxWidth().height(4.dp).background(c.l3)) }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth()) { // 首页这条播放按钮在宽屏也保持整条
                            PrimaryBar(if (st.playing) "暂停" else if (st.current != null) "继续播放" else "播放", if (st.playing) NIcons.pause else NIcons.play, Modifier.weight(1f)) {
                                if (st.current != null) Ctl.toggle() else if (daily.isNotEmpty()) Ctl.playList(daily, 0, src = QueueSrc.DAILY)
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlineBtn("打开队列") { if (st.current == null && daily.isNotEmpty()) Ctl.playList(daily, 0, src = QueueSrc.DAILY); nav.queue = true }
                        }
                    }
                }
                }
                "daily" -> {
                // ---- DAILY MIX
                item {
                    Column(Modifier.padding(top = room.s(32.dp))) {
                        Tag("DAILY MIX")
                        Row(Modifier.padding(top = 10.dp).bottomLine(c.k, 3.dp).padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            // 可点的标题块：50% 灰色细框，一看就知道能点进去
                            Row(Modifier.weight(1f)) {
                                Column(Modifier.border(1.dp, Color.Gray.copy(alpha = .5f)).press {
                                    nav.push(Page.Detail("daily", "daily", "每日推荐", daily.firstOrNull()?.cover)) }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) { T(tr("每日推荐"), Fs.PAGE, w = 800, ls = .08f, lh = 1.15f); Spacer(Modifier.width(6.dp))
                                    NIcon(NIcons.chevronRight, 20.dp, c.s) }
                                    Spacer(Modifier.height(4.dp))
                                    T(if (daily.isNotEmpty()) "${tr("${daily.size} 首")} · ${tr("全部")}" else "DAILY RECOMMENDATION", 11, c.s, mono = true, ls = .08f)
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            // 日期在左、播放按钮在右
                            Column(horizontalAlignment = Alignment.End) {
                                T(two(now.get(Calendar.MONTH) + 1), 46, c.p, 600, mono = true, ls = -.05f, lh = .9f)
                                T(two(now.get(Calendar.DAY_OF_MONTH)), 46, c.p, 600, mono = true, ls = -.05f, lh = .9f)
                            }
                            Spacer(Modifier.width(14.dp))
                            Box(Modifier.border(1.dp, Color.Gray.copy(alpha = .5f))) { SquareBtn(NIcons.play) { if (mix.isNotEmpty()) Ctl.playList(mix, 0) } }
                        }
                        if (mix.isEmpty()) StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    }
                }
                itemsIndexed(mix, key = { _, t -> "d" + t.id }, contentType = { _, _ -> "track" }) { i, t ->
                    TrackRow(t, st.current?.id == t.id, null, onLong = { trackActions(nav, t) }) { Ctl.playList(mix, i) } }
                if (daily.size > mix.size) item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { LinkBtn("全部") {
                    nav.push(Page.Detail("daily", "daily", "每日推荐", daily.firstOrNull()?.cover)) } } }
                }
                "fm" -> {
                // ---- PERSONAL FM
                item {
                    Column(Modifier.padding(top = room.s(32.dp))) {
                        Tag("PERSONAL FM")
                        Row(Modifier.padding(top = 10.dp).fillMaxWidth().press { nav.push(Page.Fm) }
                            .bottomLine(c.k, 3.dp).padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (st.fm && st.current != null) Cover(st.current!!.cover, 56.dp, st.current!!.title) else IconCover(NIcons.radio, 56.dp, true)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                T(tr("私人 FM"), Fs.PAGE, w = 800, ls = .08f, lh = 1.15f)
                                Spacer(Modifier.height(4.dp))
                                T(if (st.fm && st.current != null) trKnown("正在播放 · ${st.current!!.title}") else tr("按你的口味无限连播"), 11, c.s, mono = true, ls = .06f)
                            }
                            SquareBtn(if (st.fm && st.playing) NIcons.pause else NIcons.play, filled = true) { if (st.fm) Ctl.toggle() else Ctl.startFm { nav.toast = it } }
                        }
                    }
                }
                }
                "discover" -> {
                // ---- DISCOVER
                if (HomeSrc.has("square") || HomeSrc.has("toplists")) item {
                    Column(Modifier.padding(top = room.s(32.dp))) {
                        TagRow("DISCOVER"); Spacer(Modifier.height(2.dp))
                        T(tr("发现"), 24, w = 800, lh = 1.4f); Spacer(Modifier.height(10.dp))
                        val tiles = buildList {
                            if (HomeSrc.has("toplists")) add(Triple("排行榜", "TOP CHARTS") { nav.push(Page.Playlists("top", "", "排行榜")) })
                            if (HomeSrc.has("square")) add(Triple("歌单广场", "PLAYLISTS") { nav.push(Page.Square) })
                            if (HomeSrc.has("newAlbums")) add(Triple("新碟上架", "NEW ALBUMS") { nav.push(Page.NewAlbums) })
                            if (HomeSrc.has("newSongs")) add(Triple("新歌速递", "NEW SONGS") { nav.push(Page.Detail("newsong", "0", "新歌速递")) })
                            if (HomeSrc.has("recMvs")) add(Triple("MV 精选", "MUSIC VIDEO") { nav.push(Page.Mvs) })
                            if (HomeSrc.has("hotRadios")) add(Triple("播客电台", "PODCAST") { nav.push(Page.Radios) })
                            if (SourceApi.loggedIn && HomeSrc.has("historyDates")) add(Triple("历史日推", "HISTORY") { nav.push(Page.History) })
                        }
                        tiles.chunked(2).forEach { row ->
                            Row(Modifier.fillMaxWidth().padding(bottom = room.s(8.dp)), horizontalArrangement = Arrangement.spacedBy(room.s(8.dp))) {
                                row.forEach { (t, en, go) ->
                                    Column(Modifier.weight(1f).press(.97f, onClick = go).nbf(1.dp, c.k).padding(horizontal = room.s(14.dp), vertical = room.s(12.dp))) {
                                        T(en, 11, c.s, 700, mono = true, ls = .08f); Spacer(Modifier.height(4.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) { T(tr(t), 17, w = 800, modifier = Modifier.weight(1f)); NIcon(NIcons.chevronRight, 16.dp, c.s) }
                                    }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                }
                "foryou" -> {
                // ---- 推荐歌单
                if (recPl.isNotEmpty()) {
                    item { Column(Modifier.padding(top = room.s(24.dp), bottom = 12.dp)) { TagRow("FOR YOU", 12.dp) { LinkBtn("全部") { nav.push(Page.Playlists("rec", "", "推荐歌单")) } } } }
                    item {
                        val ls = rememberLazyListState()
                        DesktopHorizontalArrows(ls, Modifier.layoutNoPad(room.page)) { m ->
                            LazyRow(Modifier.fillMaxWidth().then(m), ls, contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                                items(recPl.take(12), key = { "rp" + it.id }, contentType = { "card" }) { p ->
                                    CardItem({ Cover(p.cover, 132.dp, p.name, modifier = Modifier.heroAnchor("pl:${p.id}", p.cover, p.name)) }, p.name, "${two(p.count)} 首", {
                                        playlistActions(nav, p) }) { SharedHero.capture("pl:${p.id}", p.cover, p.name); nav.push(Page.Detail("pl", p.id, p.name, p.cover)) } }
                            }
                        }
                    }
                }
                }
                "collections" -> {
                // ---- RECOMMENDED COLLECTIONS
                item {
                    Column(Modifier.padding(top = room.s(32.dp))) {
                        TagRow("RECOMMENDED COLLECTIONS"); Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) { T(tr("推荐合集"), 24, w = 800, lh = 1.4f, modifier = Modifier.weight(1f)); LinkBtn("全部") { openMyPlaylists(nav) } }
                        Spacer(Modifier.height(12.dp))
                    }
                }
                item {
                    val ls = rememberLazyListState()
                    DesktopHorizontalArrows(ls, Modifier.layoutNoPad(room.page)) { m ->
                        LazyRow(Modifier.fillMaxWidth().then(m), ls, contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                            likedLists.forEach { (src, lk) ->
                                val name = if (likedLists.size > 1) "${src.name} 我喜欢" else "我喜欢"
                                item(key = "lk" + lk.id) { CardItem({ LikedCover(lk.cover, 132.dp, Modifier.heroAnchor("pl:${lk.id}", lk.cover, name)) }, name, "${two(lk.count)} 首", {
                                    playlistActions(nav, lk, name) }) { SharedHero.capture("pl:${lk.id}", lk.cover, name)
                                    nav.push(if (src.id == mainId) Page.Detail("liked", lk.id, name, lk.cover) else Page.Detail("pl", lk.id, name, lk.cover)) } }
                            }
                            item { CardItem({ RecentCover(rec.firstOrNull()?.cover, 132.dp, Modifier.heroAnchor("pl:recent", rec.firstOrNull()?.cover, "最近播放")) }, "最近播放", "${two(rec.size)} 首") {
                                SharedHero.capture("pl:recent", rec.firstOrNull()?.cover, "最近播放"); nav.push(Page.Detail("recent", "recent", "最近播放")) } }
                            val others = homePls.filter { !it.liked }.take(24)
                            items(others, key = { it.id }, contentType = { "card" }) { p ->
                                CardItem({ Cover(p.cover, 132.dp, p.name, modifier = Modifier.heroAnchor("pl:${p.id}", p.cover, p.name)) }, p.name, "${two(p.count)} 首", { playlistActions(nav, p) }) {
                                    SharedHero.capture("pl:${p.id}", p.cover, p.name); nav.push(Page.Detail("pl", p.id, p.name, p.cover)) } }
                        }
                    }
                }
                }
                "stats" -> {
                // ---- 统计
                item {
                    Column(Modifier.padding(top = room.s(14.dp)).topLine()) {
                        val go = statLinks(nav, liked, daily)
                        Row { Stat("我喜欢", "${two(liked?.count ?: 0)} 首", false, false, go[0]); Stat("歌单", "${two(pls.count { !it.liked })} 个", true, false, go[1]) }
                        Row { Stat("最近播放", "${two(rec.size)} 首", false, true, go[2]); Stat("每日推荐", "${two(daily.size)} 首", true, true, go[3]) }
                    }
                }
                }
            }
        }
    }
}

@Composable fun PluginCharts(pid: String, name: String, first: Boolean = false) {
    val nav = LocalNav.current
    var err by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val lists by rememberPageData<List<Playlist>>("charts:$pid", { e, had -> if (!had) err = e.message ?: "$e"; null }, tries, HOME_KEEP_MS) { err = null; Plugins.toplists(pid) }
    Column(Modifier.padding(top = if (first) 0.dp else room.s(32.dp))) {
        TagRow("CHARTS · " + name.uppercase()); Spacer(Modifier.height(2.dp))
        T(name + "排行榜", 24, w = 800, lh = 1.4f); Spacer(Modifier.height(10.dp))
        val l = lists
        when {
            err != null -> LoadFail(err) { tries++ }
            l == null -> StatusText("LOADING")
            l.isEmpty() -> StatusText("EMPTY")
            else -> {
                val ls = rememberLazyListState()
                DesktopHorizontalArrows(ls, Modifier.layoutNoPad(room.page)) { m ->
                    LazyRow(Modifier.fillMaxWidth().then(m), ls, contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                        items(l, key = { it.id }) { p ->
                            CardItem({ Cover(p.cover, 132.dp, p.name, modifier = Modifier.heroAnchor("pl:${p.id}", p.cover, p.name)) }, p.name, if (p.count > 0) "${two(p.count)} 首" else "榜单", {
                                playlistActions(nav, p) }) { SharedHero.capture("pl:${p.id}", p.cover, p.name); nav.push(Page.Detail("pl", p.id, p.name, p.cover)) } }
                    }
                }
            }
        }
    }
}

/** 首页内容来源：一个插件，或者全部开着的插件混在一起 */
object HomeSrc {
    const val MIX = "mix"
    private val sources get() = Plugins.enabledSources
    /** 选了但没开的插件退回第一个开着的 */
    val current: String get() = UiPref.homePlugin.let { v -> val s = sources.map { it.id }; if (v == MIX && s.size > 1) MIX else if (v in s) v else s.firstOrNull() ?: "" }
    /** 首页要展示的插件 */
    val plugins: List<JsSource> get() = current.let { cur -> if (cur == MIX) sources else sources.filter { it.id == cur } }
    /** 首页来源里有没有插件实现了这个功能 */
    fun has(cap: String) = plugins.any { it.has(cap) }
    /** 设置里的选项：(名字, 插件 id) */
    val options: List<Pair<String, String>> get() = sources.map { it.name to it.id } + (if (sources.size > 1) listOf("混合" to MIX) else emptyList())
    fun set(v: String) {
        UiPref.homePlugin = v; UiPref.save()
        // 搜索默认也用同一个来源
        if (v != MIX) SearchSource.key = v
        Store.refreshAll()     // 主账号跟着首页来源换
    }
}

/** 推荐歌单：首页几处和「全部」共用一份，半小时内来回滚动、切页不重复请求 */
@Composable internal fun rememberRecPlaylists(): List<Playlist> =
    rememberPageData<List<Playlist>>(srcKey("rec"), keepFor = HOME_KEEP_MS) { SourceApi.recPlaylists() }.value.orEmpty()

/** 一个插件的新碟 */
@Composable internal fun rememberNewAlbums(pid: String): List<Album>? =
    rememberPageData<List<Album>>("newAlbums:$pid", keepFor = HOME_KEEP_MS) { Plugins.newAlbums(pid) }.value

@Composable fun PluginNewAlbums(pid: String, name: String) {
    val nav = LocalNav.current
    val l = rememberNewAlbums(pid) ?: return
    if (l.isEmpty()) return
    Column(Modifier.padding(top = room.s(28.dp))) {
        TagRow("NEW ALBUMS · " + name.uppercase()); Spacer(Modifier.height(2.dp))
        T(name + "新碟", 24, w = 800, lh = 1.4f); Spacer(Modifier.height(10.dp))
        val ls = rememberLazyListState()
        DesktopHorizontalArrows(ls, Modifier.layoutNoPad(room.page)) { m ->
            LazyRow(Modifier.fillMaxWidth().then(m), ls, contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                items(l, key = { it.id }) { a ->
                    CardItem({ Cover(a.pic, 132.dp, a.name, modifier = Modifier.heroAnchor("alb:${a.id}", a.pic, a.name)) }, a.name, a.artist, { albumActions(nav, a) }) {
                        SharedHero.capture("alb:${a.id}", a.pic, a.name); nav.push(Page.Album(a.id, a.name, a.pic)) } }
            }
        }
    }
}

/** LazyRow 放在有左右边距的列表里时，抵消掉外层的 18 边距，让横向卡片能滑到屏幕边 */
fun Modifier.layoutNoPad(pad: Dp) = this.layout { m, cons ->
    val extra = pad.roundToPx() * 2
    val p = m.measure(cons.copy(maxWidth = cons.maxWidth + extra, minWidth = cons.minWidth + extra))
    layout(cons.maxWidth, p.height) { p.place(-pad.roundToPx(), 0) }
}

@Composable fun CardItem(cover: @Composable () -> Unit, title: String, meta: String, onLong: (() -> Unit)? = null, onClick: () -> Unit) =
    Column(Modifier.width(132.dp).press(onLong = onLong, onClick = onClick)) {
        cover(); Spacer(Modifier.height(8.dp)); T(trKnown(title), 15, w = 700, lh = 1.35f)
        T(trKnown(meta), 12, c.s, mono = true, ls = .04f)
    }

/** 我自己的全部歌单；没登录时没有这个列表，去曲库 */
internal fun openMyPlaylists(nav: Nav) {
    val me = Store.profile.value
    if (me != null) nav.push(Page.Playlists("user", me.uid, "我的歌单")) else nav.tab = 1
}

/** 首页统计四格各自进哪里：我喜欢、歌单、最近播放、每日推荐；没内容可进的是 null，不能点 */
internal fun statLinks(nav: Nav, liked: Playlist?, daily: List<Track>): List<(() -> Unit)?> = listOf(
    liked?.let { l -> { nav.push(Page.Detail("liked", l.id, "我喜欢", l.cover)) } },
    { openMyPlaylists(nav) },
    { nav.push(Page.Detail("recent", "recent", "最近播放")) },
    if (daily.isEmpty()) null else ({ nav.push(Page.Detail("daily", "daily", "每日推荐", daily.first().cover)) }),
)

/** 首页统计的一格；能点的标签后面带个小箭头，和「我的」页的格子一样 */
@Composable internal fun RowScope.Stat(k: String, v: String, left: Boolean, top: Boolean, onClick: (() -> Unit)? = null) {
    val p = c
    Column(Modifier.weight(1f).then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier).drawBehind {
        if (left) if (!Look.flat) drawRect(p.l2, size = Size(1.dp.toPx(), size.height))
        if (top) if (!Look.flat) drawRect(p.l2, size = Size(size.width, 1.dp.toPx()))
    }.padding(start = if (left) 16.dp else 0.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(tr(k), 11, c.s, mono = true, ls = .08f)
            if (onClick != null) { Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 12.dp, p.s) }
        }
        T(trKnown(v), 24, mono = true)
    }
}

// ======================= 曲库 =======================
@Composable fun ListRow(cover: @Composable () -> Unit, title: String, meta: String, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered = src.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().height(room.list).cascadeEnter().originRippleItem()
        .press(onLong = onLong, interactionSource = src, hover = Hov.ROW, onClick = onClick).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
        cover(); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { T(trKnown(title), 16, w = 700, lh = 1.35f); T(trKnown(meta), 12, c.s, mono = true, ls = .04f) }
        HoverMore({ hovered.value }, onLong) { NIcon(NIcons.chevronRight, 16.dp) }
    }
}
