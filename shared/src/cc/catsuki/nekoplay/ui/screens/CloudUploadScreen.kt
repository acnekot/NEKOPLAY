package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 登录了几个能上传的账号时先问传到哪个；只有一个就直接传 */
internal fun pickCloud(nav: Nav, then: (pid: String) -> Unit) {
    val to = CloudUpload.targets()
    when (to.size) {
        0 -> Unit
        1 -> then(to[0].id)
        else -> nav.sheet = SheetSpec("上传到哪个云盘", null, to.map { s -> SheetItem(s.name) { then(s.id) } })
    }
}

/** 云盘 → 上传：本机扫描到的歌，一首一个按钮，点了才传 */
@Composable fun CloudUploadPage() {
    val nav = LocalNav.current
    val p = c
    val songs by LocalMusic.list.collectAsState()
    val ups by CloudUpload.items.collectAsState()
    val list = remember(songs) { songs.filter { CloudUpload.fileOf(it) != null } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding(bottom = 36.dp)) {
        item {
            Column {
                Tag("UPLOAD"); Spacer(Modifier.height(10.dp))
                T(tr("上传到云盘"), 24, w = 800)
                Spacer(Modifier.height(4.dp))
                T(trKnown("${two(list.size)} 首"), 12, p.s, mono = true, ls = .04f)
                Spacer(Modifier.height(14.dp)); Rule()
                if (list.isEmpty()) {
                    StatusText("NO TRACKS", Modifier.padding(vertical = 20.dp))
                    SmallBtn("扫描本机的歌") { nav.push(Page.Local) }
                }
            }
        }
        itemsIndexed(list, key = { _, t -> t.id }) { _, t ->
            val up = ups[t.id]
            fun start() = pickCloud(nav) { CloudUpload.add(it, t) }
            val state = when (up?.state) {
                null -> null
                CloudUpload.State.WAITING -> "等待上传"
                CloudUpload.State.UPLOADING -> "正在上传"
                CloudUpload.State.DONE -> "已上传"
                CloudUpload.State.EXISTED -> "云端已有这个文件，已加进云盘"
                CloudUpload.State.FAILED -> tr("上传失败") + if (up.error.isEmpty()) "" else "：${up.error}"
            }
            TrackRow(t, false, label = state, onLong = { trackActions(nav, t) }, tapToggles = false, tail = {
                Spacer(Modifier.width(10.dp))
                when (up?.state) {
                    null -> SmallBtn("上传") { start() }
                    CloudUpload.State.WAITING, CloudUpload.State.UPLOADING -> SmallBtn("取消") { CloudUpload.cancel(t.id) }
                    CloudUpload.State.FAILED -> SmallBtn("重试") { start() }
                    else -> NIcon(NIcons.check, 18.dp, p.p)
                }
            }) { Ctl.playList(list, list.indexOf(t)) }
        }
    }
}
