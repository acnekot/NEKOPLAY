package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

// ======================= 操作菜单（底部弹出） =======================
@Composable fun ArtistPage(pg: Page.Artist) {
    // 本地 / WebDAV 歌曲的歌手、空 id 没有歌手页
    var gone by remember(pg.id) { mutableStateOf(!Plugins.isPlugin(pg.id) || pg.id == "0") }
    if (gone) { ArtistGonePage(); return }
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    var err by remember { mutableStateOf<String?>(null) }
    // 从专辑、MV 返回时先显示上次的结果（PageMemo），不再整页回到 LOADING
    var tries by remember(pg.id) { mutableIntStateOf(0) }
    val info by rememberPageData<Artist>("artist:${pg.id}", { e, had -> if (artistGone(e)) gone = true else if (!had) err = e.message; null }, tries) { err = null; artistPageFetch(pg.id).also { ArtistFollow.note(pg.id, it.followed) } }
    val albums = rememberPageData<List<Album>>("artistAlbums:${pg.id}") { SourceApi.artistAlbums(pg.id) }.value ?: emptyList()
    val mvs = rememberPageData<List<Mv>>("artistMvs:${pg.id}") { SourceApi.artistMvs(pg.id) }.value ?: emptyList()
    val login = SourceApi.loggedIn
    val simi = rememberPageData<List<Artist>>("artistSimi:${pg.id}:$login") { if (login) SourceApi.simiArtists(pg.id) else emptyList() }.value ?: emptyList()
    var expand by remember { mutableStateOf(false) }
    val a = info
    val hot = a?.hot ?: emptyList()
    val filterOn = nav.pageFilterOn && nav.stack.lastOrNull() == pg
    val fq = if (filterOn) nav.pageFilterQuery else ""
    val filtering = filterOn && fq.isNotBlank()
    val hitHot = remember(hot, fq, filtering) { if (filtering) TrackFilter.indices(hot, fq) else null }
    val hitAlbums = remember(albums, fq, filtering) { if (filtering) albums.filter { TrackFilter.matchText(it.name, it.year, query = fq) } else albums }
    val hitMvs = remember(mvs, fq, filtering) { if (filtering) mvs.filter { TrackFilter.matchText(it.name, it.artist, query = fq) } else mvs }
    val totalCount = hot.size + albums.size + mvs.size
    val hitCount = (hitHot?.size ?: hot.size) + hitAlbums.size + hitMvs.size
    val als = rememberLazyListState()
    LaunchedEffect(filterOn) { if (filterOn && als.firstVisibleItemIndex > 0) als.scrollToItem(0) }
    val p = c
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), als, contentPadding = pagePadding(bottom = LOCATE_CLEARANCE)) {
        item {
            Column {
                Tag("ARTIST"); Spacer(Modifier.height(12.dp))
                Row(Modifier.height(112.dp)) {
                    Cover(a?.pic, 112.dp, pg.name, modifier = Modifier.heroAnchor("art:${pg.id}", a?.pic, pg.name, isTarget = true).geomReveal("art:${pg.id}"))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        T(pg.name, 24, w = 800, lines = 2, lh = 1.25f)
                        Spacer(Modifier.height(4.dp))
                        T(if (a == null) "LOADING" else "${two(a.songs)} 首 · ${two(a.albums)} 张专辑", 12, p.s, mono = true, ls = .04f)
                        Spacer(Modifier.weight(1f)); T("${Plugins.sourceName(pg.id) ?: tr("在线音源")} · ${tr("歌手")}", 13, p.s)
                    }
                }
                val brief = a?.brief
                if (!brief.isNullOrBlank()) Box(Modifier.padding(top = 14.dp).press { expand = !expand }) {
                    T(brief, 13, p.s, lines = if (expand) 40 else 3, lh = 1.6f)
                }
                Spacer(Modifier.height(16.dp))
                ActionRow {
                    PrimaryBar("播放热门歌曲", NIcons.play, Modifier.weight(1f)) { Ctl.playList(hot, 0) }
                    Spacer(Modifier.width(10.dp)); OutlineBtn("随机播放") { Ctl.playList(hot, 0, shuffle = true) }
                    if (SourceApi.loggedIn && a != null) {
                        Spacer(Modifier.width(10.dp))
                        FollowBtn(ArtistFollow.on(pg.id), "关注", "已关注") { on -> SourceApi.followArtist(pg.id, on); ArtistFollow.note(pg.id, on) }
                    }
                }
                if (filterOn) {
                    Spacer(Modifier.height(12.dp))
                    TrackFilterBar(fq, hitCount, totalCount, pg.searchPlaceholder(), onGlobalSearch = { nav.push(Page.Search) }) { nav.pageFilterQuery = it }
                }
                if (err != null) LoadFail(err, Modifier.padding(vertical = 24.dp)) { tries++ }
                if (filtering && hitCount == 0) StatusText("NO MATCH", Modifier.padding(vertical = 24.dp))
                if (hitAlbums.isNotEmpty()) {
                    Spacer(Modifier.height(room.s(26.dp)))
                    TagRow("ALBUMS", 12.dp) {
                        T(if (!filtering && (info?.albums ?: 0) > albums.size) "${two(info!!.albums)} 张" else "${two(hitAlbums.size)} 张", 13, p.s, mono = true)
                        Spacer(Modifier.width(8.dp))
                        LinkBtn("全部", 13) { nav.push(Page.ArtistAlbums(pg.id, pg.name)) }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        if (hitAlbums.isNotEmpty()) item {
            LazyRow(Modifier.fillMaxWidth().layoutNoPad(room.page), contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                items(hitAlbums, key = { it.id }) { al ->
                    Column(Modifier.width(120.dp).press(onLong = { albumActions(nav, al) }) {
                        SharedHero.capture("alb:${al.id}", al.pic, al.name); nav.push(Page.Album(al.id, al.name, al.pic))
                    }) {
                        Cover(al.pic, 120.dp, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name)); Spacer(Modifier.height(8.dp))
                        T(al.name, 15, w = 700, lh = 1.35f); T(listOf(al.year, if (al.size > 0) "${al.size} 首" else "").filter { it.isNotEmpty() }.joinToString(" · "), 13, p.s)
                    }
                }
            }
        }
        if (hitMvs.isNotEmpty()) {
            item { Column(Modifier.padding(top = room.s(26.dp), bottom = 12.dp)) { TagRow("MV", 12.dp) { T("${two(hitMvs.size)} 支", 13, p.s, mono = true) } } }
            item {
                LazyRow(Modifier.fillMaxWidth().layoutNoPad(room.page), contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                    items(hitMvs, key = { "mv" + it.id }) { mv -> MvCard(mv, 200.dp) { nav.push(Page.Mv(mv.id, mv.name, mv.artist)) } }
                }
            }
        }
        if (!filtering && simi.isNotEmpty()) {
            item { Column(Modifier.padding(top = room.s(26.dp), bottom = 12.dp)) { TagRow("SIMILAR", 12.dp) { T("${two(simi.size)} 位", 13, p.s, mono = true) } } }
            item {
                LazyRow(Modifier.fillMaxWidth().layoutNoPad(room.page), contentPadding = PaddingValues(horizontal = room.page), horizontalArrangement = Arrangement.spacedBy(room.card)) {
                    items(simi, key = { "s" + it.id }) { ar -> Column(Modifier.width(88.dp).press { nav.push(Page.Artist(ar.id, ar.name)) }) { Cover(ar.pic, 88.dp, ar.name); Spacer(Modifier.height(6.dp)); T(ar.name, 13, w = 700) } }
                }
            }
        }
        val hotRows = hitHot ?: hot.indices.toList()
        if (!filtering || hotRows.isNotEmpty()) {
            item { Column(Modifier.padding(top = room.s(26.dp), bottom = 8.dp)) { TagRow("HOT SONGS", 12.dp) { T("${two(hotRows.size)} 首", 13, p.s, mono = true) } } }
        }
        if (a == null && err == null) item { StatusText("LOADING", Modifier.padding(vertical = 24.dp)) }
        else if (a != null && hot.isEmpty()) item { StatusText("NO TRACKS", Modifier.padding(vertical = 24.dp)) }
        items(hotRows, key = { i -> rowKey(i, hot[i].id) }) { i ->
            val t = hot[i]
            TrackRow(t, st.current?.id == t.id, onLong = { trackActions(nav, t) }) { Ctl.playList(hot, i) }
        }
    }
    val hotIdx = hitHot ?: hot.indices.toList()
    LocateTail(als, hotIdx.size, hotIdx.indexOfFirst { hot[it].id == st.current?.id })
    }
}

// ======================= 专辑页 =======================
@Composable fun AlbumPage(pg: Page.Album) {
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    var err by remember { mutableStateOf<String?>(null) }
    var tries by remember(pg.id) { mutableIntStateOf(0) }
    val data by rememberPageData<Pair<Album, List<Track>>>("album:${pg.id}", { e, had -> if (!had) err = e.message; null }, tries) { err = null; SourceApi.album(pg.id) }
    val list = data?.second ?: emptyList()
    val al = data?.first
    val filterOn = nav.pageFilterOn && nav.stack.lastOrNull() == pg
    val fq = if (filterOn) nav.pageFilterQuery else ""
    val filtering = filterOn && fq.isNotBlank()
    val hitIdx = remember(list, fq, filtering) { if (filtering) TrackFilter.indices(list, fq) else null }
    val als = rememberLazyListState()
    LaunchedEffect(filterOn) { if (filterOn && als.firstVisibleItemIndex > 0) als.scrollToItem(0) }
    val p = c
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), als, contentPadding = pagePadding(bottom = LOCATE_CLEARANCE)) {
        item {
            Column {
                Tag("ALBUM"); Spacer(Modifier.height(12.dp))
                Row(Modifier.height(112.dp)) {
                    Cover(al?.pic ?: pg.cover, 112.dp, pg.name, modifier = Modifier.heroAnchor("alb:${pg.id}", al?.pic ?: pg.cover, pg.name, isTarget = true).geomReveal("alb:${pg.id}"))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        T(pg.name, 24, w = 800, lines = 2, lh = 1.25f)
                        Spacer(Modifier.height(4.dp))
                        T(if (data == null) "LOADING" else listMeta(list) + (if (al?.year?.isNotEmpty() == true) " · ${al.year}" else ""), 12, p.s, mono = true, ls = .04f)
                        Spacer(Modifier.weight(1f))
                        val ar = list.firstOrNull()?.artists?.firstOrNull()
                        T(al?.artist?.ifEmpty { null } ?: ar?.second ?: "", 13, p.s, underline = ar != null, modifier = Modifier.press { if (ar != null) nav.push(Page.Artist(ar.first, ar.second)) })
                    }
                }
                Spacer(Modifier.height(16.dp))
                ActionRow {
                    PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { Ctl.playList(list, 0) }
                    Spacer(Modifier.width(10.dp)); OutlineBtn("随机播放") { Ctl.playList(list, 0, shuffle = true) }
                    if (SourceApi.loggedIn) {
                        val subbed by produceState<Boolean?>(null, pg.id) { value = runCatching { SourceApi.subAlbums().any { it.id == pg.id } }.getOrDefault(false) }
                        Spacer(Modifier.width(10.dp)); FollowBtn(subbed ?: false, "收藏", "已收藏", ready = subbed != null) { on -> SourceApi.subAlbum(pg.id, on); Store.refreshPlaylists() }
                    }
                }
                if (filterOn) {
                    Spacer(Modifier.height(12.dp))
                    TrackFilterBar(fq, hitIdx?.size ?: list.size, list.size, pg.searchPlaceholder(), onGlobalSearch = { nav.push(Page.Search) }) { nav.pageFilterQuery = it }
                }
                Spacer(Modifier.height(12.dp)); Rule()
                val gap = Modifier.padding(vertical = 24.dp)
                if (err != null) LoadFail(err, gap) { tries++ }
                else if (data == null) StatusText("LOADING", gap)
                else if (list.isEmpty()) StatusText("NO TRACKS", gap)
                else if (hitIdx?.isEmpty() == true) StatusText("NO MATCH", gap)
            }
        }
        val rows = hitIdx ?: list.indices.toList()
        items(rows, key = { i -> rowKey(i, list[i].id) }) { i ->
            val t = list[i]
            TrackRow(t, st.current?.id == t.id, num = i + 1, numDigits = list.size.toString().length, onLong = { trackActions(nav, t) }) { Ctl.playList(list, i) }
        }
    }
    val shownIdx = hitIdx ?: list.indices.toList()
    LocateTail(als, shownIdx.size, shownIdx.indexOfFirst { list[it].id == st.current?.id })
    }
}

// ======================= 用户页 =======================
@Composable fun UserPage(pg: Page.User) {
    val nav = LocalNav.current
    val src = remember(pg.uid, Plugins.rev) { Plugins.ofOrNull(pg.uid) }
    val me = Store.profile.value
    val isMe = me != null && pg.uid == me.uid
    val capsReady = src != null && src.caps.isNotEmpty()
    val canUser = !capsReady || src.has("user")
    val canPls = !capsReady || src.has("userPlaylists")
    val canRecord = src?.has("playRecord") == true
    val canSubArtists = src?.has("subArtists") == true
    val canFollow = src?.has("followUser") == true
    val (canFollows, canFans) = followListCaps(pg.uid)
    var err by remember(pg.uid) { mutableStateOf<String?>(null) }
    // 从关注 / 粉丝 / 歌单返回时先显示上次的资料和背景图（PageMemo），后台再刷新，不再整页回到 00 再重新加载图片
    val canEditMe = isMe && ProfileEdit.canEdit(pg.uid)
    var editing by remember(pg.uid) { mutableStateOf(false) }
    var tries by remember(pg.uid) { mutableIntStateOf(0) }
    val u by rememberPageData<User>("user:${pg.uid}:$canUser", { e, had -> if (!had) err = e.message; null }, refresh = ProfileEdit.rev to tries) {
        err = null
        if (canUser) userPageFetch(pg.uid)
        else User(pg.uid, if (isMe) me.name else pg.name, if (isMe) me.avatar.ifEmpty { null } else null, null, "${src?.name}未提供详细主页信息", 0, 0, 0, 0, false)
    }
    val pls by rememberPageData<List<Playlist>>(userPlsKey(pg.uid, canPls), { _, had -> if (had) null else if (isMe) Store.playlists.value else emptyList() }) {
        if (canPls) userPlsFetch(pg.uid) else if (isMe) Store.playlists.value else emptyList()
    }
    val p = c
    val liked = pls?.firstOrNull { it.liked }
    val made = pls?.filter { !it.liked && it.mine } ?: emptyList()
    val faved = pls?.filter { !it.liked && !it.mine } ?: emptyList()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 18.dp)) {
        item {
            // 顶部背景图 + 头像
            // 一直是账号自己的主页图、按原样画：设置里的「个人封面」只管曲库顶上，不带到这里；下缘是渐变还是像素另有自己的选项
            val banner = u?.bg
            Box(Modifier.fillMaxWidth().height(150.dp).then(if (banner == null) Modifier.background(p.ph) else Modifier)) {
                if (banner != null) ProfileBanner(banner, Modifier.matchParentSize(), BannerLook(pixel = UiPref.bannerEdge == 1))
            }
        }
        item {
            Column(Modifier.padding(horizontal = room.page)) {
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.offset(y = (-44).dp)) {
                    val av = u?.avatar ?: if (isMe) me.avatar.ifEmpty { null } else null
                    Box(Modifier.size(88.dp).background(p.p).nb(2.dp, p.k)) { if (av != null) AsyncImage(img(av, 256), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    Spacer(Modifier.width(14.dp))
                    Box(Modifier.padding(bottom = 4.dp)) { Tag(if (u == null || u!!.level <= 0) "USER" else "LV.${u!!.level}") }
                }
                Column(Modifier.offset(y = (-32).dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(u?.name ?: pg.name, Fs.HERO, w = 800, lh = 1.2f, modifier = Modifier.weight(1f))
                        if (!isMe) WriteBtn(pg.uid, u?.name ?: pg.name, u?.avatar)
                        if (SourceApi.loggedIn && u != null && !isMe && canFollow) FollowBtn(u!!.followed, "关注", "已关注") { on -> SourceApi.followUser(pg.uid, on) }
                        if (canEditMe) ProfileEditBtn { editing = true }
                    }
                    if (!u?.signature.isNullOrBlank()) T(u!!.signature, 13, p.s, lines = 3, lh = 1.6f, modifier = Modifier.padding(top = 6.dp))
                    if (err != null) LoadFail(err, Modifier.padding(top = 10.dp)) { tries++ }
                    if (canUser) {
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.topLine()) {
                            val uname = u?.name ?: pg.name
                            Row {
                                UStat("关注", two(u?.follows ?: 0), false, false, if (canFollows) ({ nav.push(Page.Follows(pg.uid, uname, false, u?.follows ?: 0)) }) else null)
                                UStat("粉丝", two(u?.fans ?: 0), true, false, if (canFans) ({ nav.push(Page.Follows(pg.uid, uname, true, u?.fans ?: 0)) }) else null)
                            }
                            Row {
                                UStat("听歌", "${u?.listened ?: 0}", false, true, unit = "首")
                                UStat("歌单", two(made.size), true, true, unit = "个", onClick = if (!pls.isNullOrEmpty()) ({ nav.push(Page.Playlists("user", pg.uid, if (isMe) "我的歌单" else "TA 的歌单")) }) else null)
                            }
                        }
                    }
                }
            }
        }
        if (canRecord) item { Box(Modifier.padding(horizontal = room.page)) { ProfileRow({ IconCover(NIcons.chart, 56.dp) }, "听歌排行", "最近一周 / 所有时间") { nav.push(Page.Rank(pg.uid, u?.name ?: pg.name)) } } }
        if (isMe && canSubArtists) item { Box(Modifier.padding(horizontal = room.page)) { ProfileRow({ IconCover(NIcons.user, 56.dp) }, "关注的歌手", "ARTISTS") { nav.push(Page.Subs("artist")) } } }
        if (liked != null) item {
            Column(Modifier.padding(horizontal = room.page)) {
                ProfileRow({ LikedCover(liked.cover, 56.dp) }, if (isMe) "我喜欢的音乐" else "TA 喜欢的音乐", "${two(liked.count)} 首", onLong = { playlistActions(nav, liked) }) {
                    nav.push(Page.Detail(if (isMe) "liked" else "pl", liked.id, liked.name, liked.cover))
                }
            }
        }
        if (made.isNotEmpty()) item {
            Box(Modifier.padding(start = room.page, end = room.page, top = room.s(22.dp), bottom = 4.dp)) { TagRow("CREATED", 12.dp) { T("${two(made.size)} 个", 13, p.s, mono = true) } }
        }
        items(made, key = { "m" + it.id }) { pl ->
            Box(Modifier.padding(horizontal = room.page)) {
                ProfileRow({ Cover(pl.cover, 56.dp, pl.name) }, pl.name, "${two(pl.count)} 首", onLong = { playlistActions(nav, pl) }) { nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover)) }
            }
        }
        if (faved.isNotEmpty()) item {
            Box(Modifier.padding(start = room.page, end = room.page, top = room.s(22.dp), bottom = 4.dp)) { TagRow("COLLECTED", 12.dp) { T("${two(faved.size)} 个", 13, p.s, mono = true) } }
        }
        items(faved, key = { "f" + it.id }) { pl ->
            Box(Modifier.padding(horizontal = room.page)) {
                ProfileRow({ Cover(pl.cover, 56.dp, pl.name) }, pl.name, "${two(pl.count)} 首", onLong = { playlistActions(nav, pl) }) { nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover)) }
            }
        }
        if (pls == null) item { StatusText("LOADING", Modifier.padding(horizontal = room.page, vertical = 18.dp)) }
    }
    if (editing) ProfileEditView(pg.uid) { editing = false }
    }
}

/** 主页上的一格数字；能点的（关注、粉丝、歌单）标签后面带个小箭头 */
@Composable private fun RowScope.UStat(k: String, v: String, left: Boolean, top: Boolean, onClick: (() -> Unit)? = null, unit: String = "") {
    val p = c
    Column(Modifier.weight(1f).drawBehindLines(p.l2, left, top).then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier)
        .padding(start = if (left) 16.dp else 0.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(k, 11, p.s, mono = true, ls = .08f)
            if (onClick != null) { Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 12.dp, p.s) }
        }
        // 和曲库顶上的格子一样：数字等宽字体，单位小一号、正文字体，按基线对齐
        Row(verticalAlignment = Alignment.Bottom) {
            T(v, 24, mono = true, lh = 1.2f, modifier = Modifier.alignByBaseline())
            if (unit.isNotEmpty()) { Spacer(Modifier.width(4.dp)); T(tr(unit), 14, p.s, lh = 1.2f, modifier = Modifier.alignByBaseline()) }
        }
    }
}

private fun Modifier.drawBehindLines(col: Color, left: Boolean, top: Boolean) = this.drawBehind {
    if (left) drawRect(col, size = androidx.compose.ui.geometry.Size(1.dp.toPx(), size.height))
    if (top) drawRect(col, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
}

@Composable internal fun ProfileRow(cover: @Composable () -> Unit, title: String, meta: String, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered = src.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().height(room.list).press(onLong = onLong, interactionSource = src, hover = Hov.ROW, onClick = onClick).bottomLine(),
        verticalAlignment = Alignment.CenterVertically) {
        cover(); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { T(title, 16, w = 700, lh = 1.35f); T(meta, 12, c.s, mono = true, ls = .04f) }
        HoverMore({ hovered.value }, onLong) { NIcon(NIcons.chevronRight, 16.dp) }
    }
}

/** 音质选择菜单（设置页和播放页共用） */

@Composable fun ArtistAlbumsPage(pg: Page.ArtistAlbums) {
    val nav = LocalNav.current
    val p = c
    var list by remember(pg.id) { mutableStateOf<List<Album>>(emptyList()) }
    var more by remember(pg.id) { mutableStateOf(true) }
    var busy by remember(pg.id) { mutableStateOf(false) }
    var err by remember(pg.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun load() {
        // 出过错就等用户点「重试」，不跟着滚动反复请求
        if (busy || !more || err != null) return; busy = true
        scope.launch {
            try { val (l, m) = SourceApi.artistAlbumsPage(pg.id, list.size, 60); list = list + l.filter { a -> list.none { it.id == a.id } }; more = m && l.isNotEmpty(); err = null }
            catch (e: Exception) { err = e.message }
            busy = false
        }
    }
    LaunchedEffect(pg.id) { load() }
    val gs = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    LaunchedEffect(gs) { snapshotFlow { gs.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (it >= list.size - 6) load() } }
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), gs,
        contentPadding = PaddingValues(horizontal = room.page, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(room.card + 2.dp), verticalArrangement = Arrangement.spacedBy(room.s(20.dp))) {
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            Column { Tag("ALBUMS"); Spacer(Modifier.height(4.dp)); T(pg.name, Fs.HERO, w = 800, lh = 1.3f); T("${two(list.size)} 张" + if (more) " · 继续加载中" else "", 12, p.s, mono = true); Spacer(Modifier.height(10.dp)); Rule() }
        }
        items(list.size, key = { list[it].id }) { i ->
            val al = list[i]
            Column(Modifier.press(onLong = { albumActions(nav, al) }) {
                SharedHero.capture("alb:${al.id}", al.pic, al.name); nav.push(Page.Album(al.id, al.name, al.pic))
            }) {
                CoverFill(al.pic, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name))
                Spacer(Modifier.height(8.dp))
                T(al.name, 15, w = 700, lh = 1.35f, lines = 2); T(listOf(al.year, if (al.size > 0) "${al.size} 首" else "").filter { it.isNotEmpty() }.joinToString(" · "), 13, p.s)
            }
        }
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            ListTail(err, busy, list.isEmpty(), more, Modifier.padding(vertical = 16.dp)) { err = null; load() }
        }
    }
}
