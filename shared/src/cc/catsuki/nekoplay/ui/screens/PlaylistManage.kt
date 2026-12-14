package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import kotlinx.coroutines.delay

/**
 * 歌单管理 / 排列模式（入口在曲目长按菜单「排序与多选」）：
 * 顶部「已选择 N 项」+「全选」，每行左侧多选框 + 封面 + 歌名/歌手专辑 + 右侧三横线拖拽换位（拖动时整行连封面一起走），
 * 底部「下一首播放 / 收藏到歌单 / 下载 / 删除」批量操作栏。
 * initialSelected：从哪首歌长按进来的，进入时默认选中并滚到它那里。
 */
@Composable
internal fun PlaylistManageView(
    tracks: List<Track>,
    canRemove: Boolean,
    onReorder: (List<Track>) -> Unit,
    onRemoveMany: (List<Track>) -> Unit,
    initialSelected: String? = null,
    onClose: () -> Unit,
) {
    val nav = LocalNav.current
    val p = c
    var working by remember { mutableStateOf(tracks) }
    var selected by remember { mutableStateOf(if (initialSelected != null && tracks.any { it.id == initialSelected }) setOf(initialSelected) else emptySet()) }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var pointerY by remember { mutableFloatStateOf(Float.NaN) }

    LaunchedEffect(tracks) {
        if (dragId == null) {
            working = tracks
            val valid = tracks.mapTo(HashSet()) { it.id }
            selected = selected.filterTo(HashSet()) { it in valid }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        val idx = if (initialSelected == null) -1 else working.indexOfFirst { it.id == initialSelected }
        // 往上留两行，让长按的那首不贴在顶栏下面
        if (idx > 2) listState.scrollToItem(idx - 2)
    }
    val rowPx = with(LocalDensity.current) { 64.dp.toPx() }
    val handleWidthPx = with(LocalDensity.current) { 56.dp.toPx() }
    val haptic = LocalHapticFeedback.current
    val curWorking by rememberUpdatedState(working)
    val curOnReorder by rememberUpdatedState(onReorder)
    val allSelected = working.isNotEmpty() && selected.size == working.size
    val picked = remember(working, selected) { working.filter { it.id in selected } }

    fun applyDragDelta(delta: Float) {
        val idx = dragIndex
        if (idx < 0) return
        val res = PlaylistOrder.dragStep(curWorking, idx, dragOffsetY + delta, rowPx)
        dragOffsetY = res.offsetY
        if (res.moved) {
            val firstIdx = listState.firstVisibleItemIndex
            val firstOff = listState.firstVisibleItemScrollOffset
            working = res.list
            dragIndex = res.index
            // 换位涉及当前顶部锚点项时锁定滚动位置，防止 LazyColumn 跟着被拖项猛跳一行
            if (idx == firstIdx || res.index == firstIdx) {
                listState.requestScrollToItem(firstIdx, firstOff)
            }
        }
    }

    // 拖近列表上下边缘时平滑自动滚动，同时把滚动量补回拖拽位移以保持跟手
    LaunchedEffect(dragId) {
        if (dragId == null) return@LaunchedEffect
        val edgePx = rowPx * 1.1f
        while (dragId != null) {
            val y = pointerY
            val vpH = listState.layoutInfo.viewportSize.height.toFloat()
            if (!y.isNaN() && vpH > 0f) {
                val speed = when {
                    y < edgePx -> -((edgePx - y) / edgePx).coerceIn(0f, 1f) * 14f
                    y > vpH - edgePx -> ((y - (vpH - edgePx)) / edgePx).coerceIn(0f, 1f) * 14f
                    else -> 0f
                }
                if (speed != 0f) {
                    val scrolled = listState.scrollBy(speed)
                    if (scrolled != 0f) applyDragDelta(scrolled)
                }
            }
            delay(16L)
        }
    }

    Column(Modifier.fillMaxSize().background(p.page)) {
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).press(.92f, true, onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                NIcon(NIcons.back, 20.dp)
            }
            Spacer(Modifier.width(4.dp))
            T(
                "${tr("已选择")} ${selected.size} ${tr("项")}",
                17,
                w = 800,
                modifier = Modifier.weight(1f),
            )
            LinkBtn(if (allSelected) "取消全选" else "全选", 14) {
                selected = if (allSelected) emptySet() else working.mapTo(HashSet()) { it.id }
            }
        }
        Rule()

        // 手势挂在静止的 LazyColumn 外层坐标系，避免行自身 translationY 造成本地坐标反馈抽搐
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.position.x < size.width - handleWidthPx) return@awaitEachGesture
                        val relY = down.position.y.toInt() - listState.layoutInfo.viewportStartOffset
                        val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                            relY in it.offset..(it.offset + it.size)
                        } ?: return@awaitEachGesture
                        val hitTrack = curWorking.getOrNull(hit.index) ?: return@awaitEachGesture
                        down.consume()
                        dragId = hitTrack.id
                        dragIndex = hit.index
                        dragOffsetY = 0f
                        pointerY = down.position.y
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        try {
                            verticalDrag(down.id) { change ->
                                val dy = change.positionChange().y
                                change.consume()
                                pointerY = change.position.y
                                applyDragDelta(dy)
                            }
                        } finally {
                            val finalList = curWorking
                            dragId = null
                            dragIndex = -1
                            dragOffsetY = 0f
                            pointerY = Float.NaN
                            curOnReorder(finalList)
                        }
                    }
                },
            state = listState,
            userScrollEnabled = dragId == null,
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            itemsIndexed(working, key = { _, t -> t.id }) { _, t ->
                val isChecked = t.id in selected
                val isDragging = dragId == t.id
                val sub = if (t.album.isNotEmpty()) "${t.artist} - ${t.album}" else t.artist
                Row(
                    Modifier
                        .then(if (isDragging) Modifier else Modifier.animateItem())
                        .fillMaxWidth()
                        .height(64.dp)
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer {
                            if (isDragging) {
                                translationY = dragOffsetY
                                scaleX = 1.02f
                                scaleY = 1.02f
                            }
                        }
                        .background(if (isDragging) p.l3 else Color.Transparent)
                        .press(.99f) {
                            if (dragId == null) {
                                selected = if (isChecked) selected - t.id else selected + t.id
                            }
                        }
                        .padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CheckBoxMark(isChecked)
                    Spacer(Modifier.width(12.dp))
                    Cover(t.cover, 44.dp, t.title)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        T(t.title, 15, w = 600, lines = 1)
                        Spacer(Modifier.height(2.dp))
                        T(sub, 12, p.s, lines = 1)
                    }
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        NIcon(NIcons.queue, 18.dp, if (isDragging) p.p else p.s)
                    }
                }
            }
        }

        Rule()
        Row(
            Modifier.fillMaxWidth().background(p.sheet).navigationBarsPadding().height(62.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            val active = picked.isNotEmpty()
            ManageBarBtn("下一首播放", NIcons.nextFill, active, Modifier.weight(1f)) {
                picked.asReversed().forEach { Ctl.enqueueNext(it) }
                nav.toast = "已加入「下一首播放」"
            }
            ManageBarBtn("收藏到歌单", NIcons.plus, active, Modifier.weight(1f)) {
                addTracksToPlaylist(nav, picked)
            }
            if (Features.on("dl")) {
                ManageBarBtn("下载", NIcons.download, active, Modifier.weight(1f)) {
                    val online = picked.filter { !it.local }
                    if (online.isEmpty()) nav.toast = "所选均为本地歌曲"
                    else downloadSheet(nav, online)
                }
            }
            if (canRemove) {
                ManageBarBtn("删除", NIcons.trash, active, Modifier.weight(1f), danger = true) {
                    val targets = picked
                    selected = emptySet()
                    onRemoveMany(targets)
                }
            }
        }
    }
}

@Composable
private fun CheckBoxMark(checked: Boolean) {
    val p = c
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .size(20.dp)
            .then(
                if (checked) Modifier.background(p.p, shape)
                else Modifier.border(1.5.dp, p.s, shape),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) T("✓", 13, Color.White, 800)
    }
}

@Composable
private fun ManageBarBtn(
    label: String,
    icon: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val p = c
    val tint = if (danger) p.bad else p.k
    Column(
        modifier
            .alpha(if (enabled) 1f else 0.36f)
            .press(if (enabled) .94f else 1f, haptic = enabled) { if (enabled) onClick() }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NIcon(icon, 20.dp, tint)
        Spacer(Modifier.height(4.dp))
        T(tr(label), 11, tint, w = 600, lines = 1)
    }
}

/** 批量收藏多首曲目到本机歌单或同源账号歌单 */
fun addTracksToPlaylist(nav: Nav, tracks: List<Track>) {
    if (tracks.isEmpty()) return
    if (tracks.size == 1) {
        addToPlaylist(nav, tracks.first())
        return
    }
    val pids = tracks.mapNotNull { if (Plugins.isPlugin(it.id)) Plugins.pidOf(it.id) else null }.distinct()
    val src = if (pids.size == 1 && tracks.none { it.local }) Plugins.get(pids.first()) else null
    val isMain = src != null && src.id == Plugins.main()?.id
    val srcLoggedIn = src != null && (if (isMain) SourceApi.loggedIn else PluginStore.accounts.value[src.id] != null)
    val sameSrc = srcLoggedIn && src.has("editPlaylist")
    val mine = if (!sameSrc) emptyList() else {
        (if (isMain) Store.playlists.value else PluginStore.playlists.value[src.id].orEmpty()).filter { it.mine }
    }

    fun addOnline(pl: Playlist) = Store.run {
        try {
            SourceApi.playlistTracks(pl.id, "add", tracks.map { it.id })
            nav.toast = "已加入「${if (pl.liked) "我喜欢" else pl.name}」"
            if (isMain) Store.refreshPlaylists(pl.id) else PluginStore.refresh()
        } catch (e: Exception) {
            nav.toast = "添加失败：${e.message}"
        }
    }

    fun addLocal(id: String, name: String) {
        val added = LocalLib.add(id, tracks)
        nav.toast = if (added > 0) "已加入「$name」（$added 首）" else "「$name」里已有这些歌"
    }

    nav.sheet = SheetSpec(
        "收藏到歌单",
        "${tracks.size} 首",
        buildList {
            add(
                SheetItem("＋ 新建本地歌单") {
                    nav.input = InputSpec("新建本地歌单", "歌单名称") { name ->
                        addLocal(LocalLib.create(name).id, name)
                    }
                },
            )
            LocalLib.lists.value.forEach { l ->
                add(SheetItem("本地 · " + l.name) { addLocal(l.id, l.name) })
            }
            mine.forEach { pl ->
                add(SheetItem(if (pl.liked) "我喜欢" else pl.name) { addOnline(pl) })
            }
        },
    )
}

internal fun playlistPinTop(nav: Nav, p: Page.Detail, track: Track, current: List<Track>) {
    if (p.kind == "lpl" || p.kind == "llike") LocalLib.pinTop(p.id, track.id)
    else PlaylistOrder.pinTop(p.id, track.id, current)
    nav.toast = "已置顶"
}

internal fun playlistReorder(p: Page.Detail, ordered: List<Track>) {
    val ids = ordered.map { it.id }
    if (p.kind == "lpl" || p.kind == "llike") LocalLib.reorder(p.id, ids)
    else PlaylistOrder.saveOrder(p.id, ids)
}

internal fun playlistRemoveMany(nav: Nav, p: Page.Detail, targets: List<Track>) {
    if (targets.isEmpty()) return
    val ids = targets.map { it.id }
    if (p.kind == "lpl" || p.kind == "llike") {
        LocalLib.removeMany(p.id, ids.toSet())
        nav.toast = "已从歌单删除"
        return
    }
    Store.run {
        try {
            SourceApi.playlistTracks(p.id, "del", ids)
            nav.toast = "已从歌单删除"
            Store.refreshPlaylists(p.id)
        } catch (e: Exception) {
            nav.toast = "删除失败：${e.message}"
        }
    }
}
