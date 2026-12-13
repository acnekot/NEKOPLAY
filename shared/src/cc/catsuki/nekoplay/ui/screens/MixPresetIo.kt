package cc.catsuki.nekoplay.ui.screens

import cc.catsuki.nekoplay.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import cc.catsuki.nekoplay.mix.MixSet

/** 混音预设的导出 / 导入入口：文件（有的平台没有）和剪贴板两条路 */
class MixPresetIo internal constructor(
    private val nav: Nav,
    private val save: ((String, ByteArray) -> Unit)?,
    private val pick: (() -> Unit)?,
    private val copy: (String) -> Unit,
    private val paste: () -> String?,
) {
    fun sheet(q: List<Track>) {
        val items = buildList {
            if (q.isNotEmpty()) {
                save?.let { s -> add(SheetItem("导出到文件", icon = NIcons.download) { s(fileName(), text(q).encodeToByteArray()) }) }
                add(SheetItem("复制到剪贴板") { copy(text(q)); nav.toast = tr("已复制混音预设，发给别人后对方可以从剪贴板导入") })
            }
            pick?.let { p -> add(SheetItem("从文件导入") { p() }) }
            add(SheetItem("从剪贴板导入") { paste()?.let { open(it) } ?: run { nav.toast = tr("剪贴板是空的") } })
        }
        nav.sheet = SheetSpec("混音预设", "把整个歌单和每段过渡存成一个文件，换台设备也能导入", items)
    }

    private fun text(q: List<Track>): String = MixSet.export(name(q), q).toString(2)
    private fun name(q: List<Track>) = q.first().title + if (q.size > 1) " → " + q.last().title else ""
    private fun fileName() = "nekoplay-mix-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm").format(java.util.Date()) + ".json"

    /** 读到预设后先问：换掉播放列表，还是只要里面的过渡 */
    fun open(text: String) {
        val p = runCatching { MixSet.parse(text) }.getOrElse { nav.toast = tr(it.message ?: "不是有效的混音预设"); return }
        val sub = (p.name.ifBlank { tr("混音预设") }) + " · " + tr("%d 首").replace("%d", p.tracks.size.toString())
        nav.sheet = SheetSpec("导入混音预设", sub, listOf(
            SheetItem("换成这套歌单", icon = NIcons.play) { MixSet.load(p); nav.toast = tr("已换成预设里的歌单，过渡也都设好了") },
            SheetItem("只导入过渡设置") { MixSet.applyLinks(p); nav.toast = tr("已导入过渡设置：同样两首歌相邻时就用它") },
        ))
    }
}

@Composable fun rememberPresetIo(nav: Nav): MixPresetIo {
    @Suppress("DEPRECATION") val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var io: MixPresetIo? = null
    val saver = Plat.impl.fileSaver { where -> if (where != null) nav.toast = tr("已导出：") + where }
    val picker = Plat.impl.filePicker { bytes -> io?.open(bytes.decodeToString()) }
    val made = MixPresetIo(nav, saver, picker, { clip.setText(AnnotatedString(it)) }, { clip.getText()?.text })
    io = made
    return made
}
