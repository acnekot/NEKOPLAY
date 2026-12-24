package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 编辑自己建的歌单：名称、封面、简介，从这里进「排序与删除歌曲」，最下面删除整个歌单（二次确认）。
 * 本机歌单直接改 [LocalLib]；账号里的歌单走音源插件的 updatePlaylist / playlistCover / reorderPlaylist / deletePlaylist，
 * 插件没实现的那一项就不显示。收藏的别人的歌单、「我喜欢」不给编辑入口（见 [PlaylistEdit.canEdit]）。
 */
object PlaylistEdit {
    /** 从曲库长按菜单点「编辑歌单」：先进详情页，详情页看到这个 id 就直接打开编辑 */
    var pending by mutableStateOf<String?>(null)

    /** 账号里自己建的歌单（主音源和其它已登录音源都算），「我喜欢」不算 */
    fun ownOnline(id: String): Playlist? =
        (Store.playlists.value + PluginStore.playlists.value.values.flatten()).firstOrNull { it.id == id && it.mine && !it.liked }

    private val ONLINE_CAPS = listOf("updatePlaylist", "playlistCover", "reorderPlaylist", "deletePlaylist", "editPlaylist")

    fun canEdit(kind: String, id: String): Boolean = when (kind) {
        "lpl" -> LocalLib.get(id) != null
        "pl" -> ownOnline(id) != null && Plugins.ofOrNull(id)?.let { s -> ONLINE_CAPS.any { s.has(it) } } == true
        else -> false
    }

    /** 把选的图片缩到长边 800，转成 jpg 字节（上传给音源插件用） */
    fun jpegBytes(bytes: ByteArray): ByteArray {
        val img = Plat.impl.decodeImage(bytes, 800) ?: throw IllegalArgumentException("读不了这张图片")
        val tmp = File(Plat.impl.cacheDir, "pl_cover_upload.jpg")
        Plat.impl.saveJpeg(img, tmp)
        return tmp.readBytes().also { tmp.delete() }
    }

    fun openFromLibrary(nav: Nav, page: Page.Detail) { pending = page.id; nav.push(page) }
}

/** 删除整个歌单：先弹确认，删掉后退出详情页 */
internal fun confirmDeletePlaylist(nav: Nav, kind: String, id: String, name: String, after: () -> Unit = {}) {
    nav.sheet = SheetSpec("确定删除「$name」？", "删除后无法恢复", listOf(SheetItem("删除", danger = true) {
        if (kind == "lpl") { LocalLib.delete(id); nav.toast = "已删除"; after(); return@SheetItem }
        Store.run {
            try { SourceApi.deletePlaylist(id); nav.toast = "已删除"; Store.refreshPlaylists(); PluginStore.refresh(); after() }
            catch (e: Exception) { nav.toast = "删除失败：${e.message}" }
        }
    }))
}

@OptIn(ExperimentalEncodingApi::class)
@Composable
internal fun PlaylistEditView(page: Page.Detail, onManage: () -> Unit, onClose: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val local = page.kind == "lpl"
    val src = if (local) null else Plugins.ofOrNull(page.id)
    val canInfo = local || src?.has("updatePlaylist") == true
    val canCover = local || src?.has("playlistCover") == true
    val canDelete = local || src?.has("deletePlaylist") == true
    val canManage = local || src?.has("editPlaylist") == true || src?.has("reorderPlaylist") == true

    val localList = if (local) LocalLib.get(page.id) else null
    val online = if (local) null else PlaylistEdit.ownOnline(page.id)
    val origName = localList?.name ?: online?.name ?: page.title
    var name by remember(page.id) { mutableStateOf(origName) }
    var desc by remember(page.id) { mutableStateOf(localList?.desc ?: online?.desc ?: "") }
    var origDesc by remember(page.id) { mutableStateOf(desc) }
    val curCover = localList?.shownCover ?: online?.cover ?: page.cover
    // 新选的封面：原始字节 + 预览；resetCover 表示本机歌单恢复成第一首歌的封面
    var newCover by remember(page.id) { mutableStateOf<ByteArray?>(null) }
    var preview by remember(page.id) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var resetCover by remember(page.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 账号歌单的简介要单独问插件（列表接口一般不带简介）
    LaunchedEffect(page.id) {
        if (!local && src?.has("playlistInfo") == true) runCatching { SourceApi.playlistInfo(page.id) }.getOrNull()?.let { info ->
            if (desc == origDesc) desc = info.desc
            origDesc = info.desc
        }
    }

    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            val img = withContext(Dispatchers.IO) { Plat.impl.decodeImage(bytes, 800) }
            if (img == null) { nav.toast = "读不了这张图片"; return@launch }
            newCover = bytes; preview = img; resetCover = false
        }
    }

    val dirty = name.trim() != origName || desc.trim() != origDesc.trim() || newCover != null || resetCover
    fun save() {
        val n = name.trim()
        if (n.isEmpty()) { nav.toast = "歌单名称不能为空"; return }
        if (!dirty) { onClose(); return }
        saving = true
        scope.launch {
            try {
                val d = desc.trim()
                if (local) {
                    withContext(Dispatchers.IO) {
                        LocalLib.update(page.id, n, d)
                        newCover?.let { LocalLib.setCover(page.id, it) }
                        if (resetCover) LocalLib.setCover(page.id, null)
                    }
                } else {
                    if (canInfo && (n != origName || d != origDesc.trim())) SourceApi.updatePlaylist(page.id, n, d)
                    newCover?.let { bytes ->
                        val b64 = withContext(Dispatchers.IO) { Base64.encode(PlaylistEdit.jpegBytes(bytes)) }
                        SourceApi.playlistCover(page.id, b64)
                    }
                    Store.refreshPlaylists(); PluginStore.refresh()
                }
                nav.toast = "已保存"
                onClose()
            } catch (e: Exception) {
                nav.toast = "保存失败：${e.message}"
            } finally { saving = false }
        }
    }

    // 改到一半要走，先问要不要保存；保存中按返回等它存完
    fun leave() { if (saving) return; if (dirty) askSave(nav, save = { save() }, discard = onClose) else onClose() }
    Plat.impl.BackHandler(nav.sheet == null && nav.input == null) { leave() }
    Column(Modifier.fillMaxSize().background(p.page).imePadding()) {
        Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).press(.92f, true) { leave() }, contentAlignment = Alignment.Center) { NIcon(NIcons.back, 20.dp) }
            Spacer(Modifier.width(4.dp))
            T(tr("编辑歌单"), 17, w = 800, modifier = Modifier.weight(1f))
            Box(Modifier.alpha(if (saving) .4f else 1f)) { LinkBtn(if (saving) "保存中…" else "保存", 14) { if (!saving) save() } }
        }
        Rule()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 20.dp)) {
            Column(Modifier.widthIn(max = 560.dp)) {
                // 封面
                Row(verticalAlignment = Alignment.Bottom) {
                    val shown = preview
                    val coverUrl = if (resetCover) localList?.tracks?.firstOrNull { it.cover != null }?.cover else curCover
                    Box(Modifier.press(.96f, canCover) { if (canCover) pick() }) {
                        if (shown != null) Cover("preview", 112.dp, name, painter = remember(shown) { BitmapPainter(shown) })
                        else Cover(coverUrl, 112.dp, name)
                    }
                    if (canCover) {
                        Spacer(Modifier.width(14.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlineBtn("更换封面", Btn.M) { pick() }
                            if (local && (localList?.cover != null || newCover != null) && !resetCover) {
                                OutlineBtn("恢复默认封面", Btn.M) { newCover = null; preview = null; resetCover = true }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                if (canInfo) {
                    EditField("名称", name, singleLine = true) { name = it }
                    Spacer(Modifier.height(16.dp))
                    EditField("简介", desc, singleLine = false) { desc = it }
                    Spacer(Modifier.height(22.dp))
                }
                if (canManage) {
                    EditRow("排序与删除歌曲", NIcons.queue) { onManage() }
                }
                if (canDelete) {
                    EditRow("删除歌单", NIcons.trash, danger = true) {
                        confirmDeletePlaylist(nav, page.kind, page.id, origName) { onClose(); nav.back() }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
internal fun EditField(label: String, value: String, singleLine: Boolean, onChange: (String) -> Unit) {
    val p = c
    T(tr(label), 13, p.s, w = 700)
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().nbf(1.dp, p.k).padding(horizontal = 12.dp, vertical = 12.dp)) {
        BasicTextField(
            value, onChange,
            Modifier.fillMaxWidth().then(if (singleLine) Modifier else Modifier.heightIn(min = 96.dp)),
            singleLine = singleLine,
            maxLines = if (singleLine) 1 else 8,
            textStyle = TextStyle(color = p.k, fontSize = TextUnit(15f, TextUnitType.Sp), fontFamily = Typo.family),
            cursorBrush = SolidColor(p.p),
        )
    }
}

@Composable
private fun EditRow(label: String, icon: String, danger: Boolean = false, onClick: () -> Unit) {
    val p = c
    val tint = if (danger) p.bad else p.k
    Row(Modifier.fillMaxWidth().height(56.dp).press(.98f, true, onClick = onClick).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
        NIcon(icon, 18.dp, tint)
        Spacer(Modifier.width(12.dp))
        T(tr(label), 15, tint, w = 600, modifier = Modifier.weight(1f))
        if (!danger) NIcon(NIcons.chevronRight, 16.dp, p.s)
    }
}

/** 编辑歌单按钮（详情页播放按钮那一排） */
@Composable
internal fun PlaylistEditBtn(onClick: () -> Unit) {
    Box(Modifier.size(48.dp).press(.96f, true, onClick = onClick).nbf(1.dp, c.k), contentAlignment = Alignment.Center) { NIcon(NIcons.edit, 20.dp) }
}
