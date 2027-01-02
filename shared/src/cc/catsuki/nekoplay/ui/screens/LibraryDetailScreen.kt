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
import cc.catsuki.nekoplay.ui.settings.cdMeta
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
@Composable fun LibraryPage() {
    val nav = LocalNav.current
    val pls by Store.playlists.collectAsState()
    val rec by Store.recents.collectAsState()
    val prof by Store.profile.collectAsState()
    val liked = pls.firstOrNull { it.liked }
    val others = pls.filter { !it.liked }
    val ver by Store.plVersion.collectAsState()
    // 主插件（首页来源）的账号；其它插件的歌单在最下面
    val main = Plugins.main()
    val subAlbums = if (prof == null || main?.has("subAlbums") != true) null
    else rememberPageData<List<Album>>(srcKey("subAlbums"), refresh = ver) { SourceApi.subAlbums() }.value
    var albumCard by remember { mutableStateOf(Plat.prefs("ui").getInt("lib_album_style", 0) == 0) }
    var albumAll by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = room.page, end = room.page, top = room.top - 2.dp, bottom = room.page)) {
        // 设置 → 首页与曲库「曲库显示个人资料」关掉时整块不放，也不去拉资料
        if (UiPref.libProfile) item { LibraryProfileCard(main, prof) }
        item {
            Column {
                Tag("LIBRARY"); Spacer(Modifier.height(4.dp))
                val allPlugs by Plugins.list.collectAsState()
                val cfOn = remember(allPlugs, Plugins.off) { Plugins.hasFeature("coverflow") }
                Row(verticalAlignment = Alignment.Bottom) {
                    T(tr("曲库"), Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                    if (cfOn) { LinkBtn("封面墙", 14) { nav.push(Page.CoverFlow) }; Spacer(Modifier.width(6.dp)) }
                    if (prof != null && main != null) {
                        val signed by Store.signedToday.collectAsState()
                        if (!main.has("signin")) Unit
                        else if (signed) Box(Modifier.defaultMinSize(44.dp, 44.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.height(28.dp).background(c.l3).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { T(tr("已签到"), 12, c.s, 700) } }
                        else LinkBtn("签到", 14) { Store.run { nav.toast = runCatching { SourceApi.signin().also { (ok, _) -> if (ok) Store.markSigned() }.second }.getOrElse { "签到失败：${it.message}" } } }
                        if (main.has("createPlaylist")) { Spacer(Modifier.width(6.dp)); LinkBtn("新建歌单", 14) { newPlaylist(nav) } }
                    }
                    else T(tr("${two(others.size)} 个歌单"), 13, c.s, mono = true, ls = .06f, modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(room.s(10.dp))); Rule()
            }
        }
        val net = main != null
        if (net && liked != null) item { ListRow({ LikedCover(liked.cover, 56.dp, Modifier.heroAnchor("pl:${liked.id}", liked.cover, "我喜欢")) }, "我喜欢", "${two(liked.count)} 首", {
            playlistActions(nav, liked, tr("我喜欢")) }) { SharedHero.capture("pl:${liked.id}", liked.cover, "我喜欢"); nav.push(Page.Detail("liked", liked.id, "我喜欢", liked.cover)) } }
        item { ListRow({ RecentCover(rec.firstOrNull()?.cover, 56.dp, Modifier.heroAnchor("pl:recent", rec.firstOrNull()?.cover, "最近播放")) }, "最近播放", "${two(rec.size)} 首") {
            SharedHero.capture("pl:recent", rec.firstOrNull()?.cover, "最近播放"); nav.push(Page.Detail("recent", "recent", "最近播放")) } }
        // 本地下载和本机扫到的歌合成一个入口，进去再分「全部 / 下载 / 本机」
        if (Features.on("dl") || Features.on("local")) item { ListRow({ LocalMusicCover(56.dp) }, "本地音乐", localMeta()) { nav.push(Page.Local) } }
        // 12 月和 1 月摆在外面，平时从「听歌统计」里进
        if (Features.on("stats")) item { val days by Stats.days.collectAsState(); remember(days) { Recap.inSeason(Stats.today(), days) }?.let { RecapRow(it) } }
        if (Features.on("stats")) item { ListRow({ IconCover(NIcons.chart, 56.dp) }, "听歌统计", statsMeta()) { nav.push(Page.Stats) } }
        if (Features.on("recog")) item { ListRow({ IconCover(NIcons.mic, 56.dp) }, "听歌识曲", recogMeta()) { nav.push(Page.Recognize) } }
        if (Labs.on(Messages.LAB)) item(key = "inbox") { InboxRow() }
        PluginBridge.entries("nav").forEach { e ->
            item(key = "pe_${e.pid}_${e.id}") { ListRow({ IconCover(pluginIcon(e.icon), 56.dp) }, e.title, e.sub.ifEmpty { Plugins.nameOf(e.pid) }) { nav.push(Page.PluginPage(e.pid, e.route)) } }
        }
        if (CdLib.available) item {
            val cdDrives by CdLib.drives.collectAsState()
            val cdDiscs by CdLib.discs.collectAsState()
            val cd = cdDiscs.values.firstOrNull()
            if (cdDrives.isNotEmpty()) ListRow({ if (cd?.cover != null) Cover(cd.cover, 56.dp, cd.title) else IconCover(NIcons.disc, 56.dp) }, "CD", cdMeta()) { nav.push(Page.Cd) }
        }
        if (Features.on("davmusic")) item { ListRow({ IconCover(NIcons.cloud, 56.dp) }, "WebDAV 音乐", if (DavMusic.ready) "浏览网盘里的歌" else "填好地址后直接播放网盘里的歌") { nav.push(Page.Dav) } }
        // 本机的喜欢和歌单：不需要账号
        item {
            val ll by LocalLib.liked.collectAsState()
            val lls by LocalLib.lists.collectAsState()
            Column {
                Column(Modifier.padding(top = room.s(26.dp), bottom = 8.dp)) { TagRow("ON THIS DEVICE", 12.dp) { LinkBtn("新建本地歌单", 13) { newLocalPlaylist(nav) } } }
                ListRow({ LikedCover(ll.firstOrNull { it.cover != null }?.cover, 56.dp) }, "本机喜欢", if (ll.isEmpty()) "本地歌和没登录的来源点喜欢会记在这里" else "${two(ll.size)} 首", { localLikedActions(nav) }) {
                    nav.push(Page.Detail("llike", "llike", "本机喜欢")) }
                lls.forEach { l ->
                    ListRow({ Cover(l.tracks.firstOrNull { it.cover != null }?.cover, 56.dp, l.name) }, l.name, "本地歌单 · ${two(l.tracks.size)} 首", onLong = {
                        localPlaylistActions(nav, l.id, l.name) }) { nav.push(Page.Detail("lpl", l.id, l.name)) }
                }
            }
        }
        // 个人资料关着时，没登录的人从这里登录
        if (!UiPref.libProfile && main != null && prof == null && main.canLogin) item {
            Column(Modifier.padding(vertical = 24.dp)) {
                T("NOT LOGGED IN", 12, c.s, mono = true, lines = 2, ls = .06f, lh = 1.7f)
                Spacer(Modifier.height(12.dp)); ActionRow { PrimaryBar("登录" + main.name, NIcons.chevronRight, Modifier.weight(1f)) { nav.push(Page.PluginLogin(main.id)) } }
            }
        }
        if (main != null && prof != null && main.has("cloud")) {
            item { ListRow({ IconCover(NIcons.cloud, 56.dp) }, "云盘", "自己上传的歌") { nav.push(Page.Detail("cloud", "cloud", "云盘")) } }
        }
        val made = if (net) others.filter { it.mine } else emptyList(); val faved = if (net) others.filter { !it.mine } else emptyList()
        val albums = if (net) subAlbums ?: emptyList() else emptyList()
        if (albums.isNotEmpty()) {
            fun openAl(al: Album) { SharedHero.capture("alb:${al.id}", al.pic, al.name); nav.push(Page.Album(al.id, al.name, al.pic)) }
            fun longAl(al: Album) = albumActions(nav, al, subbed = true)
            item {
                Column(Modifier.padding(top = room.s(26.dp), bottom = 6.dp)) {
                    TagRow("ALBUMS · 专辑", 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            T(trKnown("${two(albums.size)} 张"), 12, c.s, mono = true)
                            LinkBtn(if (albumCard) "列表" else "卡片", 12) {
                                albumCard = !albumCard
                                Plat.prefs("ui").edit().putInt("lib_album_style", if (albumCard) 0 else 1).apply()
                            }
                            if (albumCard || albums.size > 5) {
                                LinkBtn(if (albumAll) "收起" else "全部", 12) { albumAll = !albumAll }
                            }
                        }
                    }
                    if (albumCard && !albumAll) {
                        Spacer(Modifier.height(14.dp))
                        val als = rememberLazyListState()
                        DesktopHorizontalArrows(als) { m ->
                            LazyRow(Modifier.fillMaxWidth().then(m), als, horizontalArrangement = Arrangement.spacedBy(room.card - 2.dp)) {
                                items(albums, key = { "al" + it.id }, contentType = { "albumCard" }) { al ->
                                    Column(Modifier.width(124.dp).press(onLong = { longAl(al) }) { openAl(al) }) {
                                        Cover(al.pic, 124.dp, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name))
                                        Spacer(Modifier.height(8.dp))
                                        T(al.name, 14, w = 700, lines = 1)
                                        val sub = al.artist.ifEmpty { if (al.size > 0) "${al.size} 首" else "" }
                                        if (sub.isNotEmpty()) T(sub, 12, c.s, lines = 1, modifier = Modifier.padding(top = 2.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (albumCard && albumAll) {
                val cols = if (Screen.wide) 5 else if (Screen.narrow) 2 else 3
                val rows = albums.chunked(cols)
                itemsIndexed(rows, key = { idx, r -> "al_grid_${idx}_${r.first().id}" }, contentType = { _, _ -> "albumGridRow" }) { idx, row ->
                    Row(Modifier.fillMaxWidth().padding(top = if (idx == 0) 8.dp else 14.dp), horizontalArrangement = Arrangement.spacedBy(room.card - 2.dp)) {
                        row.forEach { al ->
                            Column(Modifier.weight(1f).press(onLong = { longAl(al) }) { openAl(al) }) {
                                CoverFill(al.pic, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name))
                                Spacer(Modifier.height(8.dp))
                                T(al.name, 14, w = 700, lines = 1)
                                val sub = al.artist.ifEmpty { if (al.size > 0) "${al.size} 首" else "" }
                                if (sub.isNotEmpty()) T(sub, 12, c.s, lines = 1, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (!albumCard) {
                val shown = if (albumAll) albums else albums.take(5)
                items(shown, key = { "al_row_" + it.id }, contentType = { "albumRow" }) { al ->
                    ListRow({ Cover(al.pic, 56.dp, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name)) }, al.name, "专辑 · " + listOf(al.artist,
                        if (al.size > 0) "${al.size} 首" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                        onLong = { longAl(al) }) { openAl(al) }
                }
            }
        }
        if (made.isNotEmpty()) item { Column(Modifier.padding(top = room.s(26.dp), bottom = 8.dp)) { TagRow("CREATED", 12.dp) { T(trKnown("${two(made.size)} 个"), 13, c.s, mono = true) } } }
        items(made, key = { it.id }, contentType = { "pl" }) { p ->
            ListRow({ PlaylistCover(p.cover, 56.dp, p.name, p.creatorAvatar ?: prof?.avatar, Modifier.heroAnchor("pl:${p.id}", p.cover, p.name)) }, p.name, playlistMeta(p, prof?.name), onLong = {
                playlistActions(nav, p) }) { SharedHero.capture("pl:${p.id}", p.cover, p.name); nav.push(Page.Detail("pl", p.id, p.name, p.cover)) } }
        if (faved.isNotEmpty()) item { Column(Modifier.padding(top = room.s(26.dp), bottom = 8.dp)) { TagRow("COLLECTED", 12.dp) { T(trKnown("${two(faved.size)} 个"), 13, c.s, mono = true) } } }
        items(faved, key = { it.id }, contentType = { "pl" }) { p ->
            ListRow({ PlaylistCover(p.cover, 56.dp, p.name, p.creatorAvatar, Modifier.heroAnchor("pl:${p.id}", p.cover, p.name)) }, p.name, playlistMeta(p, prof?.name), onLong = {
                playlistActions(nav, p) }) { SharedHero.capture("pl:${p.id}", p.cover, p.name); nav.push(Page.Detail("pl", p.id, p.name, p.cover)) } }
        // 没有任何插件：本体只剩本地功能
        if (main == null) item {
            Column(Modifier.padding(vertical = 24.dp)) {
                EmptyNote("NO SOURCE", "到 设置 → 插件 导入音源脚本后，这里会出现它的歌单")
                Spacer(Modifier.height(12.dp)); ActionRow { PrimaryBar("管理插件", NIcons.chevronRight, Modifier.weight(1f)) { nav.push(Page.PluginMgr) } }
            }
        }
        pluginLibrary(nav, except = main?.id)
        // 手机在 设置 → 首页与曲库 里关掉了顶栏：顶栏上的搜索和设置挪到曲库最底下，免得找不到设置
        if (!Plat.isDesktop && !Screen.wide && !UiPref.showTopBar) item(key = "topbar_off_entries") {
            Column(Modifier.padding(top = room.s(26.dp))) {
                Column(Modifier.padding(bottom = 8.dp)) { Tag("MORE") }
                ListRow({ IconCover(NIcons.search, 56.dp) }, "搜索", "顶栏关着时从这里搜歌") { nav.push(Page.Search) }
                ListRow({ IconCover(NIcons.gear, 56.dp) }, "设置", "顶栏可以在 设置 → 首页与曲库 里打开") { nav.push(Page.Settings) }
            }
        }
    }
    }
}

// ======================= 列表详情 =======================
@Composable fun DetailPage(p: Page.Detail) {
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    var err by remember { mutableStateOf<String?>(null) }
    val ver by Store.plVersion.collectAsState()
    val pls by Store.playlists.collectAsState()
    val otherPls by PluginStore.playlists.collectAsState()
    val ownPl = if (p.kind == "pl" || p.kind == "liked") (pls + otherPls.values.flatten()).firstOrNull { it.id == p.id && it.mine } else null
    val mine = ownPl != null || p.kind == "lpl"
    val localLists by LocalLib.lists.collectAsState()
    val localPl = if (p.kind == "lpl") localLists.firstOrNull { it.id == p.id } else null
    // 编辑过名称、封面、简介后详情页跟着变：本机歌单读 LocalLib，账号歌单读刷新后的歌单列表
    val shownTitle = localPl?.name ?: ownPl?.name?.takeIf { p.kind == "pl" } ?: p.title
    val shownDesc = (localPl?.desc ?: ownPl?.desc.takeIf { p.kind == "pl" }).orEmpty()
    val canEdit = remember(p.kind, p.id, ownPl, localPl != null) { PlaylistEdit.canEdit(p.kind, p.id) }
    var editing by remember(p.id) { mutableStateOf(false) }
    LaunchedEffect(p.id) { if (PlaylistEdit.pending == p.id) { PlaylistEdit.pending = null; if (PlaylistEdit.canEdit(p.kind, p.id)) editing = true } }
    var tries by remember(p.id) { mutableIntStateOf(0) }
    // 最近播放看的是哪个账号的；null 是本机记录
    val recentPid = p.id.takeIf { p.kind == "recent" && it != "recent" }
    val newSongSrc = if (p.kind == "newsong") BrowseSource.plugin("newSongs") else null
    var accountPlays by remember(p.id) { mutableStateOf<List<RecentEntry>?>(null) }
    val tracks by produceState<List<Track>?>(null, p, ver, tries, newSongSrc) {
        err = null
        // 先显示存下的，联网拿到再换；没拿到又什么都没有才写「加载失败」
        suspend fun keep(load: suspend () -> List<Track>) =
            keepFresh({ value != null }, load, { e -> if (value == null) err = e.message ?: "$e" }) { v, _ -> err = null; if (v != value) value = v }
        when (p.kind) {
            "daily" -> Store.daily.collect { value = it }
            "recent" -> {
                value = emptyList()
                if (recentPid != null) keepFresh({ accountPlays != null }, { accountRecent(recentPid) }, { e -> if (accountPlays == null) err = e.message ?: "$e" }) { v, _ ->
                    err = null; accountPlays = RecentPages.of(v)
                }
            }
            "llike" -> LocalLib.liked.collect { value = it }
            "lpl" -> LocalLib.lists.collect { l -> value = l.firstOrNull { it.id == p.id }?.tracks ?: emptyList() }
            "simi" -> keep { SourceApi.simiSongs(p.id) }
            "newsong" -> keep { SourceApi.newSongs(p.id.toIntOrNull() ?: 0) }
            "hist" -> keep { SourceApi.historySongs(p.id) }
            "cloud" -> keep { SourceApi.cloud() }
            "radio" -> keep { SourceApi.radioPrograms(p.id) }
            else -> {
                withContext(Dispatchers.IO) { Store.cachedTracks(p.id) }?.let { value = it }
                keep { Store.tracksOf(p.id, refresh = true) }
            }
        }
    }
    val isRecent = p.kind == "recent"
    val localPlays by Store.recentEntries.collectAsState()
    val history = if (recentPid != null) accountPlays.orEmpty() else localPlays
    var visible by remember(p.id) { mutableIntStateOf(RecentPages.PAGE_SIZE) }
    val searchAll = nav.pageFilterOn && nav.pageFilterQuery.isNotBlank()
    val recentEntries by produceState<List<RecentEntry>>(emptyList(), isRecent, history, visible to searchAll) {
        if (isRecent) value = withContext(Dispatchers.IO) { history.take(if (searchAll) history.size else visible) }
    }
    val dayGroups = remember(isRecent, recentEntries) { if (isRecent) Store.groupRecentByDay(recentEntries) else emptyList() }
    var collapsedDays by remember(p.id) { mutableStateOf(emptySet<String>()) }
    val orderRev by PlaylistOrder.rev.collectAsState()
    val rawList = if (isRecent) remember(dayGroups) { dayGroups.flatMap { g -> g.entries.map { it.track } } } else (tracks ?: emptyList())
    val list = remember(p.id, p.kind, rawList, orderRev) { if (isRecent || p.kind == "lpl" || p.kind == "llike") rawList else PlaylistOrder.apply(p.id, rawList) }
    // 歌单排序 / 多选管理：从曲目长按菜单进入，值是长按的那首歌（进入后默认选中），null 表示没在管理
    var manageFrom by remember(p.id) { mutableStateOf<String?>(null) }
    // 歌单内自适应搜索：由顶栏搜索按钮开关，只影响显示，点歌仍按整张列表播放
    val filterOn = nav.pageFilterOn && nav.stack.lastOrNull() == p
    val fq = if (filterOn) nav.pageFilterQuery else ""
    val filtering = filterOn && fq.isNotBlank()
    val hitIdx = remember(list, fq, filtering) { if (filtering) TrackFilter.indices(list, fq) else null }
    // 分页只影响展示。播放整份历史、整天或指定行时按完整分组计算位置。
    val playScope = rememberCoroutineScope()
    var playJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun playHistory(day: String? = null, row: Int? = null, shuffle: Boolean = false) {
        playJob?.cancel()
        playJob = playScope.launch {
            val (queue, start) = withContext(Dispatchers.IO) {
                val groups = Store.groupRecentByDay(history)
                val group = groups.firstOrNull { it.day == day }
                if (group != null && row == null) group.entries.map { it.track } to 0
                else groups.flatMap { g -> g.entries.map { it.track } } to ((group?.startIndex ?: 0) + (row ?: 0))
            }
            if (start in queue.indices) Ctl.playList(queue, start, shuffle)
        }
    }
    val dls = rememberLazyListState()
    if (Plat.isDesktop && !isRecent && !UiPref.lowMem && list.isNotEmpty()) PrefetchTrackCovers(dls, list, hitIdx)
    LaunchedEffect(list, p.kind) {
        if (!isRecent && p.kind != "llike" && p.kind != "lpl" && list.isNotEmpty()) {
            TrackPrivilegeCache.prefetch(list.take(200).map { it.id })
        }
    }
    LaunchedEffect(filterOn) { if (filterOn && dls.firstVisibleItemIndex > 0) dls.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
    // 底部留出右下角定位按钮的高度，翻到底时最后一行不被压住
    LazyColumn(Modifier.fillMaxSize(), dls, contentPadding = PaddingValues(start = room.page, end = room.page, top = room.top, bottom = LOCATE_CLEARANCE)) {
        item {
            Column {
                if (p.kind == "daily") { DailyTabs(nav, 0); Spacer(Modifier.height(18.dp)) }
                if (isRecent) RecentTabs(nav, p.id, Modifier.padding(bottom = 18.dp))
                if (p.kind == "newsong") BrowseSourceBar("newSongs")
                Tag(when (p.kind) { "daily" -> "DAILY MIX"; "pl" -> "PLAYLIST"; "recent" -> "RECENT HISTORY"; "simi" -> "SIMILAR"; "newsong" -> "NEW SONGS"; "hist" -> "DAILY MIX"
                "cloud" -> "CLOUD"; "radio" -> "PODCAST"; else -> "COLLECTION" })
                Spacer(Modifier.height(12.dp))
                Row(Modifier.height(112.dp)) {
                    val heroUrl = (if (localPl != null) localPl.shownCover else ownPl?.cover?.takeIf { p.kind == "pl" } ?: p.cover) ?: list.firstOrNull()?.cover
                    val heroMod = Modifier.heroAnchor("pl:${p.id}", heroUrl, p.title, isTarget = true).geomReveal("pl:${p.id}")
                    when {
                        p.kind == "liked" -> LikedCover(heroUrl, 112.dp, heroMod)
                        p.kind == "recent" -> RecentCover(list.firstOrNull()?.cover, 112.dp, heroMod)
                        else -> Cover(heroUrl, 112.dp, p.title, modifier = heroMod)
                    }
                    Spacer(Modifier.width(room.s(16.dp)))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        T(trKnown(shownTitle), 24, w = 800, lines = 2, lh = 1.25f)
                        Spacer(Modifier.height(4.dp))
                        val metaText = when {
                            isRecent -> if (recentEntries.isEmpty()) "00 条" else "${two(history.size)} 条 · ${fmt((history as? RecentPages)?.duration ?: history.sumOf { it.track.durationMs })}"
                            tracks == null -> "LOADING"
                            else -> listMeta(list)
                        }
                        T(trKnown(metaText), 12, c.s, mono = true, ls = .04f)
                        // 每日推荐：说明文字紧跟在曲目数下面，底部放「历史日推」入口，和封面底边对齐，不再单独掉一行
                        val dailyHist = p.kind == "daily" && dailyHistoryOn()
                        if (dailyHist) Spacer(Modifier.height(4.dp)) else Spacer(Modifier.weight(1f))
                        T(trKnown(when (p.kind) { "daily" -> "每日更新"; "recent" -> if (recentPid != null) "账号记录 · 按天划分" else "本机记录 · 按天划分"; "simi" -> "相似推荐"; "newsong" -> "新歌速递"; "hist" -> "历史日推"
                        "cloud" -> "音乐云盘"; "radio" -> "播客电台"; "llike", "lpl" -> "本机"; else -> Plugins.sourceName(p.id) ?: "在线歌单" }), 13, c.s)
                        if (dailyHist) { Spacer(Modifier.weight(1f)); DailyHistoryBtn(nav) }
                    }
                }
                if (shownDesc.isNotBlank()) { Spacer(Modifier.height(12.dp)); T(shownDesc, 13, c.s, lines = 3, lh = 1.45f) }
                Spacer(Modifier.height(room.s(16.dp)))
                ActionRow {
                    PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { if (isRecent) playHistory() else Ctl.playList(list, 0) }
                    Spacer(Modifier.width(10.dp))
                    OutlineBtn("随机播放") { if (isRecent) playHistory(shuffle = true) else Ctl.playList(list, 0, shuffle = true) }
                    if (!isRecent && list.isNotEmpty() && Plat.isDesktop) {
                        Spacer(Modifier.width(10.dp))
                        TipBox("排序与多选") {
                            Box(Modifier.size(48.dp).press(.96f, true) {
                                manageFrom = ""
                            }.nbf(1.dp, c.k), contentAlignment = Alignment.Center) { NIcon(NIcons.sliders, 20.dp) }
                        }
                    }
                    if (!isRecent && list.isNotEmpty() && Features.on("dl")) {
                        Spacer(Modifier.width(10.dp))
                        TipBox("下载全部") {
                            Box(Modifier.size(48.dp).press(.96f, true) {
                                downloadSheet(nav, list)
                            }.nbf(1.dp, c.k), contentAlignment = Alignment.Center) { NIcon(NIcons.download, 20.dp) }
                        }
                    }
                    if (canEdit) { Spacer(Modifier.width(10.dp)); PlaylistEditBtn { editing = true } }
                    if (p.kind == "cloud" && CloudUpload.targets().isNotEmpty()) { Spacer(Modifier.width(10.dp)); OutlineBtn("上传") { nav.push(Page.CloudUp) } }
                    // 别人的歌单：所在音源已登录且支持收藏能力时显示收藏按钮
                    val plSrc = if (p.kind == "pl") Plugins.get(Plugins.pidOf(p.id)) else null
                    val plLoggedIn = plSrc != null &&
                        ((plSrc.id == Plugins.main()?.id && SourceApi.loggedIn) || PluginStore.accounts.value[plSrc.id] != null)
                    if (p.kind == "pl" && plLoggedIn && !mine && plSrc.has("subscribePlaylist")) {
                        val subbed by produceState<Boolean?>(null, p.id) { value = runCatching { SourceApi.playlistSubscribed(p.id) }.getOrNull() }
                        Spacer(Modifier.width(10.dp))
                        FollowBtn(subbed ?: false, "收藏", "已收藏", ready = subbed != null) { on -> SourceApi.subscribePlaylist(p.id, on); Store.refreshPlaylists(); PluginStore.refresh() }
                    }
                    if (p.kind == "pl" && plLoggedIn && plSrc.has("sharedPlaylistContributors")) {
                        Spacer(Modifier.width(10.dp))
                        OutlineBtn("协作者") { sharedPlaylistSheet(nav, p.id, mine) }
                    }
                }
                if (filterOn) {
                    Spacer(Modifier.height(12.dp))
                    TrackFilterBar(fq, hitIdx?.size ?: list.size, list.size, p.searchPlaceholder(), onGlobalSearch = { nav.push(Page.Search) }) { nav.pageFilterQuery = it }
                }
                Spacer(Modifier.height(room.s(12.dp))); Rule()
                val gap = Modifier.padding(vertical = 28.dp)
                if (err != null) LoadFail(err, gap) { tries++ }
                else if (if (recentPid != null) accountPlays == null else !isRecent && tracks == null) StatusText("LOADING", gap)
                else if (list.isEmpty()) StatusText("NO TRACKS", gap)
                else if (hitIdx?.isEmpty() == true) StatusText("NO MATCH", gap)
            }
        }
        if (isRecent) {
            dayGroups.forEach { grp ->
                // 搜索时只留有命中的天，并且全部展开
                val shown = if (filtering) grp.entries.withIndex().filter { TrackFilter.match(it.value.track, fq) } else grp.entries.withIndex().toList()
                if (shown.isEmpty()) return@forEach
                val collapsed = !filtering && grp.day in collapsedDays
                item(key = "day_hdr_${grp.day.ifEmpty { "legacy" }}", contentType = "dayHeader") {
                    RecentDayHeader(
                        grp = grp,
                        collapsed = collapsed,
                        onToggle = { collapsedDays = if (collapsed) collapsedDays - grp.day else collapsedDays + grp.day },
                        onPlayDay = { playHistory(grp.day) },
                    )
                }
                if (!collapsed) {
                    items(
                        shown,
                        key = { (i, e) -> "rec_${grp.day}_${i}_${e.track.id}_${e.playedAt}" },
                        contentType = { "track" },
                    ) { (i, e) ->
                        TrackRow(e.track, st.current?.id == e.track.id, label = recentLabel(e), scrollState = dls, onLong = { trackActions(nav, e.track) }) {
                            playHistory(grp.day, i)
                        }
                    }
                }
            }
            if (!searchAll && recentEntries.size < history.size) item {
                LaunchedEffect(recentEntries.size) { visible = recentEntries.size + RecentPages.PAGE_SIZE }
            }
        } else {
            items(hitIdx?.size ?: list.size, key = { row ->
                val i = hitIdx?.get(row) ?: row
                "$i-${list[i].id}"
            }, contentType = { "track" }) { row ->
                val i = hitIdx?.get(row) ?: row
                val t = list[i]
                TrackRow(t, st.current?.id == t.id, scrollState = dls, num = i + 1, numDigits = list.size.toString().length, onLong = {
                    trackActions(nav, t, if (mine) p.id else null, onPinTop = { playlistPinTop(nav, p, t, list) }, onManage = { manageFrom = t.id })
                }) { Ctl.playList(list, i) }
            }
        }
    }
    val targetIdx = remember(isRecent, dayGroups, collapsedDays, list, hitIdx, st.current?.id) {
        val curId = st.current?.id ?: return@remember -1
        if (!isRecent) (hitIdx?.indexOfFirst { list[it].id == curId } ?: list.indexOfFirst { it.id == curId }).let { if (it < 0) -1 else it + 1 }
        else {
            var pos = 1
            var found = -1
            for (g in dayGroups) {
                val es = if (hitIdx != null) g.entries.filter { TrackFilter.match(it.track, fq) } else g.entries
                if (es.isEmpty()) continue
                pos++ // day header
                if (hitIdx != null || g.day !in collapsedDays) {
                    val idx = es.indexOfFirst { it.track.id == curId }
                    if (idx >= 0) { found = pos + idx; break }
                    pos += es.size
                }
            }
            found
        }
    }
    LocateBtn(dls, targetIdx)
    if (editing && manageFrom == null) PlaylistEditView(p, onManage = { manageFrom = "" }) { editing = false }
    manageFrom?.let { from ->
        PlaylistManageView(list, mine || p.kind == "llike", { playlistReorder(nav, p, list, it) }, { playlistRemoveMany(nav, p, it) }, initialSelected = from) { manageFrom = null }
    }
    }
}

@Composable private fun RecentDayHeader(grp: RecentDayGroup, collapsed: Boolean, onToggle: () -> Unit, onPlayDay: () -> Unit) {
    val label = remember(grp.day) { Store.dayLabel(grp.day) }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().press(onClick = onToggle).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Tag(trKnown(label))
            Spacer(Modifier.width(8.dp))
            T(if (collapsed) "▸" else "▾", 12, c.s, mono = true)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp).height(1.dp).background(if (Look.flat) Color.Transparent else c.l3))
            T(trKnown("${two(grp.entries.size)} 首"), 12, c.s, mono = true)
            Spacer(Modifier.width(8.dp))
            LinkBtn("播放当天", 12, onClick = onPlayDay)
        }
    }
}

// ======================= 搜索 =======================
