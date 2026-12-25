package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 主页上的一张快捷入口 / 卡片 */
private class HomeEntry(val key: String, val title: String, val meta: String, val cover: @Composable (Dp) -> Unit,
    /** 歌曲、歌单的长按 / 右键菜单；私人 FM、最近播放这些入口没有 */
    val long: (() -> Unit)? = null, val go: () -> Unit)

/** 两套主题共用的数据：快捷入口、歌单、日推、最近播放、推荐歌单 */
private class HomeData(val shortcuts: List<HomeEntry>, val daily: List<Track>, val recents: List<Track>, val mine: List<Playlist>, val rec: List<Playlist>)

@Composable private fun rememberHomeData(): HomeData {
    val nav = LocalNav.current
    val daily by Store.daily.collectAsState()
    val pls by Store.playlists.collectAsState()
    val rec by Store.recents.collectAsState()
    val showRec = HomeSrc.has("recPlaylists")
    val recPl by produceState<List<Playlist>>(emptyList(), showRec) { if (showRec) runCatching { value = SourceApi.recPlaylists() } }
    val liked = pls.firstOrNull { it.liked }
    val mine = pls.filter { !it.liked }
    val shortcuts = buildList {
        liked?.let { l -> add(HomeEntry("liked", tr("我喜欢的音乐"), "", { s -> LikedCover(l.cover, s) }, { playlistActions(nav, l, tr("我喜欢的音乐")) }) {
            nav.push(Page.Detail("liked", l.id, "我喜欢", l.cover))
        }) }
        if (HomeSrc.has("daily")) add(HomeEntry("daily", tr("每日推荐"), "", { s -> Cover(daily.firstOrNull()?.cover, s, tr("每日推荐"), border = false) }) {
            nav.push(Page.Detail("daily", "daily", "每日推荐", daily.firstOrNull()?.cover))
        })
        if (HomeSrc.has("fm")) add(HomeEntry("fm", tr("私人 FM"), "", { s -> IconCover(NIcons.radio, s, true, s * .45f) }) { nav.push(Page.Fm) })
        add(HomeEntry("recent", tr("最近播放"), "", { s -> RecentCover(rec.firstOrNull()?.cover, s) }) { nav.push(Page.Detail("recent", "recent", "最近播放")) })
        if (Features.on("local")) add(HomeEntry("local", tr("本地音乐"), "", { s -> IconCover(NIcons.disc, s, false, s * .45f) }) { nav.push(Page.Local) })
        mine.forEach { pl -> add(HomeEntry("pl" + pl.id, pl.name, "", { s -> Cover(pl.cover, s, pl.name, border = false) }, { playlistActions(nav, pl) }) { openPl(nav, pl) }) }
    }.take(8)
    return HomeData(shortcuts, daily, rec, mine, recPl)
}

private fun openPl(nav: Nav, pl: Playlist) {
    SharedHero.capture("pl:${pl.id}", pl.cover, pl.name)
    nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover))
}

private fun plEntry(nav: Nav, pl: Playlist, meta: String) =
    HomeEntry("p" + pl.id, pl.name, meta, { s -> Cover(pl.cover, s, pl.name, border = false, modifier = Modifier.heroAnchor("pl:${pl.id}", pl.cover, pl.name)) },
        { playlistActions(nav, pl) }) { openPl(nav, pl) }

private fun trackEntries(nav: Nav, list: List<Track>, src: QueueSrc? = null) = list.take(20).mapIndexed { i, t ->
    HomeEntry("t" + t.id + i, t.title, t.artist, { s -> Cover(t.cover, s, t.title, border = false) }, { trackActions(nav, t) }) { Ctl.tapList(list, i, src) }
}

// ======================= Spotify 主页 =======================

/** 类 Spotify 主页：顶上筛选标签（手机在顶栏里），8 格快捷入口，下面一行行横滑卡片 */
@Composable fun SpotifyHome() {
    val nav = LocalNav.current
    val p = c
    val d = rememberHomeData()
    val f = SpHome.filter
    Box(Modifier.fillMaxSize()) {
        // 顶上一层淡淡的主色渐变，往下褪到底色
        Box(Modifier.fillMaxWidth().height(280.dp).background(Brush.verticalGradient(listOf(spHomeTint(p), p.page.copy(alpha = 0f)))))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)) {
            // 手机的筛选标签在顶栏里；宽屏和电脑版没有那条顶栏，放在页面最上面
            if (Screen.wide || Plat.isDesktop) item {
                LazyRow(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentPadding = PaddingValues(horizontal = room.page - 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(SpHome.CHIPS) { i, l -> ChipBtn(l, f == i) { SpHome.filter = i } }
                }
            }
            if (f == 0) item { SpShortcutGrid(d.shortcuts) }
            if (f != 2 && d.daily.isNotEmpty()) spShelf(tr("每日推荐"), trackEntries(nav, d.daily, QueueSrc.DAILY))
            if (f != 2 && d.recents.isNotEmpty()) spShelf(tr("最近播放"), trackEntries(nav, d.recents))
            if (f != 1 && d.rec.isNotEmpty()) spShelf(tr("为你推荐"), d.rec.take(12).map { plEntry(nav, it, tr("${it.count} 首")) })
            if (f != 1 && d.mine.isNotEmpty()) spShelf(tr("你的歌单"), d.mine.map { plEntry(nav, it, tr("${it.count} 首")) })
            if (f == 2 && d.rec.isEmpty() && d.mine.isEmpty()) item { StatusText("EMPTY", Modifier.padding(32.dp)) }
        }
    }
}

/** 两列快捷入口：左边方形封面，右边粗体名字，圆角浅底 */
@Composable private fun SpShortcutGrid(list: List<HomeEntry>) {
    val p = c
    Column(Modifier.padding(horizontal = room.page - 2.dp).padding(bottom = 8.dp)) {
        list.chunked(if (Screen.wide) 4 else 2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { e ->
                    Row(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(4.dp)).background(p.sheet).press(.97f, onLong = e.long, onClick = e.go),
                        verticalAlignment = Alignment.CenterVertically) {
                        e.cover(56.dp)
                        Spacer(Modifier.width(8.dp))
                        T(e.title, 13, w = 700, lines = 2, lh = 1.25f, modifier = Modifier.weight(1f).padding(end = 6.dp))
                    }
                }
                repeat((if (Screen.wide) 4 else 2) - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private fun LazyListScope.spShelf(title: String, list: List<HomeEntry>) {
    item(key = "sp_h_$title") { T(title, Fs.HEAD, w = 800, modifier = Modifier.padding(start = room.page - 2.dp, end = room.page - 2.dp, top = room.s(22.dp), bottom = 12.dp)) }
    item(key = "sp_r_$title") {
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = room.page - 2.dp), horizontalArrangement = Arrangement.spacedBy(room.card)) {
            items(list, key = { it.key }) { e ->
                Column(Modifier.width(144.dp).press(.97f, onLong = e.long, onClick = e.go)) {
                    Box(Modifier.clip(RoundedCornerShape(6.dp))) { e.cover(144.dp) }
                    Spacer(Modifier.height(8.dp))
                    T(e.title, 13, w = 700, lines = 1)
                    if (e.meta.isNotEmpty()) T(e.meta, 12, c.s, lines = 1)
                }
            }
        }
    }
}

// ======================= YT Music 主页 =======================

/** 类 YT Music 主页：分类胶囊，「快速选择」歌曲网格横向翻页，歌单 / 再听一次横滑行 */
@Composable fun YtmHome() {
    val nav = LocalNav.current
    val d = rememberHomeData()
    val quick = d.daily.ifEmpty { d.recents }.take(16)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)) {
        item {
            val chips = buildList {
                if (HomeSrc.has("daily")) add(tr("每日推荐") to { nav.push(Page.Detail("daily", "daily", "每日推荐", d.daily.firstOrNull()?.cover)) })
                if (HomeSrc.has("fm")) add(tr("私人 FM") to { nav.push(Page.Fm) })
                if (HomeSrc.has("toplists")) add(tr("排行榜") to { nav.push(Page.Playlists("top", "", "排行榜")) })
                if (HomeSrc.has("square")) add(tr("歌单广场") to { nav.push(Page.Square) })
                if (HomeSrc.has("newAlbums")) add(tr("新碟上架") to { nav.push(Page.NewAlbums) })
                add(tr("最近播放") to { nav.push(Page.Detail("recent", "recent", "最近播放")) })
            }
            LazyRow(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentPadding = PaddingValues(horizontal = room.page - 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips, key = { it.first }) { (l, go) -> ChipBtn(l, false, haptic = false, onClick = go) }
            }
        }
        if (quick.isNotEmpty()) item { YtQuickPicks(quick) }
        if (d.rec.isNotEmpty()) ytShelf(tr("推荐歌单"), d.rec.take(12).map { plEntry(nav, it, tr("${it.count} 首")) }, 148.dp)
        if (d.mine.isNotEmpty()) ytShelf(tr("你的歌单"), d.mine.map { plEntry(nav, it, tr("${it.count} 首")) }, 148.dp)
        if (d.recents.isNotEmpty()) ytShelf(tr("再听一次"), trackEntries(nav, d.recents), 120.dp)
        if (quick.isEmpty() && d.rec.isEmpty() && d.mine.isEmpty()) item { StatusText("EMPTY", Modifier.padding(32.dp)) }
    }
}

/** 「快速选择」：每页四首，横向翻页，右边露出下一页的一角 */
@Composable private fun YtQuickPicks(list: List<Track>) {
    val nav = LocalNav.current
    val p = c
    Column(Modifier.padding(top = room.s(14.dp))) {
        Row(Modifier.padding(horizontal = room.page - 2.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) { T(tr("从这些歌开始"), 12, p.s); T(tr("快速选择"), Fs.PAGE, w = 800) }
            Box(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, p.l3, RoundedCornerShape(16.dp)).press(.96f) { Ctl.playList(list, 0) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center) { T(tr("全部播放"), 13, w = 600) }
        }
        Spacer(Modifier.height(10.dp))
        val st = rememberLazyListState()
        LazyRow(Modifier.fillMaxWidth(), state = st, flingBehavior = rememberSnapFlingBehavior(st), contentPadding = PaddingValues(start = room.page - 2.dp, end = 32.dp)) {
            itemsIndexed(list.chunked(4)) { page, col ->
                Column(Modifier.fillParentMaxWidth(if (Screen.wide) .45f else .88f).padding(end = 12.dp)) {
                    col.forEachIndexed { j, t ->
                        val idx = page * 4 + j
                        Row(Modifier.fillMaxWidth().height(60.dp).press(onLong = { trackActions(nav, t) }, hover = Hov.FILL) { Ctl.tapList(list, idx) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.clip(RoundedCornerShape(3.dp))) { Cover(t.cover, 48.dp, t.title, border = false) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) { T(t.title, 15, w = 600); T(t.artist, 12, p.s) }
                            Box(Modifier.size(36.dp, 48.dp).press { trackActions(nav, t) }, contentAlignment = Alignment.Center) { NIcon(NIcons.more, 18.dp, p.s) }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.ytShelf(title: String, list: List<HomeEntry>, size: Dp) {
    item(key = "yt_h_$title") { T(title, Fs.PAGE, w = 800, modifier = Modifier.padding(start = room.page - 2.dp, end = room.page - 2.dp, top = room.s(26.dp), bottom = 12.dp)) }
    item(key = "yt_r_$title") {
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = room.page - 2.dp), horizontalArrangement = Arrangement.spacedBy(room.card - 2.dp)) {
            items(list, key = { it.key }) { e ->
                Column(Modifier.width(size).press(.97f, onLong = e.long, onClick = e.go)) {
                    Box(Modifier.clip(RoundedCornerShape(4.dp))) { e.cover(size) }
                    Spacer(Modifier.height(8.dp))
                    T(e.title, 14, w = 600, lines = 2, lh = 1.25f)
                    if (e.meta.isNotEmpty()) T(e.meta, 12, c.s, lines = 1)
                }
            }
        }
    }
}

/** YT Music「探索」标签：大按钮进新碟 / 排行榜 / 歌单广场，下面是各音源的新碟和排行榜 */
@Composable fun YtmExplore() {
    val nav = LocalNav.current
    val p = c
    val tiles = buildList {
        if (HomeSrc.has("newAlbums")) add(Triple(NIcons.disc, "新碟上架") { nav.push(Page.NewAlbums) })
        if (HomeSrc.has("toplists")) add(Triple(NIcons.chart, "排行榜") { nav.push(Page.Playlists("top", "", "排行榜")) })
        if (HomeSrc.has("square")) add(Triple(NIcons.library, "歌单广场") { nav.push(Page.Square) })
        if (HomeSrc.has("recMvs")) add(Triple(NIcons.monitor, "MV 精选") { nav.push(Page.Mvs) })
        if (HomeSrc.has("hotRadios")) add(Triple(NIcons.radio, "播客电台") { nav.push(Page.Radios) })
        if (SourceApi.loggedIn && HomeSrc.has("historyDates")) add(Triple(NIcons.clock, "历史日推") { nav.push(Page.History) })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = room.page, end = room.page, top = 6.dp, bottom = 28.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tiles.chunked(if (Screen.wide) 3 else 2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (icon, label, go) ->
                            Row(Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(8.dp)).background(p.sheet).press(.97f, onClick = go).padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically) { NIcon(icon, 20.dp, p.k); Spacer(Modifier.width(10.dp)); T(tr(label), 15, w = 600) }
                        }
                        repeat((if (Screen.wide) 3 else 2) - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        HomeSrc.plugins.filter { it.has("newAlbums") }.forEach { pl -> item(key = "ex_n" + pl.id) { PluginNewAlbums(pl.id, pl.name) } }
        HomeSrc.plugins.filter { it.has("toplists") }.forEach { pl -> item(key = "ex_c" + pl.id) { PluginCharts(pl.id, pl.name) } }
        if (tiles.isEmpty()) item { StatusText("EMPTY", Modifier.padding(32.dp)) }
    }
}

/** 主页分到对应主题；返回 true 表示已经画了主题自己的主页 */
@Composable fun ThemedHome(): Boolean {
    when {
        AppTheme.spotify -> SpotifyHome()
        AppTheme.ytm -> YtmHome()
        else -> return false
    }
    return true
}
