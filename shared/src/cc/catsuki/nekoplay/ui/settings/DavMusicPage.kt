package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.catsuki.nekoplay.ActionRow
import cc.catsuki.nekoplay.Ctl
import cc.catsuki.nekoplay.DavMusic
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.IconCover
import cc.catsuki.nekoplay.LOCATE_CLEARANCE
import cc.catsuki.nekoplay.LinkBtn
import cc.catsuki.nekoplay.ListRow
import cc.catsuki.nekoplay.LoadFail
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.LocateTail
import cc.catsuki.nekoplay.Mono
import cc.catsuki.nekoplay.NIcons
import cc.catsuki.nekoplay.Now
import cc.catsuki.nekoplay.PageLayer
import cc.catsuki.nekoplay.PrimaryBar
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.StatusText
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.TrackRow
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.fieldBox
import cc.catsuki.nekoplay.nbf
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.rememberFileQuality
import cc.catsuki.nekoplay.tr
import cc.catsuki.nekoplay.trackActions

/** 曲库 → WebDAV 音乐：没配置时先填地址；配好后逐级浏览文件夹 */
@Composable fun DavMusicPage() {
    val nav = LocalNav.current
    val p = c
    val st by Now.state.collectAsState()
    var editing by remember { mutableStateOf(!DavMusic.ready) }
    // 一路点进来的文件夹，最后一个是当前的。按点进来的次序往回退，不靠截地址：
    // 服务器给的路径和设置里填的写法（编码、大小写）不一定一样，截出来的可能永远对不上起始文件夹
    val dirs = remember { mutableStateListOf(DavMusic.root) }
    val path = dirs.last()
    fun up() { if (dirs.size > 1) dirs.removeAt(dirs.lastIndex) }
    PageLayer(dirs.size > 1) { up() }
    // 改地址时按返回回到文件夹；第一次用还没有地址，没有文件夹可回，照常离开
    PageLayer(editing && DavMusic.ready) { editing = false }
    var list by remember { mutableStateOf<List<DavMusic.Entry>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(path, editing, tries) {
        if (editing) return@LaunchedEffect
        list = null; err = null
        try { list = DavMusic.list(path) } catch (e: Exception) { err = e.message; list = emptyList() }
    }
    val ls = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding(bottom = LOCATE_CLEARANCE)) {
        item {
            Column {
                Tag("WEBDAV"); Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    T(tr("WebDAV 音乐"), Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                    if (!editing) LinkBtn("设置", 14) { editing = true }
                }
                if (LocalRowSubs.current) T(tr("直接播放网盘里的歌，文件名「歌手 - 歌名」会自动拆开，同名 .lrc 当作歌词"), 13, p.s, lines = 2, lh = 1.4f)
                Spacer(Modifier.height(12.dp)); Rule()
            }
        }
        if (editing) item {
            var u by remember { mutableStateOf(DavMusic.url) }
            var n by remember { mutableStateOf(DavMusic.user) }
            var pw by remember { mutableStateOf(DavMusic.pass) }
            @Composable fun Field(label: String, v: String, hint: String, secret: Boolean = false, set: (String) -> Unit) {
                Spacer(Modifier.height(14.dp)); T(label, 13, p.s); Spacer(Modifier.height(6.dp))
                Box(Modifier.fieldBox(), contentAlignment = Alignment.CenterStart) {
                    if (v.isEmpty()) T(hint, 13, p.s, mono = true)
                    BasicTextField(v, set, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(color = p.k, fontSize = Fs.SUB.sp, fontFamily = Mono), cursorBrush = SolidColor(p.p),
                        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
                }
            }
            Column {
                Field("地址（音乐所在的文件夹）", u, "https://pan.example.com/dav/音乐") { u = it }
                Field("用户名", n, "可以留空") { n = it }
                Field("密码", pw, "可以留空", secret = true) { pw = it }
                Spacer(Modifier.height(16.dp))
                PrimaryBar("保存并打开", NIcons.check, Modifier.fillMaxWidth()) {
                    if (!u.trim().startsWith("http")) { nav.toast = "地址要以 http:// 或 https:// 开头"; return@PrimaryBar }
                    DavMusic.save(u, n, pw); dirs.clear(); dirs += DavMusic.root; editing = false
                }
            }
        }
        if (!editing) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(DavMusic.dec(path), 12, p.s, mono = true, lines = 2, modifier = Modifier.weight(1f))
                    if (dirs.size > 1) LinkBtn("上一级", 13) { up() }
                }
            }
            val l = list
            when {
                l == null -> item { StatusText("LOADING") }
                err != null -> item { LoadFail(err) { tries++ } }
                l.isEmpty() -> item { StatusText("EMPTY") }
                else -> {
                    val songs = l.filter { !it.dir }.map { DavMusic.trackOf(it) }
                    if (songs.isNotEmpty()) item {
                        ActionRow { PrimaryBar("播放这个文件夹", NIcons.play, Modifier.weight(1f)) { Ctl.playList(songs, 0) } }
                        Spacer(Modifier.height(8.dp))
                    }
                    items(l.filter { it.dir }, key = { "d" + it.path }) { e -> ListRow({ IconCover(NIcons.disc, 56.dp) }, e.name, "文件夹") { dirs += e.path } }
                    items(songs.indices.toList(), key = { songs[it].id }) { i ->
                        val t = songs[i]
                        TrackRow(t, st.current?.id == t.id, rememberFileQuality(t.src, t.durationMs), onLong = { trackActions(nav, t) }) { Ctl.playList(songs, i) }
                    }
                }
            }
        }
    }
    val songs = remember(list, editing) { if (editing) emptyList() else list.orEmpty().filter { !it.dir }.map { DavMusic.trackOf(it) } }
    LocateTail(ls, songs.size, songs.indexOfFirst { it.id == st.current?.id })
    }
}
