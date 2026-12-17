package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

// ======================= 操作菜单（底部弹出） =======================
/** lead：行首的小图（比如歌手头像），参数是图的边长 */
data class SheetItem(val label: String, val danger: Boolean = false, val icon: String? = null, val chip: SheetChip? = null,
    val lead: (@Composable (Dp) -> Unit)? = null, val run: () -> Unit)
/** head 不为空时用播放页「更多」那种分区面板：封面头部 + 大按钮 + 带图标的列表（见 PlayerMore.kt） */
data class SheetSpec(val title: String, val sub: String?, val items: List<SheetItem>, val head: SheetHead? = null)

/**
 * 曲目长按 / 播放页「更多」的菜单。每个内置项都有固定 id（PluginBridge.TRACK_MENU_IDS），
 * 插件可以隐藏内置项（menu.hide），也可以用 before / after 把自己的动作插到指定位置（见 docs/plugin-api.md）
 */
fun trackActions(nav: Nav, t: Track, fromPl: String? = null, onPinTop: (() -> Unit)? = null, onManage: (() -> Unit)? = null) {
    val items = trackItems(nav, t, fromPl)
    // 歌单里长按才有：置顶、排序与多选（进入歌单管理模式，默认选中长按的这首）
    if (onManage != null) items.add(0, "manage" to SheetItem("排序与多选", icon = NIcons.queue) { onManage() })
    if (onPinTop != null) items.add(0, "pinTop" to SheetItem("置顶", icon = NIcons.pinTop) { onPinTop() })
    val onArtist: (() -> Unit)? = if (t.local) null else ({ nav.sheet = null; openArtists(nav, t) })
    nav.sheet = SheetSpec(
        t.title,
        t.artist,
        withPluginMenu(nav, t, items),
        head = SheetHead(t.cover, t.title, t.artist, onSub = onArtist),
    )
}

/** 曲目菜单的内置项（带固定 id），长按菜单和播放页「更多」共用 */
fun trackItems(nav: Nav, t: Track, fromPl: String? = null): MutableList<Pair<String, SheetItem>> {
    val liked = t.id in Store.likedIds.value
    val items = mutableListOf<Pair<String, SheetItem>>()
    fun add(id: String, item: SheetItem) { items += id to item }
    add("next", SheetItem("下一首播放", icon = NIcons.nextFill) { Ctl.enqueueNext(t); nav.toast = "已加入「下一首播放」" })
    add("queue", SheetItem("加入播放队列", icon = NIcons.queue) { Ctl.enqueue(t); nav.toast = "已加入播放队列" })
    // 本地 / WebDAV 的歌：没有在线来源的那几项
    if (t.local) {
        add("like", SheetItem(if (liked) "取消喜欢" else "加入「本机喜欢」", icon = NIcons.heartLine) { Store.toggleLike(t) { nav.toast = it }; nav.toast = if (liked) "已取消喜欢" else "已加入「本机喜欢」" })
        add("addToPlaylist", SheetItem("添加到歌单…", icon = NIcons.plus) { addToPlaylist(nav, t) })
        if (fromPl?.startsWith("lpl:") == true) add("removeFromPlaylist", SheetItem("从这个歌单删除", danger = true, icon = NIcons.trash) { LocalLib.remove(fromPl, t.id); nav.toast = "已从歌单删除" })
        if (Features.on("card")) add("card", SheetItem("歌词卡片", icon = NIcons.image) { nav.player = false; nav.push(Page.LyricCard(t)) })
        if (Features.on("offset") && Now.state.value.current?.id == t.id) add("offset", SheetItem("歌词偏移", icon = NIcons.shift) { offsetSheet(nav, t) })
        add("effects", SheetItem("效果器 / 均衡器", icon = NIcons.chart) { nav.player = false; nav.push(Page.Effects) })
        if (Plat.impl.vst != null && Features.on("vst")) add("vst", SheetItem("VST 插件 / 可视化仪 (Beta)", icon = NIcons.code) { nav.player = false; nav.push(Page.Vst) })
        return items
    }
    add("like", SheetItem(if (liked) "取消喜欢" else "加入「我喜欢」", icon = NIcons.heartLine) { Store.toggleLike(t) { nav.toast = it }; nav.toast = if (liked) "已取消喜欢" else "已加入「我喜欢」" })
    t.artists.forEach { (id, name) -> add("artist", SheetItem("歌手：$name", icon = NIcons.user) { nav.player = false; nav.push(Page.Artist(id, name)) }) }
    if (t.albumId.isNotEmpty() && t.albumId != "0") add("album", SheetItem("专辑：${t.album}", icon = NIcons.disc) { nav.player = false; nav.push(Page.Album(t.albumId, t.album, t.cover)) })
    add("addToPlaylist", SheetItem("添加到歌单…", icon = NIcons.plus) { addToPlaylist(nav, t) })
    if (fromPl != null) add("removeFromPlaylist", SheetItem("从这个歌单删除", danger = true, icon = NIcons.trash) {
        if (fromPl.startsWith("lpl:")) { LocalLib.remove(fromPl, t.id); nav.toast = "已从歌单删除"; return@SheetItem }
        Store.run { try { SourceApi.playlistTracks(fromPl, "del", listOf(t.id)); nav.toast = "已从歌单删除"; Store.refreshPlaylists(fromPl) } catch (e: Exception) { nav.toast = "删除失败：${e.message}" } }
    })
    if (Downloads.has(t.id)) add("deleteDownload", SheetItem("删除下载", danger = true, icon = NIcons.trash) { Downloads.delete(t.id); nav.toast = "已删除下载" })
    else if (Features.on("dl")) add("download", SheetItem("下载…", icon = NIcons.download) { downloadSheet(nav, listOf(t)) })
    add("comments", SheetItem("查看评论", icon = NIcons.comment) { nav.comments = t })
    if (SourceApi.hasSongWiki(t.id)) add("wiki", SheetItem("音乐百科", icon = NIcons.doc) { nav.player = false; nav.push(Page.SongWiki(t)) })
    if (Features.on("card")) add("card", SheetItem("歌词卡片", icon = NIcons.image) { nav.player = false; nav.push(Page.LyricCard(t)) })
    if (Features.on("offset") && Now.state.value.current?.id == t.id) add("offset", SheetItem("歌词偏移" + LyricOffset.song(t.id).let { if (it == 0L) "" else "（%+.1f 秒）".format(it / 1000f) }, icon = NIcons.shift) { offsetSheet(nav, t) })
    add("effects", SheetItem("效果器 / 均衡器", icon = NIcons.chart) { nav.player = false; nav.push(Page.Effects) })
    if (Plat.impl.vst != null && Features.on("vst")) add("vst", SheetItem("VST 插件 / 可视化仪 (Beta)", icon = NIcons.code) { nav.player = false; nav.push(Page.Vst) })
    add("similar", SheetItem("相似歌曲", icon = NIcons.radio) { nav.player = false; nav.push(Page.Detail("simi", t.id, "相似：${t.title}", t.cover)) })
    add("playlists", SheetItem("包含这首歌的歌单", icon = NIcons.library) { nav.player = false; nav.push(Page.Playlists("simi", t.id, "相关歌单")) })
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
        LocalLib.lists.value.forEach { l -> add(SheetItem("本地 · " + l.name) { addLocal(l.id, l.name) }) }
        mine.forEach { pl -> add(SheetItem(if (pl.liked) "我喜欢" else pl.name) { add(pl) }) }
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

/** 长按本地歌单：改名 / 删除 */
fun localPlaylistActions(nav: Nav, id: String, name: String) {
    nav.sheet = SheetSpec(name, "本地歌单", listOf(
        SheetItem("改名") { nav.input = InputSpec("歌单改名", name) { n -> LocalLib.rename(id, n); nav.toast = "已改名" } },
        SheetItem("删除歌单", danger = true) {
            nav.sheet = SheetSpec("确定删除「$name」？", "删除后无法恢复", listOf(SheetItem("删除", danger = true) { LocalLib.delete(id); nav.toast = "已删除" }))
        },
    ))
}

/** 曲库里长按歌单：自己的可以删除，收藏的可以取消收藏 */
fun playlistActions(nav: Nav, pl: Playlist) {
    nav.sheet = SheetSpec(pl.name, "${pl.count} 首", listOf(
        if (pl.mine) SheetItem("删除歌单", danger = true) {
            nav.sheet = SheetSpec("确定删除「${pl.name}」？", "删除后无法恢复", listOf(SheetItem("删除", danger = true) {
                Store.run { try { SourceApi.deletePlaylist(pl.id); nav.toast = "已删除"; Store.refreshPlaylists() } catch (e: Exception) { nav.toast = "删除失败：${e.message}" } }
            }))
        } else SheetItem("取消收藏", danger = true) {
            Store.run { try { SourceApi.subscribePlaylist(pl.id, false); nav.toast = "已取消收藏"; Store.refreshPlaylists() } catch (e: Exception) { nav.toast = "操作失败：${e.message}" } }
        }
    ))
}

// ======================= 文字输入框 =======================
data class InputSpec(val title: String, val hint: String, val onDone: (String) -> Unit)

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
        var text by remember(spec) { mutableStateOf("") }
        val fr = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(spec) { fr.requestFocus() }
        fun done() { val v = text.trim(); if (v.isEmpty()) return; nav.input = null; spec.onDone(v) }
        Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(horizontal = 28.dp).widthIn(max = 420.dp).fillMaxWidth().background(p.sheet).nb(1.dp, p.k).topLine().pointerInput(Unit) { detectTapGestures { } }.padding(18.dp)) {
                T(tr(spec.title), 17, w = 800); Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().nbf(1.dp, p.k).padding(horizontal = 12.dp, vertical = 12.dp)) {
                    if (text.isEmpty()) T(trKnown(spec.hint), 15, p.s)
                    androidx.compose.foundation.text.BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = p.k, fontSize = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp), fontFamily = Typo.family),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(p.p),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { done() }))
                }
                Spacer(Modifier.height(16.dp))
                DialogBtns("取消", "确定", onCancel = { nav.input = null }) { done() }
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

@Composable fun ActionSheet(wide: Boolean = false) {
    val nav = LocalNav.current
    val p = c
    var last by remember { mutableStateOf<SheetSpec?>(null) }
    nav.sheet?.let { last = it }
    AnimatedVisibility(nav.sheet != null, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(if (wide) 0x55000000 else 0x80000000)).pointerInput(Unit) { detectTapGestures { nav.sheet = null } })
    }
    // PC 宽屏：居中的小弹窗（源点插件启用时从被点控件方向展开并缩回）；手机：底部弹出
    var sheetOrigin by remember { mutableStateOf(OriginBus.tapTransformOrigin()) }
    if (nav.sheet != null) sheetOrigin = remember(nav.sheet) { OriginBus.tapTransformOrigin() }
    if (wide) AnimatedVisibility(nav.sheet != null, Modifier.fillMaxSize(),
        enter = fadeIn(Motion.standard()) + scaleIn(Motion.hero(), initialScale = if (MotionEffects.originExpand) .84f else if (MotionEffects.pageScale) .92f else 1f, transformOrigin = sheetOrigin),
        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = if (MotionEffects.originExpand) .86f else if (MotionEffects.pageScale) .96f else 1f, transformOrigin = sheetOrigin)) {
        val s = last ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.width(380.dp).heightIn(max = 620.dp).background(p.sheet).nb(1.dp, p.k).topLine().pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                if (s.head != null) SheetHeadView(s.head, {}, {})
                else Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp)) {
                    T(trKnown(s.title), 16, w = 800, lines = 2); if (s.sub != null) T(trKnown(s.sub), 12, p.s, lines = 2)
                }
                s.items.forEach { it -> SheetRow(it, if (s.head != null) 44.dp else 42.dp, 14, s.head != null) { nav.sheet = null; it.run() } }
            }
        }
    }
    else AnimatedVisibility(nav.sheet != null, Modifier.fillMaxSize(), enter = slideInVertically(sp) { it }, exit = slideOutVertically(sp) { it }) {
        val s = last ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            // 普通菜单最多占半屏；分区面板默认 62%，在头部往上拖展开到 92%（用轻量 layout 限制高度）
            val drag = remember(s) { if (s.head != null) SheetDrag { nav.sheet = null } else null }
            val frac = rememberSheetFrac(drag)
            Column(Modifier.fillMaxWidth().layout { m, cs -> val p = m.measure(cs.copy(maxHeight = (cs.maxHeight * frac.value).toInt().coerceAtLeast(1))); layout(p.width, p.height) { p.place(0, 0) } }
                .background(p.sheet).topLine().pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding().padding(bottom = 8.dp)) {
                if (s.head != null && drag != null) SheetHeadView(s.head, drag::drag, drag::end)
                else Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 10.dp)) {
                    T(trKnown(s.title), 17, w = 800); if (s.sub != null) T(trKnown(s.sub), 13, p.s)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    s.items.forEach { it -> SheetRow(it, 52.dp, 16, s.head != null) { nav.sheet = null; it.run() } }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE, vertical = 8.dp)) { OutlineBtn("取消", Btn.M, modifier = Modifier.fillMaxWidth()) { nav.sheet = null } }
            }
        }
    }
}

// ======================= 歌手页 =======================

fun cellQualitySheet(nav: Nav) {
    nav.sheet = SheetSpec("流量音质", "用手机流量时自动换成这个档位，省流量", listOf(SheetItem((if (Engine.qualityCell < 0) "✓  " else "    ") + "和 Wi-Fi 一样") { Engine.changeCellQuality(-1); nav.toast = "流量音质：和 Wi-Fi 一样" }) +
        SourceApi.LEVEL_LABELS.mapIndexed { i, l ->
            SheetItem((if (i == Engine.qualityCell) "✓  " else "    ") + l) { Engine.changeCellQuality(i); nav.toast = "流量音质：" + AudioQuality.name(i) }
        }.reversed())
}

fun qualitySheet(nav: Nav) {
    nav.sheet = SheetSpec("选择音质", "选中的档位拿不到时会自动降一档；无损和 Hi-Res 需要会员", SourceApi.LEVEL_LABELS.mapIndexed { i, l ->
        SheetItem((if (i == Engine.quality) "✓  " else "    ") + l) { Engine.changeQuality(i); nav.toast = "音质：" + AudioQuality.name(i) }
    }.reversed())
}

// ======================= 歌单列表页（相关歌单 / 以后的歌单广场共用） =======================

@Composable fun MultiChipRow(items: List<String>, on: (Int) -> Boolean, onToggle: (Int) -> Unit) {
    val p = c
    LazyRow(Modifier.fillMaxWidth().layoutNoPad(18.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(items) { i, l -> ChipBtn(l, on(i)) { onToggle(i) } }
    }
}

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

@Composable fun FollowBtn(initial: Boolean, off: String, on: String, ready: Boolean = true, act: suspend (Boolean) -> Unit) {
    val nav = LocalNav.current
    var v by remember(initial) { mutableStateOf(initial) }
    val p = c
    val bg = androidx.compose.animation.animateColorAsState(if (v) Color.Transparent else p.k, Motion.standard(), label = "fb")
    val fg = if (v) p.k else p.tagFg
    Box(Modifier.press(.96f, true) {
        if (!ready) return@press
        val n = !v; v = n
        Store.run { try { act(n); nav.toast = if (n) "已$off" else "已取消$off" } catch (e: Exception) { v = !n; nav.toast = "操作失败：${e.message}" } }
    }.height(48.dp).drawBehind { drawRect(bg.value) }.nbf(1.dp, p.k).padding(horizontal = 14.dp).animateContentSize(Motion.standard()), contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(v, transitionSpec = { fadeIn(Motion.standard()) togetherWith fadeOut(Motion.quick()) }, label = "ft") { x ->
            T(if (x) on else "+ $off", 15, fg, 700)
        }
    }
}

// ======================= 启动更新弹窗（带动效；全程纯绘制/graphicsLayer 0 重组） =======================
@Composable private fun UpdatePulseDot(active: Boolean) {
    val pulse = if (active && !AnimStyle.off) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "updPulse").animateFloat(
            0.35f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(950, easing = androidx.compose.animation.core.FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "dot"
        )
    } else null
    Box(Modifier.size(6.dp).graphicsLayer { alpha = pulse?.value ?: 1f }.background(Color.White, androidx.compose.foundation.shape.CircleShape))
}

/** 更新弹窗里的下载进度：进度条 + 一行说明（百分比和大小、校验中、出错原因或安装提示） */
@Composable private fun UpdateProgress(s: UpdateDownload.State) {
    val p = c
    val frac = when (s) {
        is UpdateDownload.State.Running -> if (s.total > 0) (s.got.toFloat() / s.total).coerceIn(0f, 1f) else 0f
        is UpdateDownload.State.Verifying, is UpdateDownload.State.Ready -> 1f
        is UpdateDownload.State.Failed -> 0f
    }
    val shown by androidx.compose.animation.core.animateFloatAsState(frac, if (AnimStyle.off) androidx.compose.animation.core.snap<Float>() else tween<Float>(160))
    val text = when (s) {
        is UpdateDownload.State.Running ->
            if (s.total > 0) "${(frac * 100).toInt()}%  ·  ${UpdateDownload.fmtSize(s.got)} / ${UpdateDownload.fmtSize(s.total)}"
            else UpdateDownload.fmtSize(s.got)
        is UpdateDownload.State.Verifying -> tr("正在校验安装包…")
        is UpdateDownload.State.Ready -> s.hint ?: tr("已下载并通过校验，正在打开安装")
        is UpdateDownload.State.Failed -> s.msg
    }
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(p.l2).drawBehind {
            drawRect(p.p, size = androidx.compose.ui.geometry.Size(size.width * shown, size.height))
        })
        T(text, 12, p.s, mono = s is UpdateDownload.State.Running, lines = 3, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable fun UpdateDialog(wide: Boolean) {
    val nav = LocalNav.current
    val p = c
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    var last by remember { mutableStateOf<Updater.Info?>(null) }
    Updater.dialog?.let { last = it }
    val show = Updater.dialog != null
    val sweep = remember { androidx.compose.animation.core.Animatable(0f) }
    val step = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(show) {
        if (show) {
            if (AnimStyle.off) { sweep.snapTo(1f); step.snapTo(1f) }
            else { sweep.snapTo(0f); step.snapTo(0f); launch { sweep.animateTo(1f, Motion.page()) }; launch { step.animateTo(1f, Motion.standard()) } }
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
            Column(Modifier.widthIn(max = if (wide) 440.dp else 380.dp).fillMaxWidth().background(p.sheet).nb(1.dp, p.k).pointerInput(Unit) { detectTapGestures { } }) {
                Box(Modifier.fillMaxWidth().height(3.dp).drawBehind {
                    drawRect(p.l2)
                    drawRect(p.p, size = androidx.compose.ui.geometry.Size(size.width * sweep.value, size.height))
                })
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth().graphicsLayer { val s1 = (step.value * 1.4f).coerceIn(0f, 1f); alpha = s1; translationY = (1f - s1) * 10f }, verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.background(p.p).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            UpdatePulseDot(show); Spacer(Modifier.width(6.dp))
                            T(if (Updater.nightly) "BETA" else "UPDATE", 11, Color.White, 800, mono = true, ls = .06f)
                        }
                        Spacer(Modifier.width(10.dp)); T(tr("发现新版本"), 18, p.k, 800, modifier = Modifier.weight(1f))
                        IconHit(NIcons.close, color = p.s) { Updater.dialog = null }
                    }
                    Row(Modifier.padding(top = 10.dp).graphicsLayer { val s1 = (step.value * 1.4f).coerceIn(0f, 1f); alpha = s1; translationY = (1f - s1) * 10f }, verticalAlignment = Alignment.CenterVertically) {
                        T("v$APP_VERSION", 13, p.s, 600, mono = true); T("  →  ", 13, p.s, 700, mono = true); T(info.title, 14, p.p, 800, mono = true)
                    }
                    Box(Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = 64.dp, max = 210.dp)
                        .graphicsLayer { val s2 = ((step.value - 0.18f) * 1.4f).coerceIn(0f, 1f); alpha = s2; translationY = (1f - s2) * 12f }
                        .background(p.page).border(1.dp, p.l2).verticalScroll(rememberScrollState()).padding(12.dp)) {
                        T(info.notes.ifBlank { tr("包含新功能与稳定性修复，建议更新体验。") }, 13, p.k, lines = 40, lh = 1.55f)
                    }
                    if (Updater.nightly) T(tr("当前为预发布测试通道，直接下载对应平台安装包覆盖安装即可。"), 11, p.s, modifier = Modifier.padding(top = 6.dp).graphicsLayer { alpha = ((step.value - 0.18f) * 1.4f).coerceIn(0f, 1f) })
                    Column(Modifier.padding(top = 16.dp).graphicsLayer { val s3 = ((step.value - 0.34f) * 1.55f).coerceIn(0f, 1f); alpha = s3; translationY = (1f - s3) * 12f }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 安卓 / 桌面：在应用里下载、核对大小和 SHA-256 后调起安装；iOS 或拿不到安装包时照旧打开浏览器
                        val inApp = UpdateDownload.supported && info.asset != null
                        val dl = if (inApp) UpdateDownload.stateFor(info) else null
                        if (dl != null) UpdateProgress(dl)
                        when {
                            !inApp -> PrimaryBar("立即下载更新", NIcons.download, Modifier.fillMaxWidth()) {
                                val target = info.url ?: info.page; Updater.dialog = null
                                runCatching { uri.openUri(target) }.onFailure { nav.toast = "打不开浏览器" }
                            }
                            dl == null -> PrimaryBar("立即下载更新", NIcons.download, Modifier.fillMaxWidth()) { UpdateDownload.start(info) }
                            dl is UpdateDownload.State.Running || dl is UpdateDownload.State.Verifying ->
                                OutlineBtn("取消下载", Btn.L, modifier = Modifier.fillMaxWidth()) { UpdateDownload.cancel() }
                            dl is UpdateDownload.State.Ready -> PrimaryBar("安装更新", NIcons.download, Modifier.fillMaxWidth()) { UpdateDownload.install() }
                            else -> PrimaryBar("重新下载", NIcons.download, Modifier.fillMaxWidth()) { UpdateDownload.start(info) }
                        }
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
