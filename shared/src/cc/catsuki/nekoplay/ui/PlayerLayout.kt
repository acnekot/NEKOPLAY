package cc.catsuki.nekoplay

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ui.player.SleepBtn
import cc.catsuki.nekoplay.ui.settings.downloadSheet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 播放页按钮布局：每个按钮放在哪个槽位、什么顺序，手机（也用于 PC 侧拉模式）和 PC 宽屏各一套。
 * 按钮属于某个插件时，插件关掉就不显示。
 */
object PlayerLayout {
    class B(val key: String, val name: String, val short: String, val feature: String? = null)
    val BTNS = listOf(
        B("like", "喜欢", ""), B("tr", "歌词翻译", "译"), B("mode", "播放模式", "模"),
        B("sleep", "定时关闭", "定", "sleep"), B("dl", "下载", "下", "dl"), B("more", "更多", "…"),
        B("comment", "评论", "评"), B("queue", "播放列表", "列"), B("card", "歌词卡片", "卡", "card"),
        B("offset", "歌词偏移", "偏", "offset"), B("desk", "桌面歌词", "桌", "desk"), B("device", "播放设备", "设"),
    )
    fun btn(k: String) = BTNS.first { it.key == k }
    fun avail(k: String) = btn(k).feature?.let { Features.on(it) } ?: true

    val PHONE_SLOTS = listOf("top" to "顶栏右侧", "title" to "歌名右侧", "left" to "底栏左边", "right" to "底栏右边", "hide" to "不显示")
    val PC_SLOTS = listOf("side" to "歌词旁竖栏", "info" to "歌名右侧", "bottom" to "控制条下面", "hide" to "不显示")
    private val PHONE_DEF = mapOf("top" to listOf("tr"), "title" to listOf("like"), "left" to listOf("mode", "sleep"), "right" to listOf("more", "comment", "queue"))
    private val PC_DEF = mapOf("info" to emptyList(), "side" to listOf("device", "tr", "like", "dl", "mode", "sleep", "comment", "queue", "more"), "bottom" to emptyList())

    /** 播放页样式，手机和宽屏共用：0 经典 / 1 封面沉浸 / 2 唱片（转动的黑胶 + 五键控制栏，见 DiscLayout.kt）/ 3 YT Music（见 YtmPlayer.kt）/ 4 Spotify（见 SpotifyPlayer.kt）；宽屏版面见 WidePlayer.kt */
    val STYLES = listOf("经典", "封面沉浸", "唱片", "YT Music", "Spotify")
    private var styleIdx by mutableIntStateOf(0)
    val style get() = styleIdx
    val cover get() = style == 1
    val disc get() = style == 2
    val ytm get() = style == 3
    val spotify get() = style == 4
    /** 播放页用封面主色当背景（封面沉浸、YT Music、Spotify），主界面顶栏和电脑标题栏跟着染色 */
    val tinted get() = tints(style)
    fun tints(s: Int) = s == 1 || s == 3 || s == 4
    /** 旧版只存了 player_cover 开关，一起写上，降级回旧版本时仍是对的样式 */
    fun setStyle(v: Int) { styleIdx = v.coerceIn(0, STYLES.lastIndex); Plat.prefs("ui").edit().putInt("player_style", styleIdx).putBoolean("player_cover", style == 1).apply() }
    fun useCover(v: Boolean) = setStyle(if (v) 1 else 0)

    /** 播放控件样式（上一首 / 播放 / 下一首那一组，见 PlayTrio.kt）：-1 跟随播放页样式，0..4 用 STYLES 里那一套；两边的按钮仍归播放页自己 */
    val CTRL_STYLES = listOf("跟随播放页") + STYLES
    private var ctrlIdx by mutableIntStateOf(-1)
    val ctrl get() = ctrlIdx
    fun setCtrl(v: Int) { ctrlIdx = v.coerceIn(-1, STYLES.lastIndex); Plat.prefs("ui").edit().putInt("player_ctrl", ctrlIdx).apply() }
    /** 播放页 host（STYLES 的下标）实际用哪套播放键：跟随时就是它自己那套 */
    fun ctrlFor(host: Int) = ctrlIdx.takeIf { it >= 0 } ?: host
    var phone by mutableStateOf(PHONE_DEF)
    var pc by mutableStateOf(PC_DEF)

    private fun get(isPc: Boolean) = if (isPc) pc else phone
    private fun put(isPc: Boolean, m: Map<String, List<String>>) { if (isPc) pc = m else phone = m; save() }
    fun slots(isPc: Boolean) = if (isPc) PC_SLOTS else PHONE_SLOTS
    /** 槽位里实际显示的按钮（已排除关掉的插件） */
    fun keys(isPc: Boolean, slot: String) = get(isPc)[slot].orEmpty().filter { avail(it) }
    fun slotOf(isPc: Boolean, k: String) = get(isPc).entries.firstOrNull { k in it.value }?.key ?: "hide"
    /** 不显示的按钮：没放进任何槽位的都算 */
    fun hidden(isPc: Boolean) = BTNS.map { it.key }.filter { avail(it) && slotOf(isPc, it) == "hide" }

    fun move(isPc: Boolean, k: String, slot: String) {
        val m = get(isPc).mapValues { (_, v) -> v - k }.toMutableMap()
        if (slot != "hide") m[slot] = m[slot].orEmpty() + k
        put(isPc, m)
    }
    fun shift(isPc: Boolean, k: String, d: Int) {
        val s = slotOf(isPc, k); if (s == "hide") return
        val l = get(isPc)[s].orEmpty().toMutableList(); val i = l.indexOf(k); val j = i + d
        if (j !in l.indices) return
        l[i] = l[j]; l[j] = k
        put(isPc, get(isPc) + (s to l))
    }
    /** [old] 的位置换成 [new]，[new] 原来放在别处的话 [old] 就去那里，原来没显示的话 [old] 改成不显示 */
    fun swap(isPc: Boolean, old: String, new: String) =
        put(isPc, get(isPc).mapValues { (_, v) -> v.map { if (it == old) new else if (it == new) old else it } })
    /** 恢复默认；返回的函数用来放回原来的布局 */
    fun reset(isPc: Boolean): () -> Unit { val old = get(isPc); put(isPc, if (isPc) PC_DEF else PHONE_DEF); return { put(isPc, old) } }

    private fun enc(m: Map<String, List<String>>) = m.entries.joinToString(";") { "${it.key}=${it.value.joinToString(",")}" }
    private fun dec(s: String?): Map<String, List<String>>? = s?.takeIf { it.isNotBlank() }?.split(";")?.mapNotNull {
        val kv = it.split("=", limit = 2); if (kv.size < 2) null else kv[0] to kv[1].split(",").filter { k -> BTNS.any { b -> b.key == k } }
    }?.toMap()
    fun load() {
        val k = Plat.prefs("ui")
        phone = dec(k.getString("lay_phone", null)) ?: PHONE_DEF.let { d ->
            // 旧版「播放页按钮」开关：关掉的按钮放进「不显示」
            val old = k.getStringSet("btns", null) ?: return@let d
            d.mapValues { (_, v) -> v.filter { it in old || it == "like" || it == "tr" } }
        }
        pc = dec(k.getString("lay_pc2", null)) ?: PC_DEF
        styleIdx = k.getInt("player_style", if (k.getBoolean("player_cover", false)) 1 else 0).coerceIn(0, STYLES.lastIndex)
        ctrlIdx = k.getInt("player_ctrl", -1).coerceIn(-1, STYLES.lastIndex)
        // 0.x 存下的布局里没有设备按钮：放到宽屏竖栏最前面（没有远端会话时不显示）
        if (!k.getBoolean("lay_dev", false)) {
            if (slotOf(true, "device") == "hide") pc = pc + ("side" to listOf("device") + pc["side"].orEmpty())
            k.edit().putBoolean("lay_dev", true).apply(); save()
        }
        // 手机顶栏不再放设备按钮（在「更多」里）：旧布局里的拿掉一次，之后自己再放回来就留着
        if (!k.getBoolean("lay_dev_top", false)) {
            phone = phone + ("top" to phone["top"].orEmpty() - "device")
            k.edit().putBoolean("lay_dev_top", true).apply(); save()
        }
    }
    private fun save() { Plat.prefs("ui").edit().putString("lay_phone", enc(phone)).putString("lay_pc2", enc(pc)).apply() }
}

/** 按钮渲染要用到的东西 */
class BtnCtx(val t: Track, val st: PlayState, val showTr: Boolean, val toggleTr: () -> Unit)

/** 一个播放页按钮（44×44） */
@Composable fun PBtn(k: String, x: BtnCtx) {
    val nav = LocalNav.current
    val p = c
    val t = x.t
    when (k) {
        "like" -> {
            val liked by Store.likedIds.collectAsState(); val on = t.id in liked
            Box(Modifier.size(44.dp).press(.85f, true) { Store.toggleLike(t) { nav.toast = it } }, contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedContent(on, transitionSpec = {
                    (androidx.compose.animation.scaleIn(Motion.quick(), initialScale = 0.72f) + androidx.compose.animation.fadeIn(Motion.quick())) togetherWith
                        (androidx.compose.animation.scaleOut(Motion.quick(), targetScale = 0.72f) + androidx.compose.animation.fadeOut(Motion.quick()))
                }, label = "likeIcon") { active ->
                    NIcon(if (active) NIcons.heart else NIcons.heartLine, 24.dp, if (active) p.p else p.k)
                }
            }
        }
        "tr" -> if (hasLyricTr(t.id)) TextBtn("译", x.showTr, x.toggleTr)
        "desk" -> { val toggle = rememberDeskToggle(nav); TextBtn("桌", DeskLyric.on) { toggle(!DeskLyric.on) } }
        "mode" -> Box(Modifier.size(44.dp).press(haptic = true) { Ctl.cycleMode(); nav.toast = Now.state.value.mode.label() }, contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedContent(x.st.mode, transitionSpec = {
                (androidx.compose.animation.scaleIn(Motion.quick(), initialScale = 0.8f) + androidx.compose.animation.fadeIn(Motion.quick())) togetherWith
                    (androidx.compose.animation.scaleOut(Motion.quick(), targetScale = 0.8f) + androidx.compose.animation.fadeOut(Motion.quick()))
            }, label = "modeIcon") { m ->
                NIcon(m.icon(), 22.dp)
            }
        }
        "sleep" -> SleepBtn()
        "device" -> DeviceBtn()
        "dl" -> {
            val dlIds by Downloads.downloadedIds.collectAsState()
            val prog by remember(t.id) { Downloads.active.map { it[t.id] }.distinctUntilChanged() }.collectAsState(Downloads.active.value[t.id])
            val has = t.id in dlIds; val ing = prog != null
            Box(Modifier.size(44.dp).press(haptic = true) { if (has) nav.toast = "已经下载过了" else if (!ing) downloadSheet(nav, listOf(t)) }, contentAlignment = Alignment.Center) {
                if (prog != null) T(if (prog!! < 0) "…" else "${(prog!! * 100f).toInt()}", 12, p.p, 700, mono = true) else NIcon(NIcons.download, 22.dp, if (has) p.p else p.k)
            }
        }
        "more" -> IconBtn("btn.more", NIcons.more) { playerMore(nav, t) }
        "comment" -> IconBtn("btn.comment", NIcons.comment) { nav.comments = if (nav.comments != null) null else t }  // 再点一次关掉
        "queue" -> IconBtn("btn.queue", NIcons.queue) { nav.queue = true }
        "card" -> IconBtn("btn.card", NIcons.image) { nav.share = t }
        "offset" -> IconBtn("btn.offset", NIcons.shift) { offsetSheet(nav, t) }
    }
}

@Composable private fun IconBtn(btnId: String, icon: String, onClick: () -> Unit) {
    val sb = rememberSkinButton(btnId, "icon", defaultBg = Color.Transparent, defaultFg = c.k)
    val hasSkin = SkinStore.resolveButton(btnId, "icon") != null
    Box(Modifier.size(44.dp).press(haptic = true, onClick = onClick).then(if (hasSkin) sb.modifier else Modifier), contentAlignment = Alignment.Center) {
        NIcon(sb.iconSpec ?: icon, sb.iconSizeDp?.dp ?: 22.dp, sb.fg)
    }
}

@Composable private fun TextBtn(s: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).press(.9f, onClick = onClick), contentAlignment = Alignment.Center) { CharBox(s, on) }
}

/** 描边小方块里一个字，开着时反白 */
@Composable internal fun CharBox(s: String, on: Boolean) {
    val p = c
    Box(Modifier.size(24.dp).background(if (on) p.k else Color.Transparent).nbf(1.dp, p.k), contentAlignment = Alignment.Center) {
        T(s, 12, if (on) p.tagFg else p.k, 700)
    }
}

/** 现在要画的按钮：没译文时不画译文开关，也不留它那份间距 */
@Composable private fun List<String>.shown(x: BtnCtx): List<String> = if ("tr" in this && !hasLyricTr(x.t.id)) this - "tr" else this

/** 一个槽位横排 */
@Composable fun SlotRow(isPc: Boolean, slot: String, x: BtnCtx, gap: Dp = 6.dp) {
    val ks = PlayerLayout.keys(isPc, slot).shown(x)
    ks.forEachIndexed { i, k -> if (i > 0) Spacer(Modifier.width(gap)); PBtn(k, x) }
}
/** 几个按钮竖排 */
@Composable internal fun BtnCol(ks: List<String>, x: BtnCtx, gap: Dp) =
    ks.shown(x).forEachIndexed { i, k -> if (i > 0) Spacer(Modifier.height(gap)); PBtn(k, x) }

// ======================= 设置 → 播放页 → 播放页按钮 =======================
@Composable fun PlayerLayoutPage() {
    val nav = LocalNav.current
    val p = c
    // 0 手机 / 竖屏，1 PC 宽屏 / 横屏，2 私人 FM 底部按钮
    var tab by remember { mutableIntStateOf(if (Plat.isDesktop) 1 else 0) }
    val isPc = tab == 1
    LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp)) {
        item {
            ChipRow(listOf(if (Plat.isDesktop) "手机 / 侧拉" else "竖屏", if (Plat.isDesktop) "PC 宽屏" else "横屏 / 平板", "私人 FM"), tab) { tab = it }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { when (tab) { 1 -> PcPreview(); 2 -> FmPreview(); else -> PhonePreview() } }
            Spacer(Modifier.height(6.dp))
        }
        if (tab == 2) { fmDockItems(nav); return@LazyColumn }
        PlayerLayout.slots(isPc).forEach { (slot, label) ->
            val ks = if (slot == "hide") PlayerLayout.hidden(isPc) else PlayerLayout.keys(isPc, slot)
            item(key = "$isPc$slot") { Box(Modifier.padding(top = 18.dp, bottom = 6.dp)) { Tag(label.uppercase()) } }
            if (ks.isEmpty()) item(key = "$isPc$slot-e") { T(tr("空"), 13, p.s, modifier = Modifier.padding(vertical = 8.dp)) }
            ks.forEachIndexed { i, k ->
                item(key = "$isPc$slot$k") {
                    val b = PlayerLayout.btn(k)
                    Row(Modifier.fillMaxWidth().height(52.dp).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(26.dp).nbf(1.dp, p.k), contentAlignment = Alignment.Center) { if (k == "like") NIcon(NIcons.heartLine, 14.dp) else T(b.short, 12, p.k, 700) }
                        Spacer(Modifier.width(12.dp))
                        T(b.name, 16, modifier = Modifier.weight(1f))
                        if (slot != "hide") {
                            Box(Modifier.size(40.dp).press { PlayerLayout.shift(isPc, k, -1) }, contentAlignment = Alignment.Center) {
                                NIcon(NIcons.up, 16.dp, if (i > 0) p.k else p.s.copy(alpha = .4f)) }
                            Box(Modifier.size(40.dp).press { PlayerLayout.shift(isPc, k, 1) }, contentAlignment = Alignment.Center) {
                                NIcon(NIcons.down, 16.dp, if (i < ks.size - 1) p.k else p.s.copy(alpha = .4f)) }
                        }
                        LinkBtn("移到…", 13) {
                            nav.sheet = SheetSpec("「${b.name}」放在", null, PlayerLayout.slots(isPc).map { (s, l) ->
                                SheetItem(l, on = s == slot) { PlayerLayout.move(isPc, k, s) }
                            })
                        }
                    }
                }
            }
        }
        item { Box(Modifier.padding(top = 22.dp)) { LinkBtn("恢复默认布局", 14, p.bad) { Undo.offer("已恢复默认布局", undo = PlayerLayout.reset(isPc)) } } }
    }
}

/** 预览里的小方块按钮 */
@Composable private fun Mini(k: String) {
    val p = c
    Box(Modifier.size(18.dp).nbf(1.dp, p.k).background(p.page), contentAlignment = Alignment.Center) { if (k == "like") NIcon(NIcons.heartLine, 11.dp) else T(PlayerLayout.btn(k).short, 9, p.k, 700) }
}
@Composable private fun MiniRow(isPc: Boolean, slot: String) = Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { PlayerLayout.keys(isPc, slot).forEach { Mini(it) } }
@Composable private fun MiniCol(isPc: Boolean, slot: String) = Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { PlayerLayout.keys(isPc, slot).forEach { Mini(it) } }
@Composable private fun Bar(w: Dp, h: Dp = 6.dp, a: Float = .25f) = Box(Modifier.size(w, h).background(c.k.copy(alpha = a)))

@Composable private fun PhonePreview() {
    val p = c
    Column(Modifier.width(170.dp).nbf(2.dp, p.k).padding(8.dp)) {
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) { T("⌄", 11, p.s); Spacer(Modifier.weight(1f)); MiniRow(false, "top") }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(p.k.copy(alpha = .12f)))
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Bar(80.dp, 8.dp, .5f); Spacer(Modifier.height(3.dp)); Bar(50.dp) }; MiniRow(false, "title") }
        Spacer(Modifier.height(8.dp)); Bar(154.dp, 2.dp, .4f); Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { Bar(14.dp, 14.dp); Spacer(Modifier.width(8.dp)); Box(Modifier.size(16.dp).background(p.p))
        Spacer(Modifier.width(8.dp)); Bar(14.dp, 14.dp) }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) { MiniRow(false, "left"); Spacer(Modifier.weight(1f)); MiniRow(false, "right") }
    }
}

@Composable private fun PcPreview() {
    val p = c
    Row(Modifier.width(300.dp).height(190.dp).nbf(2.dp, p.k).padding(8.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.width(18.dp).fillMaxHeight()) { T("⌄", 11, p.s) }
        Column(Modifier.width(84.dp)) {
            Box(Modifier.size(84.dp).background(p.k.copy(alpha = .12f)))
            Spacer(Modifier.height(4.dp))
            Row(Modifier.width(84.dp)) { Column(Modifier.weight(1f)) { Bar(56.dp, 7.dp, .5f); Spacer(Modifier.height(3.dp)); Bar(36.dp) }; MiniCol(true, "info") }
            Spacer(Modifier.height(4.dp)); Bar(84.dp, 2.dp, .4f); Spacer(Modifier.height(4.dp))
            Row(Modifier.width(84.dp), horizontalArrangement = Arrangement.Center) { Bar(10.dp, 10.dp); Spacer(Modifier.width(5.dp)); Box(Modifier.size(12.dp).background(p.p))
            Spacer(Modifier.width(5.dp)); Bar(10.dp, 10.dp) }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.width(84.dp), horizontalArrangement = Arrangement.Center) { MiniRow(true, "bottom") }
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.width(18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { PlayerLayout.keys(true, "side").forEach { Mini(it) } }
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 10.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { Bar(90.dp, 8.dp, .55f)
        repeat(6) { Bar((70 - it * 6).dp, 6.dp, .2f) } }
    }
}

// ======================= 设置 → 播放页 → 播放页按钮 → 私人 FM =======================
/** 私人 FM 底部按钮：上面是底栏里的（可上下挪、可拿掉，播放键拿不掉），下面是没放进去的（点「加到底栏」） */
private fun androidx.compose.foundation.lazy.LazyListScope.fmDockItems(nav: Nav) {
    val shown = FmDockLayout.shown()
    val hidden = FmDockLayout.hidden()
    item(key = "fm-shown") { Box(Modifier.padding(top = 18.dp, bottom = 6.dp)) { Tag(tr("底部按钮").uppercase() + "  ${shown.size}/${FmDockLayout.MAX}") } }
    shown.forEachIndexed { i, k ->
        item(key = "fm-s-$k") {
            val p = c
            FmDockRow(k) {
                Box(Modifier.size(40.dp).press { FmDockLayout.shift(k, -1) }, contentAlignment = Alignment.Center) { NIcon(NIcons.up, 16.dp, if (i > 0) p.k else p.s.copy(alpha = .4f)) }
                Box(Modifier.size(40.dp).press { FmDockLayout.shift(k, 1) }, contentAlignment = Alignment.Center) { NIcon(NIcons.down, 16.dp, if (i < shown.size - 1) p.k else p.s.copy(alpha = .4f)) }
                if (k == "play") T(tr("必选"), 13, p.s, modifier = Modifier.padding(horizontal = 8.dp))
                else LinkBtn("拿掉", 13) { FmDockLayout.remove(k) }
            }
        }
    }
    item(key = "fm-hidden") { Box(Modifier.padding(top = 18.dp, bottom = 6.dp)) { Tag(tr("不显示").uppercase()) } }
    if (hidden.isEmpty()) item(key = "fm-h-e") { T(tr("空"), 13, c.s, modifier = Modifier.padding(vertical = 8.dp)) }
    hidden.forEach { k ->
        item(key = "fm-h-$k") {
            FmDockRow(k) { LinkBtn("加到底栏", 13) { if (!FmDockLayout.add(k)) nav.toast = tr("底部最多放 5 个按钮") } }
        }
    }
    item(key = "fm-note") { T(tr("「喜欢」放进底栏后，歌名右边的喜欢键就不显示了"), 13, c.s, modifier = Modifier.padding(top = 14.dp)) }
    item(key = "fm-reset") { Box(Modifier.padding(top = 22.dp)) { LinkBtn("恢复默认布局", 14, c.bad) { Undo.offer("已恢复默认布局", undo = FmDockLayout.reset()) } } }
}

@Composable private fun FmDockRow(k: String, actions: @Composable RowScope.() -> Unit) {
    val b = FmDockLayout.btn(k)
    Row(Modifier.fillMaxWidth().height(52.dp).bottomLine(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).nbf(1.dp, c.k), contentAlignment = Alignment.Center) { NIcon(b.icon, 14.dp) }
        Spacer(Modifier.width(12.dp))
        T(tr(b.name), 16, modifier = Modifier.weight(1f))
        actions()
    }
}

/** 预览：一块封面、歌名、进度，底下按顺序排的按钮，播放键是主色块 */
@Composable private fun FmPreview() {
    val p = c
    Column(Modifier.width(170.dp).nbf(2.dp, p.k).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Bar(30.dp, 6.dp, .5f); Spacer(Modifier.width(4.dp)); Box(Modifier.size(5.dp).background(p.bad)) }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth(.86f).aspectRatio(1f).background(p.k.copy(alpha = .12f)))
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Bar(80.dp, 8.dp, .5f); Spacer(Modifier.height(3.dp)); Bar(50.dp) }
            if (FmDockLayout.titleHeart) Box(Modifier.size(16.dp).nbf(1.dp, p.k), contentAlignment = Alignment.Center) { NIcon(NIcons.heartLine, 10.dp) }
        }
        Spacer(Modifier.height(8.dp)); Bar(154.dp, 2.dp, .4f); Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            FmDockLayout.shown().forEach { k ->
                if (k == "play") Box(Modifier.weight(1.5f).fillMaxHeight().background(p.p), contentAlignment = Alignment.Center) { NIcon(NIcons.play, 11.dp, Color.White) }
                else Box(Modifier.weight(1f).fillMaxHeight().nbf(1.dp, p.k), contentAlignment = Alignment.Center) { NIcon(FmDockLayout.btn(k).icon, 11.dp) }
            }
        }
    }
}
