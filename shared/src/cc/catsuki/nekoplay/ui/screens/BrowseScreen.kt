package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 多音源切换胶囊行：同一发现能力有 2 个及以上已启用音源时显示，点击即刻切换并刷新页面 */
@Composable internal fun BrowseSourceBar(cap: String, onPick: () -> Unit = {}) {
    val opts = remember(cap, Plugins.rev) { BrowseSource.options(cap) }
    if (opts.size <= 1) return
    val active = BrowseSource.plugin(cap)
    LazyRow(
        Modifier.fillMaxWidth().padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(opts, key = { it.second }) { (label, pid) ->
            val on = pid == active
            ChipBtn(label, on) {
                if (!on) {
                    BrowseSource.key = pid
                    onPick()
                }
            }
        }
    }
}

// ======================= 操作菜单（底部弹出） =======================
@Composable fun PlaylistsPage(pg: Page.Playlists) {
    val nav = LocalNav.current
    var err by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val cap = when (pg.kind) { "top" -> "toplists"; "rec" -> "recPlaylists"; else -> null }
    val key = when (pg.kind) {
        "simi" -> "plsSimi:${pg.arg}"
        "rec" -> browseKey("rec", "recPlaylists")
        "top" -> browseKey("pls:top", "toplists")
        else -> srcKey("pls:${pg.kind}")
    }
    val list by rememberPageData<List<Playlist>>(key, { e, had -> if (!had) err = e.message ?: "$e"; null }, tries) {
        err = null
        if (pg.kind == "simi") SourceApi.simiPlaylists(pg.arg) else loadPlaylists(pg.kind, pg.arg)
    }
    val p = c
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("PLAYLISTS"); Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) { T(pg.title, Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                T(trKnown("${two(list?.size ?: 0)} 个"), 13, p.s, mono = true, modifier = Modifier.padding(bottom = 6.dp)) }
                Spacer(Modifier.height(10.dp))
                if (cap != null) BrowseSourceBar(cap) { err = null }
                Rule()
                when { err != null -> LoadFail(err, Modifier.padding(vertical = 24.dp)) { tries++ }
                    list == null -> StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    list!!.isEmpty() -> StatusText("EMPTY", Modifier.padding(vertical = 24.dp)) }
            }
        }
        items(list ?: emptyList(), key = { it.id }) { pl ->
            ProfileRow({ Cover(pl.cover, 56.dp, pl.name, modifier = Modifier.heroAnchor("pl:${pl.id}", pl.cover, pl.name)) }, pl.name, if (pl.desc.isNotEmpty()) pl.desc else "${two(pl.count)} 首",
                onLong = { playlistActions(nav, pl) }) {
                SharedHero.capture("pl:${pl.id}", pl.cover, pl.name)
                nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover))
            }
        }
    }
}

/** 一排可选的分类小方块 */
/** 多选的标签行：点一下开 / 关 */

@Composable fun SquarePage() {
    val nav = LocalNav.current
    val p = c
    val srcPid = BrowseSource.plugin("square")
    val cats = rememberPageData<List<String>>(browseKey("cats", "square")) { SourceApi.categories() }.value ?: listOf("全部")
    var sel by remember(srcPid) { mutableIntStateOf(0) }
    val cat = cats.getOrElse(sel) { "全部" }
    val pages = remember(cat, srcPid) { PagedList<Playlist>({ it.id }) { SourceApi.square(cat, it) } }
    val list = pages.list
    val ls = rememberLazyListState()
    PagedLoad(pages, ls)
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag("PLAYLISTS"); Spacer(Modifier.height(4.dp))
                T(tr("歌单广场"), Fs.HERO, w = 800, lh = 1.3f); Spacer(Modifier.height(12.dp))
                BrowseSourceBar("square") { sel = 0 }
                ChipRow(cats, sel) { sel = it }
                Spacer(Modifier.height(12.dp)); Rule()
            }
        }
        items(list, key = { "sq" + it.id }) { pl ->
            ProfileRow({ Cover(pl.cover, 56.dp, pl.name, modifier = Modifier.heroAnchor("pl:${pl.id}", pl.cover, pl.name)) }, pl.name, "${two(pl.count)} 首",
                onLong = { playlistActions(nav, pl) }) {
                SharedHero.capture("pl:${pl.id}", pl.cover, pl.name)
                nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover))
            }
        }
        item { PagedTail(pages) }
    }
}

// ======================= 新碟上架 =======================
@Composable fun NewAlbumsPage() {
    val nav = LocalNav.current
    val p = c
    val srcPid = BrowseSource.plugin("newAlbums")
    val areas = listOf("ALL" to "全部", "ZH" to "华语", "EA" to "欧美", "KR" to "韩国", "JP" to "日本")
    var sel by remember { mutableIntStateOf(0) }
    val area = areas[sel].first
    val pages = remember(area, srcPid) { PagedList<Album>({ it.id }) { SourceApi.newAlbums(area, it) to true } }
    val list = pages.list
    val ls = rememberLazyListState()
    PagedLoad(pages, ls)
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag("NEW ALBUMS"); Spacer(Modifier.height(4.dp))
                T(tr("新碟上架"), Fs.HERO, w = 800, lh = 1.3f); Spacer(Modifier.height(12.dp))
                BrowseSourceBar("newAlbums")
                ChipRow(areas.map { it.second }, sel) { sel = it }
                Spacer(Modifier.height(12.dp)); Rule()
            }
        }
        items(list, key = { "na" + it.id }) { al ->
            ProfileRow({ Cover(al.pic, 56.dp, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name)) }, al.name, listOf(al.artist, al.year).filter {
                it.isNotEmpty() }.joinToString(" · "),
                onLong = { albumActions(nav, al) }) {
                SharedHero.capture("alb:${al.id}", al.pic, al.name)
                nav.push(Page.Album(al.id, al.name, al.pic))
            }
        }
        item { PagedTail(pages) }
    }
}

// ======================= 历史日推 =======================
@Composable fun HistoryPage() {
    val nav = LocalNav.current
    val p = c
    var err by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val dates by rememberPageData<List<String>>(srcKey("historyDates"), { e, had -> if (!had) err = e.message ?: "$e"; null }, tries) { err = null; SourceApi.historyDates() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("HISTORY"); Spacer(Modifier.height(4.dp))
                T(tr("历史日推"), Fs.HERO, w = 800, lh = 1.3f); T(tr("仅保留当前音源支持的最近几天每日推荐"), 13, p.s)
                Spacer(Modifier.height(12.dp)); Rule()
                when { err != null -> LoadFail(err, Modifier.padding(vertical = 24.dp)) { tries++ }
                    dates == null -> StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    dates!!.isEmpty() -> StatusText("EMPTY", Modifier.padding(vertical = 24.dp)) }
            }
        }
        items(dates ?: emptyList(), key = { "d$it" }) { d ->
            Row(Modifier.fillMaxWidth().height(room.track).press { nav.push(Page.Detail("hist", d, "日推 $d")) }.bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                T(d, 20, p.p, 600, mono = true, modifier = Modifier.weight(1f)); NIcon(NIcons.chevronRight, 16.dp)
            }
        }
    }
}

/** 其它歌单来源（第 2 批起：歌单广场等） */
suspend fun loadPlaylists(kind: String, arg: String): List<Playlist> = when (kind) {
    "top" -> SourceApi.toplists(); "rec" -> SourceApi.recPlaylists(); else -> throw SourceError("暂不支持", ErrCode.UNSUPPORTED)
}

/** 关注 / 收藏 按钮：先改界面，失败再改回来 */
/** 收藏 / 关注按钮：状态还没查到时先显示「+ 收藏」（不能点），查到是已收藏再渐变过去，不会突然冒出来 */

@Composable fun SubsPage(pg: Page.Subs) {
    val nav = LocalNav.current
    val p = c
    var err by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val onFail = { e: Exception, had: Boolean -> if (!had) err = e.message ?: "$e"; null }
    val albums = if (pg.kind != "album") null
    else rememberPageData<List<Album>>(srcKey("subAlbums"), onFail, tries) { err = null; SourceApi.subAlbums() }.value
    val artists = if (pg.kind == "album") null
    else rememberPageData<List<Artist>>(srcKey("subArtists"), onFail, tries) { err = null; SourceApi.subArtists() }.value
    val n = if (pg.kind == "album") albums?.size else artists?.size
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag(if (pg.kind == "album") "ALBUMS" else "ARTISTS"); Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) { T(if (pg.kind == "album") "收藏的专辑" else "关注的歌手", Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                T(trKnown("${two(n ?: 0)} 个"), 13, p.s, mono = true, modifier = Modifier.padding(bottom = 6.dp)) }
                Spacer(Modifier.height(10.dp)); Rule()
                when { err != null -> LoadFail(err, Modifier.padding(vertical = 24.dp)) { tries++ }
                    n == null -> StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    n == 0 -> StatusText("EMPTY", Modifier.padding(vertical = 24.dp)) }
            }
        }
        items(albums ?: emptyList(), key = { "a" + it.id }) { al ->
            ProfileRow({ Cover(al.pic, 56.dp, al.name, modifier = Modifier.heroAnchor("alb:${al.id}", al.pic, al.name)) }, al.name, listOf(al.artist,
                if (al.size > 0) "${al.size} 首" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                onLong = { albumActions(nav, al, subbed = true) }) {
                SharedHero.capture("alb:${al.id}", al.pic, al.name)
                nav.push(Page.Album(al.id, al.name, al.pic))
            }
        }
        items(artists ?: emptyList(), key = { "r" + it.id }) { ar ->
            ProfileRow({ Cover(ar.pic, 56.dp, ar.name, modifier = Modifier.heroAnchor("art:${ar.id}", ar.pic, ar.name)) }, ar.name, "${two(ar.albums)} 张专辑") {
                SharedHero.capture("art:${ar.id}", ar.pic, ar.name)
                nav.push(Page.Artist(ar.id, ar.name))
            }
        }
    }
}

// ======================= 听歌排行 =======================
@Composable fun RankPage(pg: Page.Rank) {
    val nav = LocalNav.current
    val st by Now.state.collectAsState()
    val p = c
    var sel by remember { mutableIntStateOf(0) }
    var err by remember(sel) { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val data by rememberPageData<List<Pair<Track, Int>>>("rank:${pg.uid}:$sel", { e, had -> if (!had) err = e.message ?: "$e"; null }, tries) {
        err = null
        SourceApi.playRecord(pg.uid, sel == 0)
    }
    val list = data?.map { it.first } ?: emptyList()
    val ls = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding(bottom = LOCATE_CLEARANCE)) {
        item {
            Column {
                Tag("RANKING"); Spacer(Modifier.height(4.dp))
                T(tr("听歌排行"), Fs.HERO, w = 800, lh = 1.3f); T(pg.name, 13, p.s)
                Spacer(Modifier.height(12.dp)); ChipRow(listOf("最近一周", "所有时间").map { tr(it) }, sel) { sel = it }
                Spacer(Modifier.height(12.dp))
                ActionRow { PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { Ctl.playList(list, 0) } }
                Spacer(Modifier.height(12.dp)); Rule()
                when { err != null -> LoadFail(err, Modifier.padding(vertical = 24.dp), "（对方可能隐藏了排行）") { tries++ }
                    data == null -> StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    data!!.isEmpty() -> StatusText("EMPTY", Modifier.padding(vertical = 24.dp)) }
            }
        }
        itemsIndexed(data ?: emptyList(), key = { i, x -> rowKey(i, x.first.id) }) { i, (t, n) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(two(i + 1), 13, if (i < 3) p.p else p.s, 700, mono = true, modifier = Modifier.width(30.dp))
                Box(Modifier.weight(1f)) { TrackRow(t, st.current?.id == t.id, "$n 次", onLong = { trackActions(nav, t) }) { Ctl.playList(list, i) } }
            }
        }
    }
    LocateTail(ls, list.size, list.indexOfFirst { it.id == st.current?.id })
    }
}

// ======================= MV =======================
@Composable fun MvCard(mv: Mv, width: androidx.compose.ui.unit.Dp? = null, onClick: () -> Unit) {
    val p = c
    Column((if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).press(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(p.ph).nb(1.dp, p.k)) {
            if (mv.cover != null) AsyncImage(img(mv.cover, 480), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            Box(Modifier.align(Alignment.BottomEnd).background(p.k).padding(horizontal = 6.dp, vertical = 2.dp)) { T(if (mv.durationMs > 0) fmt(mv.durationMs) else "MV", 11, p.tagFg, mono = true) }
        }
        Spacer(Modifier.height(6.dp)); T(mv.name, 15, w = 700, lh = 1.35f); T(mv.artist, 12, p.s)
    }
}

@Composable fun MvsPage() {
    val nav = LocalNav.current
    val p = c
    var sel by remember { mutableIntStateOf(0) }
    var err by remember(sel) { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val cap = if (sel == 0) "recMvs" else "topMvs"
    val list by rememberPageData<List<Mv>>(browseKey("mvs$sel", cap), { e, had -> if (!had) err = e.message ?: "$e"; null }, tries) {
        err = null
        if (sel == 0) SourceApi.recMvs() else SourceApi.topMvs()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Column {
                Tag("MUSIC VIDEO"); Spacer(Modifier.height(4.dp)); T(tr("MV 精选"), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(12.dp))
                BrowseSourceBar(cap) { err = null }
                ChipRow(listOf("推荐", "排行榜").map { tr(it) }, sel) { sel = it }
                Spacer(Modifier.height(12.dp)); Rule()
                when { err != null -> LoadFail(err, Modifier.padding(top = 20.dp)) { tries++ }
                    list == null -> StatusText("LOADING", Modifier.padding(top = 20.dp))
                    list!!.isEmpty() -> StatusText("EMPTY", Modifier.padding(top = 20.dp)) }
            }
        }
        items(list ?: emptyList(), key = { "m" + it.id }, contentType = { "mv" }) { mv -> MvCard(mv) { nav.push(Page.Mv(mv.id, mv.name, mv.artist)) } }
    }
}

/** MV 播放页 */
@Composable fun MvPage(pg: Page.Mv) = VideoPage(pg.id, "MV", pg.name, pg.artist, resume = true) { SourceApi.mvUrl(pg.id) }

/**
 * 放一个视频：交给平台播放器（安卓 ExoPlayer / 桌面 mpv），进来时把音乐暂停。
 * [ratio] 是拿到画面尺寸前先用的宽高比；画面总按原比例完整显示（全屏留黑边），竖着的最高占屏幕六成。
 * 安卓的 SurfaceView 会把画面拉满整块区域，所以比例只能由外面这层框定。[resume] 为 true 时离开后接着放原来的音乐
 */
@Composable internal fun VideoPage(id: String, tag: String, name: String, sub: String, ratio: Float = 16 / 9f, resume: Boolean = false, load: suspend () -> String?) {
    val nav = LocalNav.current
    val p = c
    var err by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val shown = drag?.let { (it * dur).toLong() } ?: pos
    var tries by remember { mutableIntStateOf(0) }
    var shape by remember { mutableFloatStateOf(ratio) }
    val full = nav.videoFull
    var hud by remember { mutableStateOf(true) }
    PageLayer(open = full, ownBar = true) { nav.videoFull = false }
    Plat.impl.VideoFullscreenEffect(full)
    LaunchedEffect(full, hud, playing, drag) {
        if (full && hud && playing && drag == null) {
            kotlinx.coroutines.delay(3000)
            hud = false
        }
    }
    val ctl = remember { VideoControl().apply { onSize = { w, h -> shape = (w.toFloat() / h).coerceIn(.4f, 3f) } } }
    val was = remember { Engine.isPlaying }
    LaunchedEffect(id, tries) {
        if (Engine.isPlaying) Engine.pause()
        err = null
        try { url = load() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message }
    }
    if (resume) DisposableEffect(Unit) { onDispose { if (was && !Engine.state.value.loading) Engine.fadePlay() } }
    val top = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * .6f
    @Composable fun VideoScrub(modifier: Modifier, trackColor: Color) = Box(modifier.height(22.dp).pointerInput(dur) {
        if (dur <= 0) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            fun at(x: Float) = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            var to = at(down.position.x)
            drag = to; down.consume()
            var up = false
            try {
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) { up = true; ch.consume(); break }
                    to = at(ch.position.x); drag = to; ch.consume()
                }
            } finally { drag = null }
            if (up) { pos = (to * dur).toLong(); ctl.seek(pos) }
        }
    }.drawBehind {
        val y = size.height / 2
        val pos = shown
        drawRect(trackColor, androidx.compose.ui.geometry.Offset(0f, y - 2.dp.toPx()), androidx.compose.ui.geometry.Size(size.width, 4.dp.toPx()))
        if (dur > 0) drawRect(p.p, androidx.compose.ui.geometry.Offset(0f, y - 2.dp.toPx()), androidx.compose.ui.geometry.Size(size.width * pos / dur, 4.dp.toPx()))
        if (dur > 0 && drag != null) {
            val s = 12.dp.toPx()
            drawRect(p.p, androidx.compose.ui.geometry.Offset(size.width * pos / dur - s / 2, y - s / 2), androidx.compose.ui.geometry.Size(s, s))
        }
    })
    Column(Modifier.fillMaxSize().then(if (full) Modifier.background(Color.Black) else Modifier)) {
        val boxMod = if (full) {
            Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
                detectTapGestures(
                    onTap = { hud = !hud },
                    onDoubleTap = { ctl.toggle(); hud = true },
                )
            }
        } else {
            Modifier.fillMaxWidth().background(Color.Black).pointerInput(Unit) {
                detectTapGestures { ctl.toggle() }
            }
        }
        Box(boxMod, contentAlignment = Alignment.Center) {
            val fit = if (full) Modifier.aspectRatio(shape) else Modifier.heightIn(max = top).aspectRatio(shape)
            Box(fit) { Plat.impl.VideoPlayer(url, Modifier.matchParentSize(), { pl, ps, d, e -> playing = pl; pos = ps; dur = d; if (e != null) err = e }, ctl) }
            if (err != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                T(err!!, 13, Color.White, lines = 3, modifier = Modifier.padding(18.dp))
                SmallBtn("重试", color = Color.White) { url = null; tries++ }
            }
            if (full) {
                if (hud) {
                    // 顶部返回 + 标题渐变栏
                    Row(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent)))
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(40.dp).press(.9f) { nav.videoFull = false }, contentAlignment = Alignment.Center) {
                            NIcon(NIcons.back, 22.dp, Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            if (name.isNotEmpty()) T(name, 16, Color.White, 700, lines = 1)
                            if (sub.isNotEmpty()) T(sub, 12, Color(0xCCFFFFFF), 400, lines = 1)
                        }
                    }
                    // 底部播放控制 + 进度条 + 退出全屏渐变栏
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(36.dp).press(.92f) { ctl.toggle() }, contentAlignment = Alignment.Center) {
                                NIcon(if (playing) NIcons.pause else NIcons.play, 20.dp, Color.White)
                            }
                            T(fmt(shown), 12, Color.White, mono = true)
                            VideoScrub(Modifier.weight(1f), Color(0x55FFFFFF))
                            T(fmt(dur), 12, Color(0xCCFFFFFF), mono = true)
                            SmallBtn("退出全屏", color = Color.White) { nav.videoFull = false }
                        }
                    }
                }
            }
        }
        if (!full) {
            // 进度：能点能拖，松手才跳；拖动时下面的时间跟着手指走
            VideoScrub(Modifier.fillMaxWidth(), p.l3)
            Column(Modifier.padding(horizontal = 18.dp)) {
                Row { T(fmt(shown), 12, p.p, mono = true, modifier = Modifier.weight(1f)); T(fmt(dur), 12, p.s, mono = true) }
                Spacer(Modifier.height(14.dp)); Tag(tag); Spacer(Modifier.height(8.dp))
                if (name.isNotEmpty()) T(name, Fs.PAGE, w = 800, lines = 3, lh = 1.25f)
                if (sub.isNotEmpty()) T(sub, 15, p.s)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryBar(if (playing) "暂停" else "播放", if (playing) NIcons.pause else NIcons.play, Modifier.weight(1f)) { ctl.toggle() }
                    OutlineBtn("全屏") { hud = true; nav.videoFull = true }
                }
            }
        }
    }
}

// ======================= 播客电台 =======================
@Composable fun RadiosPage() {
    val nav = LocalNav.current
    val p = c
    val srcPid = BrowseSource.plugin("hotRadios")
    val pages = remember(srcPid) { PagedList<Radio>({ it.id }) { SourceApi.hotRadios(it) to true } }
    val list = pages.list
    val ls = rememberLazyListState()
    PagedLoad(pages, ls)
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag("PODCAST"); Spacer(Modifier.height(4.dp)); T(tr("播客电台"), Fs.HERO, w = 800, lh = 1.3f); T(tr("热门电台"), 13, p.s)
                Spacer(Modifier.height(12.dp))
                BrowseSourceBar("hotRadios")
                Rule()
            }
        }
        items(list, key = { "r" + it.id }) { r -> ProfileRow({ Cover(r.pic, 56.dp, r.name) }, r.name, "${two(r.count)} 期 · ${r.desc}") { nav.push(Page.Detail("radio", r.id, r.name, r.pic)) } }
        item { PagedTail(pages) }
    }
}

/** 歌手的全部专辑：网格，滚到底自动加载下一页 */
