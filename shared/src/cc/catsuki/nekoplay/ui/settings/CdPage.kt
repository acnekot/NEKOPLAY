package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ActionRow
import cc.catsuki.nekoplay.AudioQuality
import cc.catsuki.nekoplay.CdLib
import cc.catsuki.nekoplay.ChipRow
import cc.catsuki.nekoplay.Cover
import cc.catsuki.nekoplay.Ctl
import cc.catsuki.nekoplay.EmptyNote
import cc.catsuki.nekoplay.IconCover
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.NIcons
import cc.catsuki.nekoplay.Now
import cc.catsuki.nekoplay.OutlineBtn
import cc.catsuki.nekoplay.PrimaryBar
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.TrackRow
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.tr
import cc.catsuki.nekoplay.trKnown
import cc.catsuki.nekoplay.trackActions
import cc.catsuki.nekoplay.two

/** 曲库 / 侧栏入口的副标题：光驱里放了盘就显示专辑名 */
fun cdMeta(): String {
    val d = CdLib.discs.value.values.firstOrNull() ?: return tr("光驱里没有音乐 CD")
    return if (d.album != null) d.title else trKnown("${two(d.tracks.size)} 首")
}

private fun mmss(ms: Long): String { val s = ms / 1000; return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

/** CD 播放：和本地音乐一样的页头（封面、专辑名、曲目数），下面是整张盘的音轨；有几个光驱时上面分栏 */
@Composable fun CdPage() {
    val nav = LocalNav.current
    val p = c
    val drives by CdLib.drives.collectAsState()
    val discs by CdLib.discs.collectAsState()
    val st by Now.state.collectAsState()
    LaunchedEffect(Unit) { CdLib.refresh() }
    var sel by rememberSaveable { mutableStateOf("") }
    val drive = sel.takeIf { it in drives } ?: drives.firstOrNull { it in discs } ?: drives.firstOrNull()
    val disc = drive?.let { discs[it] }
    val lossless = AudioQuality.name(AudioQuality.LOSSLESS)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("CD"); Spacer(Modifier.height(12.dp))
                Row(Modifier.height(112.dp)) {
                    if (disc?.cover != null) Cover(disc.cover, 112.dp, disc.title) else IconCover(NIcons.disc, 112.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        T(disc?.title ?: tr("CD 播放"), 24, w = 800, lines = 2, lh = 1.25f)
                        Spacer(Modifier.height(4.dp))
                        if (disc != null) {
                            val total = disc.tracks.sumOf { it.durationMs }
                            val year = disc.album?.year?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            T(trKnown("${two(disc.tracks.size)} 首") + " · " + mmss(total) + year, 12, p.s, mono = true, ls = .04f)
                        }
                        Spacer(Modifier.weight(1f))
                        val line = when {
                            disc == null -> drive?.let { CdLib.label(it) }.orEmpty()
                            disc.artist.isNotBlank() -> disc.artist
                            disc.looking -> tr("正在查专辑信息…")
                            disc.album == null -> tr("没查到专辑信息")
                            else -> ""
                        }
                        T(line, 13, p.s, lines = 1)
                    }
                }
                if (drives.size > 1) {
                    Spacer(Modifier.height(14.dp))
                    ChipRow(drives.map { CdLib.label(it) }, drives.indexOf(drive).coerceAtLeast(0)) { sel = drives[it] }
                }
                Spacer(Modifier.height(14.dp))
                ActionRow {
                    if (disc != null && disc.tracks.isNotEmpty()) {
                        PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { Ctl.playList(disc.tracks, 0) }
                        Spacer(Modifier.width(10.dp)); OutlineBtn("随机播放") { Ctl.playList(disc.tracks, 0, shuffle = true) }
                        Spacer(Modifier.width(10.dp)); OutlineBtn("重新查询") { CdLib.relookup(disc.drive) }
                    }
                    if (drive != null && CdLib.canEject) {
                        if (disc != null) Spacer(Modifier.width(10.dp))
                        OutlineBtn("弹出") { if (!CdLib.eject(drive)) nav.toast = tr("弹不出来，试试按光驱上的按钮") }
                    }
                }
                Spacer(Modifier.height(12.dp)); Rule()
                if (drives.isEmpty()) EmptyNote("NO DRIVE", "接上光驱后会自动显示", Modifier.padding(vertical = 28.dp))
                else if (disc == null) EmptyNote("NO DISC", "放进音乐 CD 后会自动显示", Modifier.padding(vertical = 28.dp))
            }
        }
        if (disc != null) itemsIndexed(disc.tracks, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, st.current?.id == t.id, lossless, num = i + 1, onLong = { trackActions(nav, t) }) { Ctl.playList(disc.tracks, i) }
        }
    }
}
