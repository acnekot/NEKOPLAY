package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ActionRow
import cc.catsuki.nekoplay.ChipRow
import cc.catsuki.nekoplay.Ctl
import cc.catsuki.nekoplay.Downloads
import cc.catsuki.nekoplay.EmptyNote
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Features
import cc.catsuki.nekoplay.LOCATE_CLEARANCE
import cc.catsuki.nekoplay.LocalMusic
import cc.catsuki.nekoplay.LocalMusicCover
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.LocateTail
import cc.catsuki.nekoplay.NIcons
import cc.catsuki.nekoplay.Now
import cc.catsuki.nekoplay.OutlineBtn
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.PrimaryBar
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.StatusText
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.Track
import cc.catsuki.nekoplay.TrackRow
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.logFailure
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.rememberFileQuality
import cc.catsuki.nekoplay.tr
import cc.catsuki.nekoplay.trKnown
import cc.catsuki.nekoplay.trackActions
import cc.catsuki.nekoplay.two
import kotlinx.coroutines.launch

/** 本地音乐页的三栏：全部 / 下载 / 本机扫描 */
object LocalSeg { const val ALL = 0; const val DL = 1; const val SCAN = 2 }

/**
 * 下载的歌和本机扫到的歌合在一起：同一个文件（下载目录也在媒体库里时）只算一次，下载的排前面。
 * 曲库入口的数量和「全部」一栏都用它。
 */
fun localAll(dls: List<cc.catsuki.nekoplay.DlItem>, scanned: List<Track>): List<Track> {
    val dlUris = dls.mapTo(HashSet()) { java.io.File(it.path).toURI().toString() }
    return dls.map { it.track } + scanned.filter { it.src !in dlUris }
}

/** 本地音乐：下载的歌和本机扫到的歌合成一页，上面分「全部 / 下载 / 本机」三栏；只开了其中一项功能时不显示分栏 */
@Composable fun LocalMusicPage(initial: Int = LocalSeg.ALL) {
    val nav = LocalNav.current
    val p = c
    val dlOn = Features.on("dl")
    val scanOn = Features.on("local")
    val segs = buildList { if (dlOn && scanOn) add(LocalSeg.ALL); if (dlOn) add(LocalSeg.DL); if (scanOn) add(LocalSeg.SCAN) }
    var seg by rememberSaveable { mutableIntStateOf(initial) }
    if (seg !in segs && segs.isNotEmpty()) seg = segs.first()
    val scanned by LocalMusic.list.collectAsState()
    val items by Downloads.items.collectAsState()
    val act by Downloads.active.collectAsState()
    val jobs by Downloads.jobs.collectAsState()
    val failed by Downloads.failed.collectAsState()
    val st by Now.state.collectAsState()
    val scope = rememberCoroutineScope()
    val (granted, ask) = Plat.impl.audioPermission()
    // 音乐目录不在（没建过、硬盘拔了）时扫描会抛异常：打开页面时的自动扫描不弹提示，页里照常显示没有歌，点「重新扫描」才说原因
    LaunchedEffect(granted) { if (scanOn && granted && scanned.isEmpty() && !LocalMusic.scanning) runCatching { LocalMusic.scan() }.logFailure("LocalMusic.scan") }
    val all = remember(items, scanned) { localAll(if (dlOn) items else emptyList(), if (scanOn) scanned else emptyList()) }
    val dlCount = if (dlOn) items.size else 0
    val scanCount = if (scanOn) all.size - dlCount else 0
    val ls = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding(bottom = LOCATE_CLEARANCE)) {
        item {
            Column {
                // 和歌单详情页一样的头部：左边封面块，右边标题、曲目数、来源
                Tag("LOCAL"); Spacer(Modifier.height(12.dp))
                Row(Modifier.height(112.dp)) {
                    LocalMusicCover(112.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        T(tr("本地音乐"), 24, w = 800, lines = 2, lh = 1.25f)
                        Spacer(Modifier.height(4.dp))
                        val split = if (dlOn && scanOn) " · " + tr("下载") + " " + two(dlCount) + " · " + tr("本机") + " " + two(scanCount) else ""
                        T(trKnown("${two(all.size)} 首") + split, 12, p.s, mono = true, ls = .04f)
                        Spacer(Modifier.weight(1f))
                        T(tr("本机"), 13, p.s)
                    }
                }
                if (segs.size > 1) {
                    Spacer(Modifier.height(14.dp))
                    ChipRow(segs.map { when (it) { LocalSeg.DL -> tr("下载"); LocalSeg.SCAN -> tr("本机"); else -> tr("全部") } }, segs.indexOf(seg)) { seg = segs[it] }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
        when (seg) {
            LocalSeg.DL -> {
                item { DownloadsHead(items, items.isEmpty() && jobs.isEmpty() && failed.isEmpty()) }
                downloadItems(nav, items, act, jobs, failed, st.current?.id)
            }
            LocalSeg.SCAN -> {
                item {
                    Column {
                        if (Plat.isDesktop) {
                            T(LocalMusic.folder.ifBlank { tr("音乐文件夹") }, 13, p.s, lines = 2)
                            fun choose(path: String) {
                                if (LocalMusic.scanning) return
                                scope.launch {
                                    runCatching { LocalMusic.changeFolder(path) }.onFailure { nav.toast = "扫描失败：${it.message}" }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlineBtn("选择目录") {
                                    Plat.impl.pickFolder(LocalMusic.folder.ifBlank { null }) { it?.let(::choose) }
                                }
                                if (LocalMusic.folder.isNotBlank()) OutlineBtn("恢复默认") { choose("") }
                            }
                        } else if (LocalRowSubs.current) T(tr("读取手机媒体库里的歌，同名 .lrc 会当作歌词"), 13, p.s, lines = 2)
                        Spacer(Modifier.height(14.dp))
                        ActionRow {
                            if (!granted) PrimaryBar("允许读取音乐", NIcons.check, Modifier.weight(1f)) { ask() }
                            else {
                                if (scanned.isNotEmpty()) { PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { Ctl.playList(scanned, 0) }; Spacer(Modifier.width(10.dp)) }
                                OutlineBtn(if (LocalMusic.scanning) "扫描中…" else "重新扫描") { if (!LocalMusic.scanning) scope.launch { runCatching { LocalMusic.scan() }.onFailure {
                                    nav.toast = "扫描失败：${it.message}" }.onSuccess { nav.toast = "找到 ${LocalMusic.list.value.size} 首" } } }
                            }
                        }
                        Spacer(Modifier.height(12.dp)); Rule()
                        if (granted && scanned.isEmpty() && !LocalMusic.scanning) StatusText("NO TRACKS", Modifier.padding(vertical = 28.dp))
                    }
                }
                itemsIndexed(scanned, key = { _, t -> t.id }) { i, t ->
                    TrackRow(t, st.current?.id == t.id, rememberFileQuality(t.src, t.durationMs), onLong = { trackActions(nav, t) }) { Ctl.playList(scanned, i) }
                }
            }
            else -> {
                item {
                    Column {
                        if (all.isNotEmpty()) ActionRow {
                            PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { Ctl.playList(all, 0) }
                            Spacer(Modifier.width(10.dp)); OutlineBtn("随机播放") { Ctl.playList(all, 0, shuffle = true) }
                        }
                        Spacer(Modifier.height(12.dp)); Rule()
                        if (all.isEmpty()) EmptyNote("NO TRACKS", "下载歌曲，或到「本机」一栏扫描这台设备里的歌", Modifier.padding(vertical = 28.dp))
                    }
                }
                val dlPaths = items.associate { it.track.id to it.path }
                itemsIndexed(all, key = { _, t -> "a" + t.id }) { i, t ->
                    val path = dlPaths[t.id]
                    TrackRow(t, st.current?.id == t.id, rememberFileQuality(path ?: t.src, t.durationMs), onLong = { trackActions(nav, t) }) { Ctl.playList(all, i) }
                }
            }
        }
    }
    // 三栏的歌都排在各自列表的最后
    val shown = when (seg) { LocalSeg.DL -> items.map { it.track }; LocalSeg.SCAN -> scanned; else -> all }
    LocateTail(ls, shown.size, shown.indexOfFirst { it.id == st.current?.id })
    }
}
