package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.player.sleepSheet
import cc.catsuki.nekoplay.ui.settings.downloadSheet

// ======================= 播放页「更多」面板（#105） =======================

/** 分区面板的头部：封面 + 歌名 + 歌手，下面一排大按钮 */
data class SheetHead(val cover: String?, val title: String, val sub: String, val onSub: (() -> Unit)? = null, val actions: List<SheetAction> = emptyList())
/** 头部下面的大按钮 */
data class SheetAction(val id: String, val label: String, val icon: String, val on: Boolean = false, val run: () -> Unit)
/** 列表行尾的小按钮（比如歌手行的「关注」）；[on] 时文字换成 [onLabel]，变成描边 */
data class SheetChip(val label: String, val onLabel: String = label, val on: () -> Boolean = { false }, val run: () -> Unit)

/** 播放页「更多」里排在最前面的内置项：先是和长按菜单一样的开头，再是播放相关的；其余项按长按菜单的顺序跟在后面 */
internal val PLAYER_MORE_ORDER = TRACK_MENU_HEAD + listOf("similar", "quality", "usbExclusive", "effects", "style", "mix", "sleep", "playSettings")
/** 放进头部大按钮、不再在列表里重复的项 */
internal val PLAYER_MORE_BIG = setOf("addToPlaylist", "download", "deleteDownload")

/** 播放页 / 播放条的「更多」：头部 + 大按钮 + 分区列表；内置项 id 和插件的 menu.hide / before / after 照常生效 */
fun playerMore(nav: Nav, t: Track) {
    val hidden = PluginBridge.menuHidden()
    val base = trackItems(nav, t)
    base.addAll(playerExtras(nav, t))
    // 歌手行加「关注」（trackItems 按 t.artists 的顺序每位歌手一项）
    var ai = 0
    for (i in base.indices) {
        val (id, it) = base[i]
        if (id == "artist") t.artists.getOrNull(ai++)?.let { (aid, an) -> base[i] = id to it.copy(chip = followChip(nav, t, aid, an)) }
    }
    val byId = base.groupBy { it.first }
    val ordered = (PLAYER_MORE_ORDER - PLAYER_MORE_BIG).flatMap { byId[it].orEmpty() } +
        base.filter { it.first !in PLAYER_MORE_ORDER && it.first !in PLAYER_MORE_BIG }
    val big = buildList {
        if ("addToPlaylist" !in hidden) add(SheetAction("addToPlaylist", "添加到歌单", NIcons.plus) { addToPlaylist(nav, t) })
        if (Downloads.has(t.id)) { if ("deleteDownload" !in hidden) add(SheetAction("download", "已下载", NIcons.download, on = true) { nav.toast = "已下载，可在列表里删除下载" }) }
        else if (!t.local && Features.on("dl") && "download" !in hidden) add(SheetAction("download", "下载", NIcons.download) { downloadSheet(nav, listOf(t)) })
        add(SheetAction("device", "播放设备", DEVICE_ICON) { deviceSheet(nav) })
    }
    // 下载过的歌在列表里留「删除下载」，大按钮只显示状态
    val list = ordered + base.filter { it.first == "deleteDownload" }
    nav.sheet = SheetSpec(t.title, t.artist, withPluginMenu(nav, t, list),
        head = SheetHead(t.cover, t.title, t.artist, onSub = { nav.sheet = null; openArtists(nav, t) }, actions = big))
}

/** 只在播放页「更多」里有的项：音质、独占 USB 通道、播放器样式、定时关闭、播放设置；歌手行加「关注」 */
private fun playerExtras(nav: Nav, t: Track): List<Pair<String, SheetItem>> = buildList {
    if (!t.local) {
        val q = AudioQuality.name(Engine.quality)
        add("quality" to SheetItem("音质：$q", icon = NIcons.cloud) { qualitySheet(nav) })
    }
    // 独占 USB 通道（安卓）：开关和声卡状态在单独的面板里
    if (UsbExclusive.available) add("usbExclusive" to SheetItem(usbExclusiveLabel(), icon = USB_ICON) { usbExclusiveSheet(nav) })
    add("style" to SheetItem("播放器样式", icon = NIcons.phone) { nav.player = false; nav.push(Page.BtnLayout) })
    val hasNext = Engine.state.value.let { it.index + 1 < it.queue.size }
    if (cc.catsuki.nekoplay.mix.MixPlanner.supported && hasNext) add("mix" to SheetItem("混音过渡", icon = NIcons.disc) { nav.player = false; nav.push(Page.Mix()) })
    add("sleep" to SheetItem("定时关闭" + if (Sleep.active) " · ${Sleep.left()}" else "", icon = NIcons.moon) { sleepSheet(nav) })
    add("playSettings" to SheetItem("播放设置", icon = NIcons.gear) { nav.player = false; nav.push(Page.SetSub("play")) })
    // iOS 播放页「更多」菜单提供桌面歌词（画中画）入口（#154）
    val deskHost = Plat.impl.deskLyric
    if (deskHost != null && Plat.impl.name == "ios" && Features.on("desk")) {
        add("desk" to SheetItem(if (DeskLyric.on) "桌面歌词 · 已开启" else "桌面歌词", icon = NIcons.phone) {
            val next = !DeskLyric.on
            val ok = deskHost.toggleDirect(next)
            nav.toast = when { !ok -> deskHost.unavailableHint; next -> "已打开桌面歌词"; else -> "已关闭桌面歌词" }
        })
    }
}

/** 歌手行的「关注 / 已关注」：登录了、这首歌的音源支持 followArtist 才有；关没关注没查过的现查，查到了按钮自己变 */
internal fun followChip(nav: Nav, t: Track, id: String, name: String): SheetChip? {
    val src = if (Plugins.isPlugin(t.id)) Plugins.get(Plugins.pidOf(t.id)) else null
    if (src == null || !sourceLoggedIn(src) || !src.has("followArtist")) return null
    ArtistFollow.lookUp(id)
    return SheetChip("关注", "已关注", { ArtistFollow.on(id) }) {
        val n = !ArtistFollow.on(id)
        ArtistFollow.note(id, n)
        toggleWithUndo(nav, "关注", name, n, onFail = { ArtistFollow.note(id, !n) }, onUndo = { ArtistFollow.note(id, true) }) { SourceApi.followArtist(id, it) }
    }
}

/** 哪些歌手关注了：歌手页、Spotify 样式的歌手卡和「更多」共用，一处改了别处跟着变。换账号后重新查 */
internal object ArtistFollow {
    private val known = mutableStateMapOf<String, Boolean>()
    private fun key(id: String) = Plugins.pidOf(id).let { "$it|${PluginStore.accounts.value[it].orEmpty()}|$id" }

    fun on(id: String): Boolean = known[key(id)] == true
    fun note(id: String, on: Boolean) { known[key(id)] = on }
    fun lookUp(id: String) {
        if (key(id) in known) return
        Store.run { runCatching { SourceApi.artist(id) }.onSuccess { a -> if (key(id) !in known) note(id, a.followed) } }
    }
}

/** 面板头部：拖动条 + 封面 / 歌名 / 歌手 + 大按钮；在头部上拖可以展开到全高、往下拖收起 / 关闭 */
@Composable fun SheetHeadView(h: SheetHead, onDrag: (Float) -> Unit, onDragEnd: () -> Unit) {
    val p = c
    Column(Modifier.fillMaxWidth().pointerInput(Unit) {
        detectVerticalDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { ch, dy -> ch.consume(); onDrag(dy) }
    }) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { Box(Modifier.width(36.dp).height(4.dp).background(p.l3)) }
        Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = Sz.PAGE, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(h.cover, 52.dp, h.title, border = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T(h.title, Fs.TITLE, p.k, 800)
                T(h.sub, Fs.SUB, p.p, 600, modifier = if (h.onSub != null) Modifier.press { h.onSub?.invoke() } else Modifier)
            }
        }
        if (h.actions.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).topLine(p.l1, 1.dp)) {
            h.actions.forEach { a ->
                Column(Modifier.weight(1f).height(76.dp).press(.94f, true) { a.run() }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    NIcon(a.icon, 24.dp, if (a.on) p.p else p.k)
                    Spacer(Modifier.height(6.dp))
                    T(trKnown(a.label), Fs.META, if (a.on) p.p else p.k, 600)
                }
            }
        }
    }
}

/** 面板里的一行：有图标时左边放图标；行尾可以有小按钮 */
@Composable fun SheetRow(it: SheetItem, height: Dp, font: Int, icons: Boolean, onClick: () -> Unit) {
    val p = c
    val col = if (it.danger) p.bad else p.k
    Row(Modifier.fillMaxWidth().height(height).press(hover = Hov.FILL, onClick = onClick).padding(horizontal = Sz.PAGE).topLine(p.l1, 1.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icons) { Box(Modifier.width(32.dp)) { if (it.icon != null) NIcon(it.icon, 20.dp, col) } }
        it.lead?.let { l -> l(height * .66f); Spacer(Modifier.width(12.dp)) }
        T(trKnown(it.label), font, col, modifier = Modifier.weight(1f))
        it.chip?.let { ch -> SmallBtn(if (ch.on()) ch.onLabel else ch.label, on = !ch.on()) { ch.run() } }
    }
}

/** 分区面板的展开状态：默认最多 62% 屏高，往上拖展开到 92%，往下拖先收起再关闭 */
class SheetDrag(private val close: () -> Unit) {
    var expanded by mutableStateOf(false)
    private var acc = 0f
    fun drag(dy: Float) { acc += dy }
    fun end() {
        when {
            acc < -40f -> expanded = true
            acc > 60f -> if (expanded) expanded = false else close()
        }
        acc = 0f
    }
}

@Composable fun rememberSheetFrac(drag: SheetDrag?, plain: Float = .5f): State<Float> =
    animateFloatAsState(when { drag == null -> plain; drag.expanded -> .92f; else -> .62f }, Motion.standard(), label = "sheetFrac")
