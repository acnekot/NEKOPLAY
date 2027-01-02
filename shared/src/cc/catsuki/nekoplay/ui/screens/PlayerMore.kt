package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
internal val PLAYER_MORE_ORDER = TRACK_MENU_HEAD + listOf("similar", "quality", "usbExclusive", "effects", "style", "mix", "sleep", "playSettings", "speed")
/** 放进头部大按钮、不再在列表里重复的项 */
internal val PLAYER_MORE_BIG = setOf("addToPlaylist", "download", "deleteDownload")

/** 播放页 / 播放条的「更多」：头部 + 大按钮 + 分区列表；内置项 id 和插件的 menu.hide / before / after 照常生效 */
fun playerMore(nav: Nav, t: Track) {
    val hidden = PluginBridge.menuHidden()
    val base = trackItems(nav, t)
    base.addAll(playerExtras(nav, t))
    // 播放页「更多」里把多位歌手逐个展开并附带「关注」按钮，便于分别关注
    val artistIdx = base.indexOfFirst { it.first == "artist" }
    if (artistIdx >= 0 && t.artists.isNotEmpty()) {
        base.removeAll { it.first == "artist" }
        val expanded = t.artists.mapIndexed { idx, (aid, an) ->
            "artist" to SheetItem("歌手：$an", icon = NIcons.user, chip = followChip(nav, t, aid, an), dividerBefore = idx == 0) {
                nav.player = false; nav.push(Page.Artist(aid, an))
            }
        }
        base.addAll(artistIdx, expanded)
    }
    val byId = base.groupBy { it.first }
    val ordered = (PLAYER_MORE_ORDER - PLAYER_MORE_BIG).flatMap { byId[it].orEmpty() } +
        base.filter { it.first !in PLAYER_MORE_ORDER && it.first !in PLAYER_MORE_BIG }
    val big = buildList {
        if ("addToPlaylist" !in hidden) add(SheetAction("addToPlaylist", "添加到歌单", NIcons.plus) { addToPlaylist(nav, t) })
        if (Downloads.has(t.id)) {
            if ("deleteDownload" !in hidden) add(SheetAction("download", "已下载", NIcons.download, on = true) {
                confirmDanger(nav, "删除下载的文件？", "删除", t.title) { Downloads.delete(t.id); nav.toast = "已删除下载" }
            })
        }
        else if (!t.local && Features.on("dl") && "download" !in hidden) add(SheetAction("download", "下载", NIcons.download) { downloadSheet(nav, listOf(t)) })
        // 放到别的设备上时直接写那台的名字、标成主色，点进去能切回本机
        val dev = deviceNow()
        add(SheetAction("device", dev ?: "播放设备", DEVICE_ICON, on = dev != null) { deviceSheet(nav) })
    }
    // 下载过的歌在列表里留「删除下载」，大按钮只显示状态
    val list = ordered + base.filter { it.first == "deleteDownload" }
    nav.sheet = SheetSpec(t.title, t.artist, withPluginMenu(nav, t, list),
        head = SheetHead(t.cover, t.title, t.artist, onSub = { nav.sheet = null; openArtists(nav, t) }, actions = big))
}

/** 只在播放页「更多」里有的项：音质、独占 USB 通道、播放页设置、定时关闭、播放设置；歌手行加「关注」 */
private fun playerExtras(nav: Nav, t: Track): List<Pair<String, SheetItem>> = buildList {
    if (!t.local) {
        val q = AudioQuality.name(Engine.quality)
        add("quality" to SheetItem("音质：$q", icon = NIcons.cloud) { qualitySheet(nav) })
    }
    // 独占 USB 通道（安卓）：开关和声卡状态在单独的面板里
    if (UsbExclusive.available) add("usbExclusive" to SheetItem(usbExclusiveLabel(), icon = USB_ICON) { usbExclusiveSheet(nav) })
    add("style" to SheetItem("播放页设置", icon = NIcons.phone) { nav.player = false; nav.push(Page.SetSub("layout")) })
    val hasNext = Engine.state.value.let { it.index + 1 < it.queue.size }
    if (cc.catsuki.nekoplay.mix.MixPlanner.supported && hasNext) add("mix" to SheetItem("混音过渡", icon = NIcons.disc) { nav.player = false; nav.push(Page.Mix()) })
    if (Features.on("sleep")) add("sleep" to SheetItem("定时关闭" + if (Sleep.active) " · ${Sleep.left()}" else "", icon = NIcons.moon) { sleepSheet(nav) })
    add("playSettings" to SheetItem("播放设置", icon = NIcons.gear) { nav.player = false; nav.push(Page.SetSub("play")) })
    add("speed" to SheetItem("${tr("倍速")}：${formatSpeed(Engine.speed)}", icon = NIcons.clockSmall) { speedSheet(nav) })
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

private val SPEED_STEPS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

internal fun formatSpeed(v: Float): String {
    val scaled = (v * 100f + 0.5f).toInt()
    val whole = scaled / 100
    val frac = scaled % 100
    return when {
        frac == 0 -> "$whole.0×"
        frac % 10 == 0 -> "$whole.${frac / 10}×"
        else -> "$whole.${frac.toString().padStart(2, '0')}×"
    }
}

internal fun speedSheet(nav: Nav) {
    nav.sheet = SheetSpec(
        tr("播放倍速"),
        formatSpeed(Engine.speed),
        SPEED_STEPS.map { s ->
            val label = formatSpeed(s) + if (s == 1f) " · ${tr("默认")}" else ""
            SheetItem(label, on = kotlin.math.abs(Engine.speed - s) < 0.01f) {
                Engine.changeSpeed(s)
                nav.toast = "${tr("倍速")}：${formatSpeed(s)}"
            }
        },
    )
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

/** 面板头部：封面 / 歌名 / 歌手 + 右上角关闭，下面一排大按钮 */
@Composable fun SheetHeadView(h: SheetHead, onClose: () -> Unit) {
    val p = c
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(h.cover, 52.dp, h.title, border = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T(h.title, Fs.TITLE, p.k, 800)
                T(h.sub, Fs.SUB, p.p, 600, modifier = if (h.onSub != null) Modifier.press { h.onSub?.invoke() } else Modifier)
            }
            Spacer(Modifier.width(4.dp))
            CloseBtn(onClick = onClose)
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

/** 面板里的一行：有图标时左边放图标；行尾可以有小按钮，单选菜单里用着的那一项打勾 */
@Composable fun SheetRow(
    it: SheetItem, height: Dp, font: Int, icons: Boolean, compact: Boolean = false, focused: Boolean = false,
    onHover: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val p = c
    val col = when { it.danger -> p.bad; it.on -> p.p; else -> p.k }
    val hoverSync = if (onHover != null && Plat.isDesktop) {
        val cb by rememberUpdatedState(onHover)
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent().type == androidx.compose.ui.input.pointer.PointerEventType.Enter) cb()
                }
            }
        }
    } else Modifier
    Column(Modifier.fillMaxWidth()) {
        if (compact && it.dividerBefore) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 10.dp).height(1.dp).background(p.l1))
        Row(
            Modifier.fillMaxWidth().height(height)
                .then(hoverSync)
                .then(if (focused) Modifier.background(p.hl) else Modifier)
                .semantics { if (it.on) selected = true }
                .press(hover = if (onHover != null) Hov.OFF else Hov.FILL, onClick = onClick)
                .padding(horizontal = if (compact) 14.dp else Sz.PAGE)
                .then(when {
                    compact -> Modifier
                    it.dividerBefore -> Modifier.topLine(p.l2, 1.dp)
                    else -> Modifier.topLine(p.l1, 1.dp)
                }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icons) { Box(Modifier.width(if (compact) 26.dp else 32.dp)) { if (it.icon != null) NIcon(it.icon, if (compact) 16.dp else 20.dp, col) } }
            it.lead?.let { l -> l(height * .66f); Spacer(Modifier.width(12.dp)) }
            T(trKnown(it.label), font, col, if (it.on) 700 else 400, modifier = Modifier.weight(1f))
            it.chip?.let { ch -> SmallBtn(if (ch.on()) ch.onLabel else ch.label, on = !ch.on()) { ch.run() } }
            if (it.on && it.icon != NIcons.heart) CheckMark()
        }
    }
}

/** 单选菜单里用着的那一项，行尾的勾 */
@Composable internal fun CheckMark() = T("✓", Fs.BODY, c.p, 700, modifier = Modifier.padding(start = 12.dp))

/** 分区面板平时的高度、往上拖展开后的高度，都是占整屏的比例 */
internal const val SHEET_HALF = .62f
internal const val SHEET_FULL = .92f

@Composable internal fun rememberSheetFrac(frac: Float): State<Float> = animateFloatAsState(frac, Motion.standard(), label = "sheetFrac")
