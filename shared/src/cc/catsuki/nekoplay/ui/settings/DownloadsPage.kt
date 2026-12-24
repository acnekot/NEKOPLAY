package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ActionRow
import cc.catsuki.nekoplay.AudioQuality
import cc.catsuki.nekoplay.Ctl
import cc.catsuki.nekoplay.DlPref
import cc.catsuki.nekoplay.Downloads
import cc.catsuki.nekoplay.EmptyNote
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.IconHit
import cc.catsuki.nekoplay.InputSpec
import cc.catsuki.nekoplay.LinkBtn
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.NIcon
import cc.catsuki.nekoplay.NIcons
import cc.catsuki.nekoplay.Nav
import cc.catsuki.nekoplay.Now
import cc.catsuki.nekoplay.OutlineBtn
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.PrimaryBar
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SheetItem
import cc.catsuki.nekoplay.SheetSpec
import cc.catsuki.nekoplay.SourceApi
import cc.catsuki.nekoplay.Sz
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.Track
import cc.catsuki.nekoplay.TrackRow
import cc.catsuki.nekoplay.Undo
import cc.catsuki.nekoplay.bottomLine
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.press
import cc.catsuki.nekoplay.rememberFileQuality
import cc.catsuki.nekoplay.tr
import cc.catsuki.nekoplay.trKnown
import cc.catsuki.nekoplay.trackActions
import cc.catsuki.nekoplay.two

/** 下载前选音质：选过的会记住，下次默认勾上 */
fun downloadSheet(nav: Nav, list: List<Track>) {
    val todo = list.filter { !Downloads.has(it.id) && it.id !in Downloads.active.value }
    if (todo.isEmpty()) { nav.toast = "都已经下载过了"; return }
    val cur = Downloads.lastQuality
    nav.sheet = SheetSpec(if (todo.size == 1) "下载「${todo[0].title}」" else "下载 ${todo.size} 首", "选择音质；拿不到时自动降一档",
        listOf(SheetItem((if (cur < 0) "✓  " else "    ") + "跟随播放音质（${AudioQuality.name(Engine.quality)}）") {
            Downloads.lastQuality = -1; Downloads.downloadAll(todo, Engine.quality); nav.toast = "已加入下载：${todo.size} 首"
        }) + SourceApi.LEVEL_LABELS.indices.reversed().map { q ->
            SheetItem((if (cur == q) "✓  " else "    ") + SourceApi.LEVEL_LABELS[q]) { Downloads.lastQuality = q; Downloads.downloadAll(todo, q); nav.toast = "已加入下载：${todo.size} 首" }
        })
}

/** 本地下载：并进「本地音乐」页的「下载」一栏（设置、存储管理、侧边栏的入口都落到这里） */
@Composable fun DownloadsPage() = LocalMusicPage(LocalSeg.DL)

/** 「下载」一栏的头：下载位置（可点改）、播放 / 随机 */
@Composable internal fun DownloadsHead(items: List<cc.catsuki.nekoplay.DlItem>, empty: Boolean) {
    val nav = LocalNav.current
    val p = c
    val list = items.map { it.track }
    val total = items.sumOf { it.bytes }
    Column {
        T("${trKnown("${two(items.size)} 首")} · ${(total / 1048576.0 + 0.5).toLong()} MB", 12, p.s, mono = true, ls = .04f)
        T(Downloads.dir.absolutePath + "  ✎", 12, p.s, lines = 2, modifier = Modifier.press { dirSheet(nav) })
        Spacer(Modifier.height(14.dp))
        if (list.isNotEmpty()) ActionRow {
            PrimaryBar("播放", NIcons.play, Modifier.weight(1f)) { Ctl.playList(list, 0) }
            Spacer(Modifier.width(10.dp)); OutlineBtn("随机播放") { Ctl.playList(list, 0, shuffle = true) }
        }
        Spacer(Modifier.height(12.dp)); Rule()
        if (empty) EmptyNote("NO DOWNLOADS", "长按歌曲选「下载」，或在歌单页点下载按钮", Modifier.padding(vertical = 28.dp))
    }
}

/** 「下载」一栏的列表：正在下、失败、下好的歌 */
internal fun LazyListScope.downloadItems(
    nav: Nav, items: List<cc.catsuki.nekoplay.DlItem>, act: Map<String, Float>, jobs: List<Pair<Track, Int>>,
    failed: Map<String, Triple<Track, Int, String>>, curId: String?,
) {
    val list = items.map { it.track }
    if (jobs.isNotEmpty()) {
        item {
            val p = c
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Tag("DOWNLOADING · ${jobs.size}") }
                LinkBtn("全部取消", 13, p.bad) {
                    Downloads.cancelAll()
                    Undo.offer("已取消全部下载") { jobs.forEach { (t, q) -> Downloads.download(t, q) } }
                }
            }
        }
        items(jobs.size, key = { "j" + jobs[it].first.id }) { i ->
            val p = c
            val (t, q) = jobs[i]; val pr = act[t.id] ?: -1f
            Column(Modifier.fillMaxWidth().bottomLine().padding(vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { T(t.title, 15, w = 600); T("${t.artist} · ${AudioQuality.name(q)}", 12, p.s) }
                    T(if (pr < 0) "等待中" else "${(pr * 100f + 0.5f).toInt()}%", 12, if (pr < 0) p.s else p.p, 700, mono = true)
                    IconHit(NIcons.close, Sz.ICON_ROW, p.s) { Downloads.cancel(t.id) }
                }
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(p.l2)) {
                    Box(Modifier.fillMaxWidth(pr.coerceIn(0f, 1f)).fillMaxHeight().background(p.p))
                }
            }
        }
    }
    if (failed.isNotEmpty()) {
        item {
            val p = c
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Tag("FAILED · ${failed.size}") }
                LinkBtn("全部重试", 13) { Downloads.retryAll() }; Spacer(Modifier.width(6.dp)); LinkBtn("清除", 13) { Downloads.clearFailed() }
            }
        }
        val fl = failed.values.toList()
        items(fl.size, key = { "f" + fl[it].first.id }) { i ->
            val p = c
            val (t, _, why) = fl[i]
            Row(Modifier.fillMaxWidth().bottomLine().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { T(t.title, 15, w = 600); T(why, 12, p.bad, lines = 2) }
                LinkBtn("重试", 13) { Downloads.retry(t.id) }
            }
        }
    }
    if (items.isNotEmpty() && (jobs.isNotEmpty() || failed.isNotEmpty())) item { Box(Modifier.padding(top = 16.dp, bottom = 4.dp)) { Tag("DOWNLOADED · ${items.size}") } }
    itemsIndexed(list, key = { _, t -> "dl" + t.id }) { i, t ->
        TrackRow(t, curId == t.id, rememberFileQuality(items[i].path, t.durationMs), onLong = { trackActions(nav, t) }) { Ctl.playList(list, i) }
    }
}

/** 选择下载位置 */
fun dirSheet(nav: Nav) {
    val def = Plat.impl.downloadDir().absolutePath
    fun mark(path: String) = if ((DlPref.custom.ifBlank { def }) == path) "✓  " else "    "
    fun pick(path: String) {
        val f = java.io.File(path)
        if ((f.isDirectory || f.mkdirs()) && f.canWrite()) { DlPref.set(if (path == def) "" else path); nav.toast = "下载位置：$path" }
        else nav.toast = "这个文件夹写不进去，换一个吧"
    }
    nav.sheet = SheetSpec("下载位置", null, buildList {
        add(SheetItem(mark(def) + "默认 · $def") { DlPref.set(""); nav.toast = "已恢复默认下载位置" })
        Plat.impl.dirPresets().filter { it.second != def }.forEach { (n, path) -> add(SheetItem(mark(path) + "$n · $path") { pick(path) }) }
        if (Plat.isDesktop) add(SheetItem("选择文件夹…") {
            Plat.impl.pickFolder(DlPref.custom.ifBlank { def }) { it?.let { p -> pick(p) } }
        })
        add(SheetItem("输入路径…") { nav.input = InputSpec("下载位置", "完整的文件夹路径") { s -> if (s.isNotBlank()) pick(s.trim()) } })
    })
}
