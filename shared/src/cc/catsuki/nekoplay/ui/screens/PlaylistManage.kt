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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import kotlinx.coroutines.delay

/**
 * 歌单多选区间连选（桌面端 Shift + 点击）：
 * 未按 Shift 或没有锚点时切换单项并更新锚点；按住 Shift 时把锚点到当前行之间的曲目一并选中，保留原锚点以便继续延伸。
 */
internal fun applyRangeSelection(
    tracks: List<Track>,
    current: Set<String>,
    anchorIndex: Int?,
    clickedIndex: Int,
    shift: Boolean,
): Pair<Set<String>, Int> {
    if (clickedIndex !in tracks.indices) return current to (anchorIndex ?: -1)
    if (!shift || anchorIndex == null || anchorIndex !in tracks.indices) {
        val id = tracks[clickedIndex].id
        val next = if (id in current) current - id else current + id
        return next to clickedIndex
    }
    val from = minOf(anchorIndex, clickedIndex)
    val to = maxOf(anchorIndex, clickedIndex)
    val next = current.toMutableSet()
    for (i in from..to) next += tracks[i].id
    return next to anchorIndex
}

/**
 * 歌单管理 / 排列模式（入口在曲目长按菜单「排序与多选」或桌面端歌单详情操作栏）：
 * 顶部「已选择 N 项」+「全选」，每行左侧多选框 + 封面 + 歌名/歌手专辑 + 右侧三横线拖拽换位（拖动时整行连封面一起走），
 * 底部「下一首播放 / 添加到歌单 / 下载 / 删除」批量操作栏。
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
    var lastPicked by remember { mutableStateOf(initialSelected?.let { id -> tracks.indexOfFirst { it.id == id }.takeIf { it >= 0 } }) }
    var shiftHeld by remember { mutableStateOf(false) }
    var dragTrack by remember { mutableStateOf<Track?>(null) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var floatingTopY by remember { mutableFloatStateOf(0f) }
    var pointerY by remember { mutableFloatStateOf(Float.NaN) }

    LaunchedEffect(tracks) {
        if (dragTrack == null) {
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
    val hysteresisPx = with(LocalDensity.current) { 6.dp.toPx() }
    val haptic = LocalHapticFeedback.current
    val curOnReorder by rememberUpdatedState(onReorder)
    val allSelected = working.isNotEmpty() && selected.size == working.size
    val picked = remember(working, selected) { working.filter { it.id in selected } }

    // 按悬浮行中心位置决定是否与相邻行换位（带 6dp 滞回死区，防止手指压在行边界时来回抖动）
    fun syncSwapWithFloating() {
        val idx = dragIndex
        val list = working
        if (idx !in list.indices) return
        val info = listState.layoutInfo
        val centerY = floatingTopY + rowPx * 0.5f - info.beforeContentPadding
        val hit = info.visibleItemsInfo.firstOrNull {
            centerY >= it.offset && centerY <= it.offset + it.size
        } ?: return
        val target = hit.index
        if (target == idx || target !in list.indices) return
        val crossed = if (target > idx) {
            centerY > hit.offset + hysteresisPx
        } else {
            centerY < hit.offset + hit.size - hysteresisPx
        }
        if (!crossed) return
        val firstIdx = listState.firstVisibleItemIndex
        val firstOff = listState.firstVisibleItemScrollOffset
        working = PlaylistOrder.move(list, idx, target)
        dragIndex = target
        if (idx == firstIdx || target == firstIdx) {
            listState.requestScrollToItem(firstIdx, firstOff)
        }
    }

    // 拖近列表上下边缘时平滑自动滚动，悬浮行紧贴手指不动，仅底层列表滚动并触发换位
    LaunchedEffect(dragTrack?.id) {
        if (dragTrack == null) return@LaunchedEffect
        val edgePx = rowPx * 1.1f
        while (dragTrack != null) {
            val y = pointerY
            val vpH = listState.layoutInfo.viewportSize.height.toFloat()
            if (!y.isNaN() && vpH > 0f) {
                val speed = when {
                    y < edgePx -> -((edgePx - y) / edgePx).coerceIn(0f, 1f) * 14f
                    y > vpH - edgePx -> ((y - (vpH - edgePx)) / edgePx).coerceIn(0f, 1f) * 14f
                    else -> 0f
                }
                if (speed != 0f && listState.scrollBy(speed) != 0f) {
                    syncSwapWithFloating()
                }
            }
            delay(16L)
        }
    }

    PageLayer(ownBar = true, onBack = onClose)
    Column(Modifier.fillMaxSize().background(p.page)) {
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).press(.92f, onClick = onClose),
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

        // 外层悬浮副本 + Initial 拦截右侧手柄区：彻底隔离 LazyColumn 重排与按压缩放，零抽搐
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    if (!Plat.isDesktop) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            shiftHeld = awaitPointerEvent(PointerEventPass.Initial).keyboardModifiers.isShiftPressed
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (down.position.x < size.width - handleWidthPx) return@awaitEachGesture
                        val info = listState.layoutInfo
                        val relY = down.position.y - info.beforeContentPadding
                        val hit = info.visibleItemsInfo.firstOrNull {
                            relY >= it.offset && relY <= it.offset + it.size
                        } ?: return@awaitEachGesture
                        val hitTrack = working.getOrNull(hit.index) ?: return@awaitEachGesture
                        down.consume()
                        dragTrack = hitTrack
                        dragIndex = hit.index
                        floatingTopY = (hit.offset + info.beforeContentPadding).toFloat()
                        pointerY = down.position.y
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        try {
                            verticalDrag(down.id) { change ->
                                val dy = change.positionChange().y
                                change.consume()
                                pointerY = change.position.y
                                val maxY = (size.height - hit.size).coerceAtLeast(0).toFloat()
                                floatingTopY = (floatingTopY + dy).coerceIn(0f, maxY)
                                syncSwapWithFloating()
                            }
                        } finally {
                            val finalList = working
                            dragTrack = null
                            dragIndex = -1
                            pointerY = Float.NaN
                            curOnReorder(finalList)
                        }
                    }
                },
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                userScrollEnabled = dragTrack == null,
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                itemsIndexed(working, key = { _, t -> t.id }) { idx, t ->
                    val isChecked = t.id in selected
                    val isDragging = dragTrack?.id == t.id
                    ManageTrackRow(
                        track = t,
                        checked = isChecked,
                        highlighted = false,
                        modifier = Modifier
                            .animateItem()
                            .alpha(if (isDragging) 0f else 1f)
                            .press(.99f) {
                                if (dragTrack == null) {
                                    val (nextSel, nextAnchor) = applyRangeSelection(working, selected, lastPicked, idx, Plat.isDesktop && shiftHeld)
                                    selected = nextSel
                                    lastPicked = nextAnchor
                                }
                            },
                    )
                }
            }
            val active = dragTrack
            if (active != null) {
                ManageTrackRow(
                    track = active,
                    checked = active.id in selected,
                    highlighted = true,
                    modifier = Modifier
                        .zIndex(2f)
                        .graphicsLayer {
                            translationY = floatingTopY
                            scaleX = 1.02f
                            scaleY = 1.02f
                        },
                )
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
            ManageBarBtn("添加到歌单", NIcons.plus, active, Modifier.weight(1f)) {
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
private fun ManageTrackRow(
    track: Track,
    checked: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = c
    val sub = if (track.album.isNotEmpty()) "${track.artist} - ${track.album}" else track.artist
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(if (highlighted) p.sheet else Color.Transparent)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckBoxMark(checked)
        Spacer(Modifier.width(12.dp))
        Cover(track.cover, 44.dp, track.title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            T(track.title, 15, w = 600, lines = 1)
            Spacer(Modifier.height(2.dp))
            T(sub, 12, p.s, lines = 1)
        }
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            NIcon(NIcons.queue, 18.dp, if (highlighted) p.p else p.s)
        }
    }
}

@Composable
private fun CheckBoxMark(checked: Boolean) {
    val p = c
    val shape = themeShape(4.dp)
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
