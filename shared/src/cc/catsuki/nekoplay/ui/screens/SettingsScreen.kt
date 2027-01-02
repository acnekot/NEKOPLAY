package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.catsuki.nekoplay.ui.settings.dirSheet
import cc.catsuki.nekoplay.ui.settings.menu
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 底部细线 */
@Composable fun SettingsPage(sec: String? = null) {
    val nav = LocalNav.current
    val prof by Store.profile.collectAsState()
    val prefs = remember { Plat.prefs("ui") }
    var cacheSize by remember { mutableStateOf(0L) }
    LaunchedEffect(nav.sheet) { cacheSize = withContext(Dispatchers.IO) { Engine.cacheBytes() } }
    var mem by remember { mutableStateOf("") }
    var analysis by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { while (isActive) { mem = withContext(Dispatchers.IO) { Plat.impl.memInfo() }; delay(2000) } }
    val sysDark = androidx.compose.foundation.isSystemInDarkTheme()
    val p = c
    LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp)) {
      when (sec) {
       null -> {
        item { Group("ACCOUNT") }
        item {
            Row(Modifier.fillMaxWidth().bottomLine(p.k, 2.dp).press { prof?.let { nav.push(Page.User(it.uid, it.name)) } }.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(54.dp, 24); Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) { T(prof?.name ?: tr("本地用户"), 20, w = 800)
                T(if (prof == null) "LOCAL ACCOUNT" else (Plugins.main()?.name ?: "").uppercase(), 11, p.s, mono = true, ls = .08f) }
                if (prof != null) NIcon(NIcons.chevronRight, 16.dp, p.s)
            }
        }
        // 每个能登录的插件一行；首页来源（主插件）的账号就是上面这个
        if (Plugins.enabledSources.isEmpty()) item { NavRow("还没有音源插件", "本体只带本地播放；到「插件」导入音源插件或功能插件脚本", null) { nav.push(Page.PluginMgr) } }
        Plugins.enabledSources.filter { it.has("account") || it.canLogin }.forEach { s ->
            item(key = "acc" + s.id) {
                val acc by PluginStore.accounts.collectAsState()
                val stale by PluginStore.stale.collectAsState()
                val name = acc[s.id]
                val retryHint = if (s.id in stale) " · " + tr("刚才没连上，稍后自动重试") else ""
                val isMain = s.id == Plugins.main()?.id
                // 和其他设置行同一套尺寸：一行标题，登录状态（账号名）放右边，不再加说明小字
                Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = RowSz.MIN_H).bottomLine().padding(vertical = RowSz.PAD_V), verticalAlignment = Alignment.CenterVertically) {
                    TitleValue(s.name + if (isMain) " · " + tr("主账号") else "", if (name == null) tr("未登录") else name + retryHint, Modifier.weight(1f).padding(end = 10.dp))
                    if (name == null) { if (s.canLogin) LinkBtn("登录", 14) { nav.push(Page.PluginLogin(s.id)) } }
                    else LinkBtn("退出登录", 14, p.bad) { confirmLogout(nav, s.name) { if (isMain) Store.logout() else PluginStore.logout(s.id) } }
                }
            }
        }
        // 分类入口：左边一个线条图标 + 标题，不放说明小字；数量和状态放右边
        item { Group("INTERFACE") }
        item { SecRow("外观", NIcons.palette) { nav.push(Page.SetSub("look")) } }
        item { SecRow("首页与曲库", NIcons.layout) { nav.push(Page.SetSub("home")) } }
        item { SecRow("播放页", NIcons.disc) { nav.push(Page.SetSub("layout")) } }
        item { SecRow("歌词", NIcons.lyric) { nav.push(Page.SetSub("lyric")) } }
        // 语言单独一行，右边显示当前语言
        item {
            NavRow("语言", null, I18n.currentLabel, icon = NIcons.globe, pick = true) {
                nav.sheet = SheetSpec("选择语言", null, I18n.options.map { opt ->
                    SheetItem(I18n.optionLabel(opt), on = opt.code == I18n.code) {
                        I18n.set(opt.code)
                        nav.toast = "已切换语言：${I18n.currentLabel}"
                    }
                })
            }
        }
        item { Group("PLAYBACK") }
        item { SecRow("播放", NIcons.headphones) { nav.push(Page.SetSub("play")) } }
        item { SecRow("存储与下载", NIcons.drive) { nav.push(Page.SetSub("storage")) } }
        item { Group("EXTENSIONS") }
        item {
            val pl by Plugins.list.collectAsState()
            NavRow("插件", null, if (pl.isEmpty()) null else "${pl.count { Plugins.on(it.id) }}/${pl.size}", icon = NIcons.puzzle) { nav.push(Page.PluginMgr) }
        }
        item {
            val allPlugs by Plugins.list.collectAsState()
            val rev = Plugins.rev
            val extAll = remember(allPlugs, rev) { Plugins.features }
            val on = Features.list.count { Features.on(it.id) } + extAll.count { Plugins.on(it.id) }
            NavRow("功能管理", null, "$on/${Features.list.size + extAll.size}", icon = NIcons.sliders) { nav.push(Page.Feats) }
        }
        item {
            // 插件装上、更新后可能多出或少掉条目
            Plugins.rev
            labsCount()?.let { (on, all) -> NavRow("尝鲜功能", null, "$on/$all", icon = NIcons.flask) { nav.push(Page.SetSub("labs")) } }
        }
        item { Group("SYSTEM") }
        if (Plat.isDesktop) item { SecRow("桌面", NIcons.monitor) { nav.push(Page.SetSub("desktop")) } }
        item { SecRow("数据与同步", NIcons.database) { nav.push(Page.SetSub("data")) } }
        item { SecRow("高级", NIcons.chip) { nav.push(Page.SetSub("adv")) } }
        item { NavRow("软件更新", null, updRowValue(), icon = NIcons.download) { nav.push(Page.SetSub("update")) } }
        item { NavRow("关于", null, APP_VERSION, icon = NIcons.info) { nav.push(Page.SetSub("about")) } }
       }
       "look" -> settingsLookSection(nav, p, sysDark)
       "home" -> settingsHomeSection(nav)
       "layout" -> settingsPlayerSection(nav, p)
       "lyric" -> settingsLyricSection(nav, p)
       "desklyric" -> deskLyricSettings(p)
       // 外观、播放里收进下一层的细调：背景色的色相和 Hex、取色算法和浓淡、通知栏按钮的增删和顺序
       "bgcolor" -> item { BgColorSettings() }
       "monet" -> item { MonetSettings() }
       "notify" -> item { NotifyButtonsSetting() }
       "play" -> {
        item { Group(tr("音质")) }
        item { NavRow(if (Plat.isDesktop) "音质" else "Wi-Fi 音质", "在线播放的档位，拿不到时自动降一档", AudioQuality.name(Engine.quality), pick = true) { qualitySheet(nav) } }
        if (!Plat.isDesktop) item { NavRow("流量音质", "用手机流量时换成这个档位", if (Engine.qualityCell < 0) "同 Wi-Fi" else AudioQuality.name(Engine.qualityCell), pick = true) { cellQualitySheet(nav) } }
        if (UsbExclusive.available) item { NavRow("独占 USB 通道", null, if (UsbExclusive.on) "开" else "关", pick = true) { usbExclusiveSheet(nav) } }
        item { Group(tr("音效")) }
        item { NavRow("音量均衡", "播放不同歌曲与播客时自动平衡响度", if (VolumeNorm.anyOn) "开" else "关") { nav.push(Page.VolumeNorm) } }
        if (Features.on("fx")) item { NavRow("效果器", "10 段均衡器、低音增强、环绕、响度", if (FxStore.fx.on) FxStore.fx.preset else "关") { nav.push(Page.Effects) } }
        if (Features.on("vst")) Plat.impl.vst?.let { v ->
            item { NavRow("VST 插件 (Beta)", "实验性：加载 VST3 / VST2 音效与可视化仪（如 MiniMeters），支持置顶浮窗",
                if (v.enabled) "${v.chain.size} 个运行中" else if (v.chain.isNotEmpty()) "已停用（${v.chain.size}）" else "关") { nav.push(Page.Vst) } }
        }
        item { Group(tr("切歌")) }
        item {
            val ms = listOf(0, 150, 300, 800)
            SetLine("淡入淡出", "暂停、继续和切歌时音量渐变") {
                ChipRow(listOf("关", "短", "中", "长").map { tr(it) }, ms.indexOf(Engine.fadeMs).coerceAtLeast(0)) { Engine.setFade(ms[it]) }
            }
        }
        item { SwitchRow("无缝播放", "快播完时提前把下一首接上，歌和歌之间不会断一下（现场专辑、连续曲目）", Engine.gapless) { Engine.changeGapless(it) } }
        if (cc.catsuki.nekoplay.mix.MixPlanner.supported) item {
            val m = cc.catsuki.nekoplay.mix.MixPlanner
            NavRow("混音过渡", "像 DJ 一样把整个歌单接起来：对齐节拍、交换低音；可以逐段调", if (m.on) m.style.preset.label else "关") { nav.push(Page.Mix()) }
        }
        item { SwitchRow("上一首直接切歌", null, Engine.prevSkipsDirect) { Engine.changePrevSkipsDirect(it) } }
        item { Group(tr("控制")) }
        item { SwitchRow("耳机线控切歌", "单击播放 / 暂停，双击下一首，三击上一首（支持有线与蓝牙耳机）", HeadsetControl.isEnabled) { HeadsetControl.updateEnabled(it) } }
        if (Plat.impl.notifyButtons) item {
            val chosen by NotifyButtons.chosen.collectAsState()
            NavRow("通知栏媒体按钮", null, if (chosen.isEmpty()) "默认" else "${chosen.size} 个") { nav.push(Page.SetSub("notify")) }
        }
        if (MeterBar.available) {
            item { Group(tr("音频仪表")) }
            item { NavRow("音频仪表", "频谱、波形、相位、示波器、响度、瀑布频谱（由仪表插件提供）", MeterBar.current()?.title) { nav.push(Page.Meters) } }
            // 仪表在哪显示和仪表本身放在一起：电脑是桌面仪表条，手机是播放页仪表带和迷你条波形
            if (Plat.isDesktop) item { SwitchRow("桌面仪表条", "吸附在屏幕上 / 下边缘置顶显示；拖分隔线调宽度，右键切换布局和吸附位置", MeterBar.visible) { MeterBar.show(it) } }
            else {
                item { SwitchRow("播放页仪表带", "封面下面一条，左右滑切换仪表，点一下打开全屏仪表", MeterBar.strip) { MeterBar.showStrip(it) } }
                item { SwitchRow("迷你播放条波形", "底部播放条上显示一条细波形", MeterBar.miniWave) { MeterBar.showMiniWave(it) } }
            }
        }
       }
       "storage" -> {
        if (Features.on("dl") || Features.on("local")) {
            item { Group(tr("歌曲文件")) }
            // 下载的和本机扫到的在同一页（全部 / 下载 / 本机），只留一行
            item { NavRow("本地音乐", "下载的歌和手机 / 电脑里的歌", "${localCount()} 首") { nav.push(Page.Local) } }
        }
        if (Features.on("dl")) item { NavRow("下载位置", "新下载的歌放在哪个文件夹；已经下载的不会移动", Downloads.dir.absolutePath.let { if (it.length > 28) "…" + it.takeLast(27) else it }, pick = true) { dirSheet(nav) } }
        if (Features.on("dl")) item { NavRow("边听边存", "播放时自动保存已缓存的歌曲到本地", if (ListenSave.anyOn) "开" else "关") { nav.push(Page.ListenSave) } }
        item { Group(tr("占用空间")) }
        item { NavRow("存储空间管理", "查看缓存与下载占用的空间，一键清理", null) { nav.push(Page.StorageMgr) } }
        item {
            ActRow("播放缓存", "听过的歌存在本地，再听不用重新下载（上限 1GB）", "%.0f MB".format(cacheSize / 1048576.0), "清空") {
                nav.sheet = SheetSpec("播放缓存", null, listOf(SheetItem("清空播放缓存", danger = true) {
                    scope.launch { withContext(Dispatchers.IO) { Engine.clearCache() }; cacheSize = 0; nav.toast = "已清空播放缓存" }
                }))
            }
        }
        item { ImageCacheRow(nav) }
       }
       "desktop" -> {
        item { Group(tr("窗口")) }
        item {
            SwitchRow("始终使用手机布局", "开启后手机界面居中显示，关闭后按窗口宽度自动切换手机和电脑布局", UiPref.desktopPhoneLayout) {
                UiPref.desktopPhoneLayout = it
                UiPref.save()
            }
        }
        item { SwitchRow("关闭窗口后继续播放", "关闭窗口时缩到系统托盘继续播放；托盘图标可以播放 / 暂停、切歌、退出", UiPref.tray) { UiPref.tray = it; UiPref.save() } }
        if (UiPref.isMac) item { SwitchRow("窗口圆角", "使用 macOS 原生不透明圆角窗口与系统阴影（关掉后为直角无边框窗口，重启后生效）", UiPref.round) { UiPref.round = it; UiPref.save(); nav.toast = "重启后生效" } }
        if (UiPref.isMac) {
            item {
                SwitchRow("红绿灯窗口按钮", "将右上角的最小化 / 最大化 / 关闭替换为 macOS 风格的左上角红黄绿三键（即时生效）", UiPref.macTrafficLights) {
                    UiPref.macTrafficLights = it; UiPref.save()
                }
            }
        }
        if (Features.on("side")) item { Group(tr("侧拉模式")) }
        if (Features.on("side")) item { NavRow("侧拉模式", "窗口变成手机宽度贴在屏幕边上，鼠标离开就收起；也可以右键左上角 NEKOPLAY 进入", if (SidePref.active != 0) "使用中" else null, pick = true) { SidePref.menu(nav) } }
        if (Features.on("side")) item {
            SetLine("侧拉宽度", "侧拉模式下窗口的宽度") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { NSlider(SidePref.width.toFloat(), 360f..560f, onDone = { SidePref.save() }) { SidePref.width = it.toInt() } }
                    Spacer(Modifier.width(10.dp)); T("${SidePref.width}", 14, p.p, 700, mono = true)
                }
            }
        }
        item { Group(tr("其他")) }
        item { NavRow("快捷键", "播放、切歌、音量等键盘操作", "${Keys.HELP.size} 个") { nav.push(Page.KeyMap) } }
        if (Features.on("discord")) item {
            SwitchRow("Discord 状态", "在 Discord 上显示正在听的歌（需要打开 Discord 客户端）" + if (DiscordPref.status.isNotEmpty()) " · ${DiscordPref.status}" else "", DiscordPref.on) { DiscordPref.on = it
            DiscordPref.save() } }
        if (Features.on("discord") && DiscordPref.on) item {
            SetLine("Discord Client ID", "在 discord.com/developers 新建一个应用（名字会显示成「正在听 xxx」），把 Application ID 填这里") {
                Box(Modifier.fieldBox(), contentAlignment = Alignment.CenterStart) {
                    if (DiscordPref.clientId.isEmpty()) T("Application ID", 13, p.s, mono = true)
                    BasicTextField(DiscordPref.clientId, { DiscordPref.clientId = it.filter { ch -> ch.isDigit() }; DiscordPref.save() }, Modifier.fillMaxWidth(), singleLine = true,
                        textStyle = TextStyle(color = p.k, fontSize = Fs.SUB.sp, fontFamily = Mono), cursorBrush = SolidColor(p.p))
                }
            }
        }
       }
       "data" -> {
        item { NavRow("备份 / 导入", "导出配置文件、从文件或剪贴板导入" + if (Features.on("webdav")) "，或备份到 WebDAV 网盘" else "",
            if (Backup.last > 0) java.text.SimpleDateFormat("MM-dd").format(java.util.Date(Backup.last)) else null) { nav.push(Page.Backup) } }
        item { NavRow("跨端续播", "在不同设备间同步播放进度并一键续播", if (CrossResume.configured) "已配置" else null) { nav.push(Page.CrossResume) } }
        if (Features.on("stats")) item { NavRow("听歌统计", "本机的播放次数和时长", null) { nav.push(Page.Stats) } }
       }
       "labs" -> settingsLabsSection(nav)
       "adv" -> settingsAdvSection(nav, p, prefs, scope, mem, analysis) { analysis = it }
       "about" -> settingsAboutSection(nav, p)
       "update" -> settingsUpdateSection(nav, scope)
      }
      if (sec != null) pluginSettingsSection(sec, p, nav)
    }
}

/** 设置首页的分类入口 */
@Composable internal fun SecRow(title: String, icon: String, onClick: () -> Unit) = NavRow(title, null, null, icon = icon, onClick = onClick)

@Composable internal fun Group(tag: String) = Box(Modifier.padding(top = 22.dp, bottom = 8.dp)) { Tag(tag) }

/**
 * 设置行的说明小字默认不显示（设置页只留标题，排版更齐）；新手向导、识曲页这类需要解释的地方用
 * [ShowRowSubs] 包起来再显示。说明文字留在调用处，没删
 */
val LocalRowSubs = staticCompositionLocalOf { false }

@Composable fun ShowRowSubs(content: @Composable () -> Unit) = CompositionLocalProvider(LocalRowSubs provides true, content = content)

/** 设置行统一的尺寸：最小高度、上下留白、图标和标题的间距、右侧值和箭头的间距 */
internal object RowSz {
    val MIN_H = 56.dp
    val PAD_V = 8.dp
    val ICON = 20.dp
    val ICON_GAP = 14.dp
    val VALUE_GAP = 12.dp
    val VALUE_MAX = 220.dp
    /** 标题最多占一行宽度的这个比例，剩下的给右边的值 */
    const val TITLE_SHARE = .6f
}

/**
 * 设置行的「标题 + 右边的值」：标题按自己的宽度放完整（最多占 [RowSz.TITLE_SHARE]，再长才换行），
 * 值用剩下的宽度靠右放，放不下就换行，不截成省略号。
 * 关于页用 [WholeTitleValue]：放不下就把值挪到标题下面，不从内容中间换行。
 * 以前是标题 weight(1f) + 值限宽 220，值一长或右边再有按钮，标题就被压成「内存…」
 */
@Composable internal fun TitleValue(title: String, value: String?, modifier: Modifier = Modifier, valueColor: Color = c.s, titleColor: Color = c.k) =
    androidx.compose.ui.layout.Layout({
        T(title, 16, titleColor, lines = 2)
        if (!value.isNullOrEmpty()) T(value, 13, valueColor, lines = 4, lh = 1.4f, align = androidx.compose.ui.text.style.TextAlign.End)
    }, modifier) { ms, cs ->
        val gap = RowSz.VALUE_GAP.roundToPx()
        val w = if (cs.hasBoundedWidth) cs.maxWidth else ms.sumOf { it.maxIntrinsicWidth(Int.MAX_VALUE) } + gap
        // 值短的时候标题可以多占；值长的时候标题至少保住 TITLE_SHARE
        val tMax = if (ms.size > 1) {
            minOf(ms[0].maxIntrinsicWidth(Int.MAX_VALUE), maxOf((w * RowSz.TITLE_SHARE).toInt(), w - gap - ms[1].maxIntrinsicWidth(Int.MAX_VALUE)))
        } else w
        val tp = ms[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = tMax.coerceAtLeast(0)))
        val vp = ms.getOrNull(1)?.measure(androidx.compose.ui.unit.Constraints(maxWidth = (w - tp.width - gap).coerceAtLeast(0)))
        val h = maxOf(tp.height, vp?.height ?: 0).coerceAtLeast(cs.minHeight)
        layout(w, h) {
            tp.place(0, (h - tp.height) / 2)
            vp?.place(w - vp.width, (h - vp.height) / 2)
        }
    }

@Composable fun SwitchRow(title: String, sub: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = RowSz.MIN_H).cascadeEnter().originRippleItem().switchRow(on, enabled, Hov.ROW, onChange).bottomLine().padding(vertical = RowSz.PAD_V),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) { T(tr(title), 16, if (enabled) c.k else c.s, lines = 2); if (sub != null && LocalRowSubs.current) T(tr(sub), 13, c.s, lh = 1.4f, lines = 3) }
        Spacer(Modifier.width(RowSz.VALUE_GAP))
        Box(Modifier.graphicsAlpha(if (enabled) 1f else .45f)) { NSwitch(on) { if (enabled) onChange(it) } }
    }

private fun Modifier.graphicsAlpha(a: Float) = this.graphicsLayer { alpha = a }

/** 点了进下一页的行，行尾是 ›；[pick] 为真时点了弹出选择，行尾是 ▾。马上执行的动作用 [ActRow] */
@Composable internal fun NavRow(title: String, sub: String?, value: String?, clickable: Boolean = true, icon: String? = null, pick: Boolean = false, whole: Boolean = false, onClick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = RowSz.MIN_H).cascadeEnter().originRippleItem()
            .then(if (clickable) Modifier.press(hover = Hov.ROW, onClick = onClick) else Modifier).bottomLine().padding(vertical = RowSz.PAD_V),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 图标跟标题同色，跟着深浅色主题和皮肤的文字色走
        if (icon != null) { NIcon(icon, RowSz.ICON, c.k); Spacer(Modifier.width(RowSz.ICON_GAP)) }
        Column(Modifier.weight(1f)) {
            if (whole) WholeTitleValue(tr(title), value?.let { trKnown(it) }) else TitleValue(tr(title), value?.let { trKnown(it) })
            if (sub != null && LocalRowSubs.current) T(tr(sub), 13, c.s, lh = 1.4f, lines = 3)
        }
        if (clickable) { Spacer(Modifier.width(6.dp)); NIcon(if (pick) NIcons.chevronDown else NIcons.chevronRight, 16.dp, c.s) }
    }

/** 点了马上执行的行：动作放在行尾的小按钮上（[act] 是按钮上的字），整行不能点，也不带 ›；[danger] 是删东西的 */
@Composable internal fun ActRow(title: String, sub: String?, value: String?, act: String, icon: String? = null, danger: Boolean = false, whole: Boolean = false, onClick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = RowSz.MIN_H).cascadeEnter().originRippleItem().bottomLine().padding(vertical = RowSz.PAD_V),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { NIcon(icon, RowSz.ICON, c.k); Spacer(Modifier.width(RowSz.ICON_GAP)) }
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            if (whole) WholeTitleValue(tr(title), value?.let { trKnown(it) }) else TitleValue(tr(title), value?.let { trKnown(it) })
            if (sub != null && LocalRowSubs.current) T(tr(sub), 13, c.s, lh = 1.4f, lines = 3)
        }
        SmallBtn(act, color = if (danger) c.bad else c.k, line = true, onClick = onClick)
    }

/** 二维码画成 ImageBitmap（两端通用） */
fun qrBitmap(text: String): androidx.compose.ui.graphics.ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 440, 440)
    val b = androidx.compose.ui.graphics.ImageBitmap(m.width, m.height)
    val cv = androidx.compose.ui.graphics.Canvas(b)
    val white = androidx.compose.ui.graphics.Paint().apply { color = Color.White }
    val black = androidx.compose.ui.graphics.Paint().apply { color = Color.Black }
    cv.drawRect(0f, 0f, m.width.toFloat(), m.height.toFloat(), white)
    for (x in 0 until m.width) for (y in 0 until m.height) if (m[x, y]) cv.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, black)
    return b
}

/** 可选布局：继续收听和每日推荐各占一半（窄屏时上下排） */
/** 退出登录前再确认一次 */
fun confirmLogout(nav: Nav, name: String, run: () -> Unit) {
    nav.sheet = SheetSpec("退出$name？", "退出后要重新登录才能看到这个账号的歌单和「我喜欢」", listOf(SheetItem("退出登录", danger = true) { run(); nav.toast = "已退出$name" }))
}
