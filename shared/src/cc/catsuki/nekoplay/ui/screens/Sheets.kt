package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

// ======================= 操作菜单（底部弹出） =======================
/** lead：行首的小图（比如歌手头像），参数是图的边长。on：单选菜单里现在用着的那一项，行尾打勾 */
data class SheetItem(val label: String, val danger: Boolean = false, val icon: String? = null, val chip: SheetChip? = null,
    val lead: (@Composable (Dp) -> Unit)? = null, val on: Boolean = false, val dividerBefore: Boolean = false, val run: () -> Unit)
/**
 * head 不为空时用播放页「更多」那种分区面板：封面头部 + 大按钮 + 带图标的列表（见 PlayerMore.kt）。
 * body 不为空时标题下面放这块自定义内容（比如歌词偏移面板）。
 */
data class SheetSpec(val title: String, val sub: String?, val items: List<SheetItem>, val head: SheetHead? = null,
    val body: (@Composable () -> Unit)? = null)

/**
 * 曲目长按 / 播放页「更多」的菜单。每个内置项都有固定 id（PluginBridge.TRACK_MENU_IDS），
 * 插件可以隐藏内置项（menu.hide），也可以用 before / after 把自己的动作插到指定位置（见 docs/plugin-api.md）
 */
fun trackActions(nav: Nav, t: Track, fromPl: String? = null, onPinTop: (() -> Unit)? = null, onManage: (() -> Unit)? = null) {
    val items = trackItems(nav, t, fromPl)
    // 歌单里长按才有：置顶、排序与多选（进入歌单管理模式，默认选中长按的这首）。排在固定的前几项后面，哪里长按开头都一样
    val at = items.indexOfLast { it.first in TRACK_MENU_HEAD } + 1
    if (onManage != null) items.add(at, "manage" to SheetItem("排序与多选", icon = NIcons.queue) { onManage() })
    if (onPinTop != null) items.add(at, "pinTop" to SheetItem("置顶", icon = NIcons.pinTop) { onPinTop() })
    val onArtist: (() -> Unit)? = if (t.local) null else ({ nav.sheet = null; openArtists(nav, t) })
    nav.sheet = SheetSpec(
        t.title,
        t.artist,
        withPluginMenu(nav, t, items),
        head = SheetHead(t.cover, t.title, t.artist, onSub = onArtist),
    )
}

/** 曲目菜单开头固定的几项和顺序：不管在哪里长按、还是播放页「更多」，前面都是这几项（没有的跳过） */
internal val TRACK_MENU_HEAD = listOf("next", "queue", "addToPlaylist", "artist", "album")

/** 曲目菜单的内置项（带固定 id），长按菜单和播放页「更多」共用 */
fun trackItems(nav: Nav, t: Track, fromPl: String? = null): MutableList<Pair<String, SheetItem>> {
    val liked = t.id in Store.likedIds.value
    val items = mutableListOf<Pair<String, SheetItem>>()
    fun add(id: String, item: SheetItem) { items += id to item }
    add("next", SheetItem("下一首播放", icon = NIcons.nextFill) { Ctl.enqueueNext(t); nav.toast = "已加入「下一首播放」" })
    add("queue", SheetItem("加入播放队列", icon = NIcons.queue) { Ctl.enqueue(t); nav.toast = "已加入播放队列" })
    // 本地 / WebDAV 的歌：没有在线来源的那几项
    if (t.local) {
        add("addToPlaylist", SheetItem("添加到歌单…", icon = NIcons.plus, dividerBefore = true) { addToPlaylist(nav, t) })
        add("like", SheetItem(if (liked) "取消喜欢" else "加入「本机喜欢」", icon = if (liked) NIcons.heart else NIcons.heartLine, on = liked) { Store.toggleLike(t) { nav.toast = it }
        nav.toast = if (liked) "已取消喜欢" else "已喜欢" })
        if (CloudUpload.canUpload(t)) add("cloudUpload", SheetItem("上传到云盘", icon = NIcons.cloud) { pickCloud(nav) { CloudUpload.add(it, t); nav.toast = "开始上传「${t.title}」" } })
        if (Features.on("card")) add("card", SheetItem("歌词卡片", icon = NIcons.image, dividerBefore = true) { nav.share = t })
        if (Features.on("offset") && Now.state.value.current?.id == t.id) add("offset", SheetItem("歌词偏移", icon = NIcons.shift) { offsetSheet(nav, t) })
        if (SourceApi.available) add("lyricSource", SheetItem(lyricSourceLabel(t), icon = NIcons.lyric) { lyricSourceSheet(nav, t) })
        add("effects", SheetItem("效果器 / 均衡器", icon = NIcons.chart, dividerBefore = true) { nav.player = false; nav.push(Page.Effects) })
        if (Plat.impl.vst != null && Features.on("vst")) add("vst", SheetItem("VST 插件 / 可视化仪 (Beta)", icon = NIcons.code) { nav.player = false; nav.push(Page.Vst) })
        if (fromPl?.startsWith("lpl:") == true) add("removeFromPlaylist", SheetItem("从这个歌单删除", danger = true, icon = NIcons.trash, dividerBefore = true) { removeFromPlaylist(nav, fromPl, listOf(t)) })
        return items
    }
    add("addToPlaylist", SheetItem("添加到歌单…", icon = NIcons.plus, dividerBefore = true) { addToPlaylist(nav, t) })
    if (t.artists.size == 1) {
        val (id, name) = t.artists[0]
        add("artist", SheetItem("歌手：$name", icon = NIcons.user, dividerBefore = true) { nav.player = false; nav.push(Page.Artist(id, name)) })
    } else if (t.artists.size > 1) {
        add("artist", SheetItem("歌手：${t.artist}", icon = NIcons.user, dividerBefore = true) { openArtists(nav, t) })
    }
    if (t.albumId.isNotEmpty() && t.albumId != "0") add("album", SheetItem("专辑：${t.album}", icon = NIcons.disc) { nav.player = false; nav.push(Page.Album(t.albumId, t.album, t.cover)) })
    add("like", SheetItem(if (liked) "取消喜欢" else "加入「我喜欢」", icon = if (liked) NIcons.heart else NIcons.heartLine, on = liked, dividerBefore = true) {
        Store.toggleLike(t) { nav.toast = it }; nav.toast = if (liked) "已取消喜欢" else "已喜欢"
    })
    if (Features.on("dl") && !Downloads.has(t.id)) add("download", SheetItem("下载…", icon = NIcons.download) { downloadSheet(nav, listOf(t)) })
    add("comments", SheetItem("查看评论", icon = NIcons.comment) { nav.comments = t })
    if (Plugins.ofOrNull(t.id)?.has("mvUrl") == true) {
        add("watchVideo", SheetItem("观看视频", icon = NIcons.monitor) { nav.player = false; nav.push(Page.Mv(t.id, t.title, t.artist)) })
    }
    if (Messages.canShare(t.id)) add("dmShare", SheetItem("私信给好友", icon = NIcons.send) { dmShare(nav, DmCard.Song(t), "${t.title} · ${t.artist}") })
    if (SourceApi.hasSongWiki(t.id)) add("wiki", SheetItem("音乐百科", icon = NIcons.doc) { nav.player = false; nav.push(Page.SongWiki(t)) })
    add("similar", SheetItem("相似歌曲", icon = NIcons.radio) { nav.player = false; nav.push(Page.Detail("simi", t.id, "相似：${t.title}", t.cover)) })
    add("playlists", SheetItem("包含这首歌的歌单", icon = NIcons.library) { nav.player = false; nav.push(Page.Playlists("simi", t.id, "相关歌单")) })
    if (Features.on("card")) add("card", SheetItem("歌词卡片", icon = NIcons.image, dividerBefore = true) { nav.share = t })
    if (Features.on("offset") && Now.state.value.current?.id == t.id) add("offset", SheetItem("歌词偏移" + LyricOffset.song(t.id).let {
        if (it == 0L) "" else "（%+.1f 秒）".format(it / 1000f) }, icon = NIcons.shift) { offsetSheet(nav, t) })
    // 歌词来源：在各个音源里找同一首歌的歌词选一个用，也能手动搜（LyricSourcePanel.kt）
    if (SourceApi.available) add("lyricSource", SheetItem(lyricSourceLabel(t), icon = NIcons.lyric) { lyricSourceSheet(nav, t) })
    add("effects", SheetItem("效果器 / 均衡器", icon = NIcons.chart, dividerBefore = true) { nav.player = false; nav.push(Page.Effects) })
    if (Plat.impl.vst != null && Features.on("vst")) add("vst", SheetItem("VST 插件 / 可视化仪 (Beta)", icon = NIcons.code) { nav.player = false; nav.push(Page.Vst) })
    // 危险操作统一收口在最底部
    var dangerStarted = false
    if (fromPl != null) {
        add("removeFromPlaylist", SheetItem("从这个歌单删除", danger = true, icon = NIcons.trash, dividerBefore = true) { removeFromPlaylist(nav, fromPl, listOf(t)) })
        dangerStarted = true
    }
    if (Downloads.has(t.id)) add("deleteDownload", SheetItem("删除下载", danger = true, icon = NIcons.trash, dividerBefore = !dangerStarted) {
        confirmDanger(nav, "删除下载的文件？", "删除", t.title) { Downloads.delete(t.id); nav.toast = "已删除下载" }
    })
    return items
}

/** 选择要加入的歌单：账号里自己创建的（同一个来源才能加）和本地歌单，或新建一个 */
fun addToPlaylist(nav: Nav, t: Track) {
    // 账号歌单只能放同一个插件的歌
    val src = if (Plugins.isPlugin(t.id)) Plugins.get(Plugins.pidOf(t.id)) else null
    val isMain = src != null && src.id == Plugins.main()?.id
    val srcLoggedIn = src != null && (if (isMain) SourceApi.loggedIn else PluginStore.accounts.value[src.id] != null)
    val sameSrc = srcLoggedIn && src.has("editPlaylist")
    val mine = if (!sameSrc) emptyList() else (if (isMain) Store.playlists.value else PluginStore.playlists.value[src.id].orEmpty()).filter { it.mine }
    fun add(pl: Playlist) = Store.run {
        try { SourceApi.playlistTracks(pl.id, "add", listOf(t.id)); nav.toast = "已加入「${if (pl.liked) "我喜欢" else pl.name}」"; if (isMain) Store.refreshPlaylists(pl.id) else PluginStore.refresh() }
        catch (e: Exception) { nav.toast = "添加失败：${e.message}" }
    }
    fun addLocal(id: String, name: String) { nav.toast = if (LocalLib.add(id, listOf(t)) > 0) "已加入「$name」" else "「$name」里已经有这首" }
    nav.sheet = SheetSpec("添加到歌单", t.title, buildList {
        add(SheetItem("＋ 新建本地歌单") { nav.input = InputSpec("新建本地歌单", "歌单名称") { name -> addLocal(LocalLib.create(name).id, name) } })
        if (isMain && sameSrc) add(SheetItem("＋ 新建${Plugins.main()?.name}歌单") {
            nav.input = InputSpec("新建歌单", "歌单名称") { name ->
                Store.run {
                    try { val id = SourceApi.createPlaylist(name, false); add(Playlist(id, name, 0, null)); Store.refreshPlaylists() } catch (e: Exception) { nav.toast = "新建失败：${e.message}" } }
            }
        })
        LocalLib.lists.value.forEachIndexed { idx, l -> add(SheetItem("本地 · " + l.name, icon = NIcons.disc, dividerBefore = idx == 0) { addLocal(l.id, l.name) }) }
        mine.forEachIndexed { idx, pl -> add(SheetItem(if (pl.liked) "我喜欢" else pl.name, icon = if (pl.liked) NIcons.heart else NIcons.library, dividerBefore = idx == 0) { add(pl) }) }
    })
}

/** 新建歌单（曲库页用）：没有账号或主插件不支持时直接建本地的 */
fun newPlaylist(nav: Nav) {
    if (!SourceApi.loggedIn || Plugins.main()?.has("createPlaylist") != true) { newLocalPlaylist(nav); return }
    nav.sheet = SheetSpec("新建歌单", "", listOf(
        SheetItem("${Plugins.main()?.name}歌单") {
            nav.input = InputSpec("新建歌单", "歌单名称") { name ->
                Store.run { try { SourceApi.createPlaylist(name, false); nav.toast = "已新建「$name」"; Store.refreshPlaylists() } catch (e: Exception) { nav.toast = "新建失败：${e.message}" } }
            }
        },
        SheetItem("本地歌单") { newLocalPlaylist(nav) },
    ))
}
fun newLocalPlaylist(nav: Nav) { nav.input = InputSpec("新建本地歌单", "歌单名称") { name -> LocalLib.create(name); nav.toast = "已新建「$name」" } }

// ======================= 文字输入框 =======================
data class InputSpec(val title: String, val hint: String, val initial: String = "", val confirmLabel: String = "确定", val allowEmpty: Boolean = false, val onDone: (String) -> Unit)

@Composable fun InputDialog() {
    val nav = LocalNav.current
    var last by remember { mutableStateOf<InputSpec?>(null) }
    nav.input?.let { last = it }
    val show = nav.input != null
    val p = c
    AnimatedVisibility(show, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(0x80000000)).pointerInput(Unit) { detectTapGestures { nav.input = null } })
    }
    var popOrigin by remember { mutableStateOf(OriginBus.tapTransformOrigin()) }
    if (show) popOrigin = remember(nav.input) { OriginBus.tapTransformOrigin() }
    AnimatedVisibility(show, Modifier.fillMaxSize(),
        enter = fadeIn(Motion.standard()) + scaleIn(Motion.hero(), initialScale = if (MotionEffects.originExpand) .84f else if (MotionEffects.pageScale) .92f else 1f, transformOrigin = popOrigin),
        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = if (MotionEffects.originExpand) .86f else if (MotionEffects.pageScale) .96f else 1f, transformOrigin = popOrigin)) {
        val spec = last ?: return@AnimatedVisibility
        var text by remember(spec) { mutableStateOf(spec.initial) }
        var focused by remember(spec) { mutableStateOf(false) }
        val fr = remember { FocusRequester() }
        val ready = spec.allowEmpty || text.trim().isNotEmpty()
        LaunchedEffect(spec) { fr.requestFocus() }
        fun done() { val v = text.trim(); if (!spec.allowEmpty && v.isEmpty()) return; nav.input = null; spec.onDone(v) }
        Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(horizontal = 28.dp).widthIn(max = 420.dp).fillMaxWidth().background(p.sheet).nb(1.dp, p.k).topLine().pointerInput(Unit) { detectTapGestures { } }.padding(18.dp)) {
                T(tr(spec.title), 17, w = 800); Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().nbf(1.dp, if (focused) p.p else p.k).padding(horizontal = 12.dp, vertical = 12.dp)) {
                    if (text.isEmpty()) T(trKnown(spec.hint), 15, p.s)
                    androidx.compose.foundation.text.BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(fr).onFocusChanged { focused = it.isFocused }, singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = p.k, fontSize = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp),
                            fontFamily = Typo.family),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(p.p),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { done() }))
                }
                Spacer(Modifier.height(16.dp))
                DialogBtns("取消", spec.confirmLabel, ready = ready, onCancel = { nav.input = null }) { done() }
            }
        }
    }
}

/** 打开歌手：多位歌手时先让用户选 */
fun openArtists(nav: Nav, t: Track) {
    when (t.artists.size) {
        0 -> nav.toast = "没有歌手信息"
        1 -> { nav.player = false; nav.push(Page.Artist(t.artists[0].first, t.artists[0].second)) }
        else -> nav.sheet = SheetSpec("选择歌手", t.title, t.artists.map { (id, n) ->
            SheetItem(n, lead = { sz -> ArtistAvatar(id, sz) }) { nav.player = false; nav.push(Page.Artist(id, n)) }
        })
    }
}

/** 宽屏居中弹窗的开合：淡入 + 从 [origin] 放大一点，菜单和楼层回复面板共用 */
internal fun widePopupEnter(origin: androidx.compose.ui.graphics.TransformOrigin): EnterTransition = fadeIn(Motion.standard()) +
    scaleIn(Motion.hero(), initialScale = if (MotionEffects.originExpand) .84f else if (MotionEffects.pageScale) .92f else 1f, transformOrigin = origin)
internal fun widePopupExit(origin: androidx.compose.ui.graphics.TransformOrigin): ExitTransition = fadeOut(Motion.quick()) +
    scaleOut(Motion.quick(), targetScale = if (MotionEffects.originExpand) .86f else if (MotionEffects.pageScale) .96f else 1f, transformOrigin = origin)

/** 菜单顶上固定不滚的那一块：标题（或封面头部）+ 右上角关闭 */
@Composable private fun SheetTop(s: SheetSpec, wide: Boolean, onClose: () -> Unit) {
    if (s.head != null) { SheetHeadView(s.head, onClose); return }
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = if (wide) 8.dp else 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            T(trKnown(s.title), if (wide) 16 else 17, w = 800, lines = 2)
            if (!s.sub.isNullOrEmpty()) T(trKnown(s.sub), if (wide) 12 else 13, c.s, lines = 2)
        }
        CloseBtn(onClick = onClose)
    }
}

@Composable fun ActionSheet(wide: Boolean = false) {
    val nav = LocalNav.current
    val p = c
    var last by remember { mutableStateOf<SheetSpec?>(null) }
    nav.sheet?.let { last = it }
    // 右键触发的菜单：按鼠标位置弹出并用更轻的遮罩；普通确认/选择弹窗继续居中
    val anchor = remember(nav.sheet) { if (wide && nav.sheet != null && nav.sheet?.body == null) ContextMenuAnchor.takeFresh() else null }
    AnimatedVisibility(nav.sheet != null, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(if (anchor != null) 0x18000000 else if (wide) 0x55000000 else 0x80000000)).pointerInput(Unit) { detectTapGestures { nav.sheet = null } })
    }
    // PC 宽屏：右键菜单锚定在鼠标旁，其余居中弹出；手机：底部弹出
    var sheetOrigin by remember { mutableStateOf(OriginBus.tapTransformOrigin()) }
    if (nav.sheet != null) sheetOrigin = remember(nav.sheet) { OriginBus.tapTransformOrigin() }
    if (wide) AnimatedVisibility(nav.sheet != null, Modifier.fillMaxSize(), enter = widePopupEnter(sheetOrigin), exit = widePopupExit(sheetOrigin)) {
        val s = last ?: return@AnimatedVisibility
        var hostSz by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        var cardSz by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val dens = androidx.compose.ui.platform.LocalDensity.current
        val padPx = with(dens) { 12.dp.roundToPx() }
        val compact = anchor != null
        val menuW = if (compact) 264.dp else 380.dp
        var focusIdx by remember(s) { mutableStateOf(-1) }
        val menuFocus = remember { FocusRequester() }
        LaunchedEffect(s, compact) { if (s.items.isNotEmpty()) runCatching { menuFocus.requestFocus() } }
        Box(Modifier.fillMaxSize().onSizeChanged { hostSz = it }, contentAlignment = if (compact) Alignment.TopStart else Alignment.Center) {
            val posMod = if (compact) Modifier.offset {
                val maxX = (hostSz.width - cardSz.width - padPx).coerceAtLeast(padPx)
                val maxY = (hostSz.height - cardSz.height - padPx).coerceAtLeast(padPx)
                androidx.compose.ui.unit.IntOffset(
                    anchor!!.x.toInt().coerceIn(padPx, maxX),
                    anchor.y.toInt().coerceIn(padPx, maxY),
                )
            } else Modifier
            Column(
                posMod.width(menuW).heightIn(max = 620.dp)
                    .onSizeChanged { cardSz = it }
                    .background(p.sheet).nb(1.dp, p.k).topLine()
                    .focusRequester(menuFocus).focusable()
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown || s.items.isEmpty()) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { focusIdx = (focusIdx + 1) % s.items.size; true }
                            Key.DirectionUp -> { focusIdx = if (focusIdx <= 0) s.items.lastIndex else focusIdx - 1; true }
                            Key.MoveHome -> { focusIdx = 0; true }
                            Key.MoveEnd -> { focusIdx = s.items.lastIndex; true }
                            Key.Enter -> if (focusIdx in s.items.indices) { val act = s.items[focusIdx]; nav.sheet = null; act.run(); true } else false
                            else -> false
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(vertical = if (compact) 6.dp else 0.dp)
                    .padding(bottom = if (compact) 0.dp else 8.dp),
            ) {
                if (!compact) SheetTop(s, wide = true) { nav.sheet = null }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    s.body?.invoke()
                    s.items.forEachIndexed { idx, it ->
                        SheetRow(
                            it,
                            height = if (compact) 34.dp else if (s.head != null) 44.dp else 42.dp,
                            font = if (compact) 13 else 14,
                            icons = compact || s.head != null || s.items.any { x -> x.icon != null },
                            compact = compact,
                            focused = idx == focusIdx,
                            onHover = if (compact) ({ focusIdx = idx }) else null,
                        ) { nav.sheet = null; it.run() }
                    }
                }
            }
        }
    }
    else AnimatedVisibility(nav.sheet != null, Modifier.fillMaxSize(), enter = slideInVertically(sp) { it }, exit = slideOutVertically(sp) { it }) {
        val s = last ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            // 按住标题、或者列表在最上面时往下拉收起
            val pull = rememberPanelPull(s, nav.sheet != null, expandable = s.head != null) { nav.sheet = null }
            if (nav.player && PlayerLayout.spotify && s.title == cc.catsuki.nekoplay.ui.player.SLEEP_TITLE) {
                SpSleepMenu(s, pull)
                return@Box
            }
            // 普通菜单最多占半屏、带面板的 90%；分区面板默认 62%，在头部往上拖展开到 92%（用轻量 layout 限制高度）
            // 带自定义面板的（歌词偏移）要一屏放下，不卡半屏
            val frac = rememberSheetFrac(when { s.head == null -> if (s.body != null) .9f else .5f; pull.expanded -> SHEET_FULL; else -> SHEET_HALF })
            Column(Modifier.fillMaxWidth().layout { m, cs -> val p = m.measure(cs.copy(maxHeight = (cs.maxHeight * frac.value).toInt().coerceAtLeast(1))); layout(p.width, p.height) { p.place(0, 0) } }
                .panelPull(pull).background(p.sheet).topLine().pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding().padding(bottom = 8.dp)) {
                PanelGrip()
                SheetTop(s, wide = false) { nav.sheet = null }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    s.body?.invoke()
                    s.items.forEach { it -> SheetRow(it, 52.dp, 16, s.head != null) { nav.sheet = null; it.run() } }
                }
            }
        }
    }
}

// ======================= 歌手页 =======================

fun cellQualitySheet(nav: Nav) {
    nav.sheet = SheetSpec("流量音质", null, listOf(SheetItem("和 Wi-Fi 一样", on = Engine.qualityCell < 0) { Engine.changeCellQuality(-1); nav.toast = "流量音质：和 Wi-Fi 一样" }) +
        SourceApi.LEVEL_LABELS.mapIndexed { i, l ->
            SheetItem(l, on = i == Engine.qualityCell) { Engine.changeCellQuality(i); nav.toast = "流量音质：" + AudioQuality.name(i) }
        }.reversed())
}

fun qualitySheet(nav: Nav) {
    nav.sheet = SheetSpec("选择音质", null, SourceApi.LEVEL_LABELS.mapIndexed { i, l ->
        SheetItem(l, on = i == Engine.quality) { Engine.changeQuality(i); nav.toast = "音质：" + AudioQuality.name(i) }
    }.reversed())
}

// ======================= 歌单列表页（相关歌单 / 以后的歌单广场共用） =======================

@Composable fun ChipRow(items: List<String>, sel: Int, onSel: (Int) -> Unit) {
    LazyRow(Modifier.fillMaxWidth().layoutNoPad(18.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(items) { i, l -> ChipBtn(l, i == sel) { if (i != sel) onSel(i) } }
    }
}

/** 滑到列表底部附近时触发 */
@Composable fun androidx.compose.foundation.lazy.LazyListState.nearEnd(): Boolean {
    val e by remember(this) { derivedStateOf { (layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= layoutInfo.totalItemsCount - 4 } }
    return e
}

/** 收藏 / 关注切换：马上生效；取消的给 5 秒撤销，撤销就是再收藏 / 关注回来。[verb] 是「收藏」或「关注」 */
internal fun toggleWithUndo(nav: Nav, verb: String, name: String, on: Boolean, onFail: () -> Unit, onUndo: () -> Unit = {}, act: suspend (Boolean) -> Unit) {
    Store.run {
        try {
            act(on)
            if (on) { nav.toast = "已$verb"; return@run }
            Undo.offer("已取消$verb", name) {
                onUndo()
                Store.run { try { act(true) } catch (e: Exception) { onFail(); nav.toast = "操作失败：${e.message}" } }
            }
        } catch (e: Exception) { onFail(); nav.toast = "操作失败：${e.message}" }
    }
}

@Composable fun FollowBtn(initial: Boolean, off: String, on: String, ready: Boolean = true, act: suspend (Boolean) -> Unit) {
    val nav = LocalNav.current
    var v by remember(initial) { mutableStateOf(initial) }
    val p = c
    val bg = androidx.compose.animation.animateColorAsState(if (v) Color.Transparent else p.k, Motion.standard(), label = "fb")
    val fg = if (v) p.k else p.tagFg
    Box(Modifier.press(.96f, true) {
        if (!ready) return@press
        val n = !v; v = n
        toggleWithUndo(nav, off, "", n, onFail = { v = !v }, onUndo = { v = true }, act = act)
    }.height(48.dp).drawBehind { drawRect(bg.value) }.nbf(1.dp, p.k).padding(horizontal = 14.dp).animateContentSize(Motion.standard()), contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(v, transitionSpec = { fadeIn(Motion.standard()) togetherWith fadeOut(Motion.quick()) }, label = "ft") { x ->
            T(if (x) on else "+ $off", 15, fg, 700)
        }
    }
}

// ======================= 启动更新弹窗（带动效；全程纯绘制/graphicsLayer 0 重组） =======================
@Composable fun UpdateDialog(wide: Boolean) {
    val nav = LocalNav.current
    val p = c
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    var last by remember { mutableStateOf<Updater.Info?>(null) }
    Updater.dialog?.let { last = it }
    // 在更新页里不弹；已经弹着时进更新页就收起。直接清掉，离开更新页也不会再补弹
    val here = nav.onUpdatePage
    LaunchedEffect(here, Updater.dialog) { if (here) Updater.dialog = null }
    val show = Updater.dialog != null && !here
    val step = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(show) {
        if (show) {
            if (AnimStyle.off) step.snapTo(1f)
            else { step.snapTo(0f); step.animateTo(1f, Motion.standard()) }
        }
    }
    AnimatedVisibility(show, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(if (wide) 0x5C000000 else 0x80000000))
            .pointerInput(Unit) { detectTapGestures { Updater.dialog = null } })
    }
    AnimatedVisibility(show, Modifier.fillMaxSize(),
        enter = fadeIn(Motion.standard()) + scaleIn(Motion.hero(), initialScale = .88f) + slideInVertically(Motion.hero()) { it / 8 },
        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = .94f) + slideOutVertically(Motion.quick()) { it / 12 }) {
        val info = last ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = if (wide) 440.dp else 380.dp).fillMaxWidth().background(p.sheet).pointerInput(Unit) { detectTapGestures { } }) {
                val look = updLook(info)
                val art = look != UpdLook.PAIR
                if (look == UpdLook.ART) UpdateArt(info.commit, p.sheet, 190.dp, side = false)
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (art) HeadBadges(UpdPhase.FOUND, Modifier.weight(1f)) else { PhaseBadge(UpdPhase.FOUND); Spacer(Modifier.weight(1f)) }
                        if (!art) T(Updater.channel.badge, 11, p.s, 700, mono = true, ls = .12f)
                        Box(Modifier.background(p.sheet)) { IconHit(NIcons.close, color = if (art) p.k else p.s) { Updater.dialog = null } }
                    }
                    if (look == UpdLook.BIRD) Bird(info.commit, 112.dp, Modifier.padding(top = 4.dp).align(Alignment.CenterHorizontally))
                    val gap = when (look) { UpdLook.ART -> 92.dp; UpdLook.PAIR -> 12.dp; UpdLook.BIRD -> 4.dp }
                    Column(Modifier.padding(top = gap).graphicsLayer { val s1 = (step.value * 1.4f).coerceIn(0f, 1f); alpha = s1; translationY = (1f - s1) * 10f }) {
                        T(tr("发现新版本"), 24, p.k, 800)
                        if (art) VersionLines(look, info, Modifier.padding(top = 6.dp)) else Box(Modifier.padding(top = 14.dp)) { VersionPair(info, side = false) }
                    }
                    CheckLine(info, Modifier.padding(top = 12.dp))
                    Box(Modifier.padding(top = 14.dp).graphicsLayer { val s2 = ((step.value - 0.18f) * 1.4f).coerceIn(0f, 1f); alpha = s2; translationY = (1f - s2) * 12f }) {
                        ChangeList("更新内容", newChanges(info), maxH = 190.dp)
                    }
                    Column(Modifier.padding(top = 16.dp).graphicsLayer { val s3 = ((step.value - 0.34f) * 1.55f).coerceIn(0f, 1f); alpha = s3
                    translationY = (1f - s3) * 12f }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UpdateActions(info) { target -> Updater.dialog = null; runCatching { uri.openUri(target) }.onFailure { nav.toast = "打不开浏览器" } }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlineBtn("查看详情", Btn.M, modifier = Modifier.weight(1f)) { Updater.dialog = null; runCatching { uri.openUri(info.page) } }
                            OutlineBtn("跳过此版本", Btn.M, modifier = Modifier.weight(1f)) { Updater.skip(info.title); nav.toast = "已跳过 ${info.title}" }
                            OutlineBtn("稍后再说", Btn.M, modifier = Modifier.weight(1f)) { Updater.dialog = null }
                        }
                    }
                }
            }
        }
    }
}

// ======================= 收藏的专辑 / 关注的歌手 =======================
