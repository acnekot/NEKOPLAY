package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 设置二级页分组（外观 / 歌词 / 高级 / 关于）拆分，保持 SettingsScreen 简洁可维护 */
internal fun LazyListScope.settingsLookSection(nav: Nav, p: Pal, sysDark: Boolean) {
    item { Group(tr("主题与颜色")) }
    // 外观主题放最上面：主页布局、底栏、迷你条、播放页和配色整套换
    item { SetLine("外观主题", null) { AppThemeBlocks() } }
    // 原来是「跟随系统」「深色模式」两个开关管同一个设置，合成一行三选一
    item {
        val sub = when {
            SkinStore.activePal() != null -> "当前主题自带配色，切回默认主题后生效"
            ThemePref.mode == 0 -> if (sysDark) "跟随系统，现在是深色" else "跟随系统，现在是浅色"
            else -> "界面用浅色还是深色"
        }
        SetLine("深色模式", sub) { ChipRow(listOf("跟随系统", "浅色", "深色").map { tr(it) }, ThemePref.mode.coerceIn(0, 2)) { ThemePref.set(it) } }
    }
    // 这一页只放一排色块；带名字的卡片、制作和导入导出点标题进皮肤工坊
    item { SkinRow(nav) }
    if (Features.on("monet")) item { MonetRow(nav) }

    item { Group(tr("背景")) }
    // 自定义背景总开关：背景色和背景图片一起开关，关掉时设过的值留着
    item { SwitchRow("自定义背景", null, CustomBg.on) { CustomBg.set(it) } }
    if (CustomBg.on) item { BgColorRow(nav) }
    if (Features.on("bg") && CustomBg.on) item { NavRow("背景图片", "选一张图片，可调模糊、透明度、位置和大小", if (Bg.on) "已设置" else "未设置") { nav.push(Page.Background) } }
    if (Features.on("bg") && Bg.on) item {
        SetLine("栏位不透明度", "有自定义背景时，侧边栏、顶栏、播放条的不透明度") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(UiPref.barAlpha, 0f..1f, onDone = { UiPref.save() }) { UiPref.barAlpha = it } }
                Spacer(Modifier.width(10.dp)); T("%.0f%%".format(UiPref.barAlpha * 100), 14, p.p, 700, mono = true)
            }
        }
    }

    item { Group(tr("字体与大小")) }
    item { FontSettings() }
    item {
        var draft by remember { mutableIntStateOf(UiPref.scale) }
        LaunchedEffect(UiPref.scale) { if (UiScalePreview.liveUserScale == null) draft = UiPref.scale }
        DisposableEffect(Unit) { onDispose { UiScalePreview.liveUserScale = null } }
        SetLine("界面缩放", "拖动实时预览界面缩放，松手无感切回原生清晰渲染；小屏手机调小能看到更多内容") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    NSlider(
                        draft.toFloat(),
                        60f..150f,
                        stableDrag = true,
                        onDone = {
                            UiPref.scale = draft
                            UiPref.save()
                            UiScalePreview.liveUserScale = null
                        },
                    ) { raw ->
                        val snapped = raw.roundToInt().let { if (it in 98..102) 100 else it }.coerceIn(60, 150)
                        if (snapped != draft) {
                            draft = snapped
                            UiScalePreview.liveUserScale = snapped / 100f
                        }
                    }
                }
                Spacer(Modifier.width(10.dp)); T("$draft%", 14, p.p, 700, mono = true)
                if (draft != 100) { Spacer(Modifier.width(8.dp)); T(tr("重置"), 13, p.s, modifier = Modifier.press { draft = 100; UiScalePreview.liveUserScale = null; UiPref.scale = 100
                UiPref.save() }) }
            }
        }
    }
    if (Plat.isDesktop) item { SwitchRow("自适应大小", "按窗口宽度自动微调界面比例（以 1280 宽为基准），拖大窗口更饱满、缩窄更紧凑", UiPref.autoScale) { UiPref.autoScale = it; UiPref.save() } }
    if (Plat.isDesktop) item { SetLine("留白", null) { ChipRow(Room.NAMES.map { tr(it) }, UiPref.room) { UiPref.room = it; UiPref.save() } } }

    if (Features.on("motion")) {
        item { Group(tr("动效")) }
        item { NavRow("动效", "简单配置 / 高级曲线与外置动效插件", "${AnimStyle.activeLabel} · ${Anim.labels[Anim.level]}") { nav.push(Page.Tuning) } }
    }
}

internal fun LazyListScope.settingsLyricSection(nav: Nav, p: Pal) {
    item { Group(tr("歌词页")) }
    item {
        val copy = rememberCopy()
        SetLine("歌词滚动样式", "选择内置滚动风格（含 580ms 平滑跟进与逐字浮光效果），或通过 JSON 导入 / 导出自定义样式") {
            LyricStyleLane()
            if (LyricPref.customName.isNotBlank()) T("${tr("当前导入样式：")}${LyricPref.customName}", 12, p.p, mono = true, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmallBtn("导出样式 JSON", hit = false) { copy(LyricPref.exportJson(), "歌词样式 JSON") }
                SmallBtn("导入样式 JSON", hit = false) {
                    nav.input = InputSpec("导入歌词样式", "粘贴导出的歌词样式 JSON（支持 style / size / align / gap / scrollMs / staggerMs / activeScale / accentBar 等字段）") { raw ->
                        val name = runCatching { LyricPref.importJson(raw) }.getOrElse { nav.toast = "样式 JSON 格式有误：${it.message}"; return@InputSpec }
                        nav.toast = "已应用歌词样式：$name"
                    }
                }
            }
        }
    }
    item {
        SetLine("当前句位置", "正在唱的那一句停在哪：顶部、第二行（上面保留上一句）、偏上或居中。单独生效，换滚动样式不会改它") {
            ChipRow(LyricPref.ANCHORS.map { tr(it) }, LyricPref.anchor) { LyricPref.changeAnchor(it) }
        }
    }
    item { SetLine("歌词对齐", "左对齐或居中排版") { ChipRow(LyricPref.ALIGNS.map { tr(it) }, LyricPref.align) { LyricPref.changeAlign(it) } } }
    item { SwitchRow("当前句指示条", "在当前演唱句左侧显示主题色竖条（Hydrogen 风格默认开启）", LyricPref.accentBar) { LyricPref.accentBar = it; LyricPref.save() } }
    item {
        SetLine("歌词字号", "歌词页、播放页右栏") {
            T(LYRIC_DEMO_ORIG, LyricPref.size.toFloat(), p.k, 800)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(LyricPref.size.toFloat(), 16f..40f, onDone = { LyricPref.set(LyricPref.size) }) { LyricPref.size = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${LyricPref.size}", 14, p.p, 700, mono = true)
            }
        }
    }
    item {
        SetLine("歌词翻译字号", "只改译文，原文大小不变；拖到最左边是默认大小") {
            T(LYRIC_DEMO_ORIG, LyricPref.size.toFloat(), p.k, 800)
            T(tr("至今仍在头顶旋转闪耀"), LyricPref.trSp(Fs.SUB.toFloat()), p.s, modifier = Modifier.padding(top = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    val v = if (LyricPref.trSize > 0) LyricPref.trSize.toFloat() else LyricPref.TR_MIN - 1f
                    NSlider(v, (LyricPref.TR_MIN - 1f)..LyricPref.TR_MAX.toFloat(), onDone = { LyricPref.save() }) {
                        LyricPref.trSize = it.toInt().let { v -> if (v < LyricPref.TR_MIN) 0 else v } }
                }
                Spacer(Modifier.width(10.dp)); T(if (LyricPref.trSize > 0) "${LyricPref.trSize}" else "默认", 14, p.p, 700, mono = true)
            }
        }
    }
    item { SwitchRow("逐字高亮", "有逐字歌词的歌，当前句一个字一个字亮起来", UiPref.karaoke) { UiPref.karaoke = it; UiPref.save() } }
    item { SwitchRow("远处歌词模糊", "离当前句较远的行轻微模糊（更有层次，略耗性能）", UiPref.lyricBlur) { UiPref.lyricBlur = it; UiPref.save() } }
    item { SwitchRow("歌词页自动隐藏控件", "播放时几秒没碰就淡出进度条和播放键，点一下或动一下鼠标回来", UiPref.lyricAutoHide) { UiPref.lyricAutoHide = it; UiPref.save() } }
    if (Features.on("desk") || (!Plat.isDesktop && Features.on("notify")) || Plat.impl.supportsTaskbarLyric) item { Group(tr("其他地方的歌词")) }
    if (!Plat.isDesktop && Features.on("notify")) item { SwitchRow("通知栏歌词", "播放通知里显示当前这句歌词；也会发送状态栏歌词（魅族协议，配合状态栏歌词模块）", DeskLyric.notify) { DeskLyric.notify = it; DeskLyric.save() } }
    if (Features.on("desk")) item {
        val toggle = rememberDeskToggle(nav)
        val desc = when {
            Plat.isDesktop -> "置顶的悬浮歌词窗：鼠标移上去可以切歌、调字号、锁定；托盘菜单也能开关"
            Plat.impl.name == "ios" -> "通过系统画中画浮窗显示歌词，切到主屏幕或其他应用后继续更新"
            else -> "在其他应用上层显示歌词：点一下出现控制条，上下拖动换位置；需要「显示在其他应用上层」权限"
        }
        SwitchRow("桌面歌词", desc, DeskLyric.on) { toggle(it) }
    }
    if (Features.on("desk") && DeskLyric.on) item {
        val style = PluginExtV4.deskLyricOverlays().firstOrNull { it.fullKey == DeskLyric.styleKey }?.title ?: tr("NEKOPLAY 经典")
        val own = Plat.impl.deskLyric?.ownWindow != false
        NavRow("桌面歌词设置", if (own) "样式、窗口外观、锁定与位置，以及插件样式的选项" else null, style.takeIf { own }) { nav.push(Page.SetSub("desklyric")) }
    }
    if (Plat.impl.supportsTaskbarLyric) {
        item {
            TaskbarLyric.ensureLoaded()
            SwitchRow(
                if (UiPref.isMac) "菜单栏歌词" else "任务栏歌词",
                "在系统顶部菜单栏 / 任务栏显示实时歌词，鼠标移上去自动切换为播控按钮",
                TaskbarLyric.on,
            ) {
                TaskbarLyric.updateOn(it)
            }
        }
        if (TaskbarLyric.on) {
            item {
                NavRow("任务栏歌词设置", "最大宽度、悬停播控、超长句滚动与译文显示", "${TaskbarLyric.maxWidth}pt") {
                    nav.push(Page.TaskbarLyric)
                }
            }
        }
    }
}

/** 图片缓存（封面、头像）：和播放缓存放在一起，清空时内存里的那份也一起清掉 */
@Composable internal fun ImageCacheRow(nav: Nav) {
    val loader = coil3.SingletonImageLoader.get(coil3.compose.LocalPlatformContext.current)
    var bytes by remember { mutableStateOf(0L) }
    LaunchedEffect(nav.sheet) { bytes = withContext(Dispatchers.IO) { runCatching { loader.diskCache?.size ?: 0L }.getOrDefault(0L) } }
    val mb = "%.0f MB".format(bytes / 1048576.0)
    ActRow("图片缓存", "封面、头像等图片存在本地，翻页时不用重新加载", mb, "清空") {
        nav.sheet = SheetSpec("图片缓存", null, listOf(SheetItem("清空图片缓存", danger = true) {
            loader.memoryCache?.clear(); loader.diskCache?.clear(); MotionCovers.clear(); bytes = 0; nav.toast = "已清理图片缓存"
        }))
    }
}

internal fun LazyListScope.settingsAdvSection(
    nav: Nav,
    p: Pal,
    prefs: KV,
    scope: CoroutineScope,
    mem: String,
    analysis: String,
    onAnalysis: (String) -> Unit,
) {
    item { Group("PERFORMANCE") }
    item {
        // 设置页不再显示性能数据那一行小字（以前没采到时只剩一个「…」），要看数据开下面的性能浮窗；
        // 采样照样在这一页跑，用来判断这台设备读不读得到、给不给浮窗开关
        DisposableEffect(Unit) { Perf.watchers.value++; onDispose { Perf.watchers.value-- } }
    }
    item {
        val ps by Perf.stat.collectAsState()
        val po by Perf.overlay.collectAsState()
        // 这个平台什么都读不到时浮窗没有意义，不给开关（已开着的照样能关）
        if (Perf.overlayUseful(ps) || po) {
            val what = Perf.overlayItems(ps).let { if (it.size > 1) it.dropLast(1).joinToString("、") + "和" + it.last() else it.joinToString() }
            SwitchRow("性能浮窗", "在所有页面左下角显示 $what", po) { Perf.overlay.value = it; prefs.edit().putBoolean("perf", it).apply() }
        }
    }
    if (Plat.isDesktop) item {
        val soft = prefs.getString("render", "gpu") == "soft"
        SwitchRow("软件渲染（省内存）", "用 CPU 画界面，少占约 170MB 内存，但帧率会掉到 30 帧以下（开背景模糊时更低）。重启生效", soft) { prefs.edit().putString("render", if (it) "soft" else "gpu").apply(); nav.toast = "重启后生效" }
    }
    item { SwitchRow("省内存模式", "图片缓存变小、头像不播放动画、逐字高亮降到约 20 帧${if (Plat.isDesktop) "、最小化时释放内存" else ""}；图片缓存大小重启后生效", UiPref.lowMem) { UiPref.lowMem = it; UiPref.save() } }
    item {
        // 和其他设置行同一套尺寸：标题在左，当前占用放右边，点「分析」后的结果接在下面
        Column(Modifier.fillMaxWidth().bottomLine().padding(vertical = RowSz.PAD_V)) {
            Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = RowSz.MIN_H - RowSz.PAD_V * 2), verticalAlignment = Alignment.CenterVertically) {
                TitleValue(tr("内存占用"), mem, Modifier.weight(1f).padding(end = 10.dp))
                LinkBtn("分析", 14) { scope.launch { onAnalysis(withContext(Dispatchers.IO) { Plat.impl.memAnalysis() }) } }
            }
            if (analysis.isNotEmpty()) T(analysis, 11, p.k, mono = true, lines = 8, lh = 1.4f, modifier = Modifier.padding(top = 6.dp))
        }
    }
    item { Group("DEBUG") }
    item { SwitchRow("调试模式", "出错时显示接口的真实返回（状态码、内容开头），并记录最近的请求", Debug.on) { Debug.set(it) } }
    if (Debug.on) item { NavRow("请求记录", "最近的接口请求和返回内容", "${Debug.reqs.collectAsState().value.size} 条") { nav.push(Page.DebugLog) } }
    if (Debug.dev) item { NavRow("开发者选项", "构建、设备、播放、插件信息和排查工具", null) { nav.push(Page.DevTools) } }
}

private const val HOMEPAGE_URL = "https://nekoplay.catsuki.cc"
private const val GITHUB_URL = "https://github.com/acnekot/NEKOPLAY"
private const val LICENSE_URL = "https://github.com/acnekot/NEKOPLAY/blob/main/LICENSE"

/** 关于页的链接行：直接用 NavRow，网址放右边当值显示，不再占一行小字 */
@Composable private fun AboutRow(icon: String, title: String, info: String, onClick: () -> Unit) = NavRow(title, null, info, icon = icon, whole = true, onClick = onClick)

private fun devTap(nav: Nav) {
    when (val left = Debug.unlockTap()) {
        -1 -> nav.toast = tr("开发者选项已经打开了，在 设置 → 高级 里")
        0 -> nav.toast = tr("已打开开发者选项，在 设置 → 高级 里")
        in 1..3 -> nav.toast = tr("再点 %d 下打开开发者选项").replace("%d", "$left")
    }
}

private fun buildText() = "${Updater.current} / ${if (Edition.store) "Store" else Updater.channel.label}"

/** 复制出去给人排查的那一行：多带一个构建版本号 */
private fun copyText() = "NEKOPLAY ${buildText()} / ${tr("构建版本号")} ${BuildNumber.text}"

private fun shortUrl(u: String) = when (u) {
    LICENSE_URL -> "All Rights Reserved · LICENSE"
    else -> u.removePrefix("https://").removePrefix("http://").removeSuffix("/")
}

internal const val ALPHA_NOTE = "Alpha 版，功能和界面还会变，也可能出问题"

@Composable private fun AlphaTag(modifier: Modifier = Modifier) =
    Box(modifier.border(1.dp, c.p).padding(horizontal = 5.dp, vertical = 1.dp)) { T("ALPHA", 10, c.p, 800, mono = true, ls = .06f) }

internal fun LazyListScope.settingsAboutSection(nav: Nav, p: Pal) {
    // 顶部：猫 logo + 字标 + 版本号
    item {
        var showBuild by remember { mutableStateOf(false) }
        Column(
            Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NekoAboutIcon(96.dp)
            Spacer(Modifier.height(12.dp))
            T("NEKOPLAY", 22, p.k, 900)
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 点一下版本号，下面多出构建版本号，离开这一页就收起；连点解锁开发者选项（和安卓系统「关于手机」一样），最后几下提示还差几下
                val tap = Modifier.press(scale = 1f) { showBuild = true; devTap(nav) }
                val at = Modifier.weight(1f, fill = false).then(tap).padding(horizontal = 12.dp, vertical = 4.dp)
                WholeText(Updater.current, 12, p.s, at, sep = Regex("\n"), mono = true, ls = .1f)
                // 右边留的和版本号左边一样宽，整行看着才居中
                if (isAlpha()) AlphaTag(Modifier.padding(end = 12.dp))
            }
            if (showBuild) WholeText("${tr("构建版本号")} ${BuildNumber.text}", 12, p.s, mono = true, align = TextAlign.Center)
            if (isAlpha()) WholeText(tr(ALPHA_NOTE), 12, p.s, Modifier.padding(top = 6.dp).widthIn(max = 420.dp), sep = WholeLines.CLAUSE, lh = 1.5f, align = TextAlign.Center)
        }
    }

    item { Group("BUILD") }
    item {
        val copy = rememberCopy()
        ActRow("版本", null, buildText(), "复制", NIcons.code, whole = true) { copy(copyText(), "版本号") }
    }
    item {
        val copy = rememberCopy()
        val devInfo = remember { Plat.impl.deviceInfo() }
        ActRow("系统", null, devInfo, "复制", NIcons.phone, whole = true) { copy("${copyText()}\n$devInfo", "设备信息") }
    }

    item { NavRow("新手向导", "重新走一遍首次打开时的设置向导", null, icon = NIcons.info, whole = true) { Onboard.open() } }
    item { Group("LINKS") }
    listOf(
        Triple(NIcons.globe, "官网", HOMEPAGE_URL),
        Triple(NIcons.github, "GitHub", GITHUB_URL),
        Triple(NIcons.doc, "授权条款", LICENSE_URL),
        Triple(NIcons.shield, "隐私政策", Edition.PRIVACY_URL),
    ).forEach { (icon, title, url) ->
        item {
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            AboutRow(icon, title, shortUrl(url)) { runCatching { uri.openUri(url) }.onFailure { nav.toast = "打不开浏览器" } }
        }
    }

    // 检查更新、更新源、下载线路都挪到 设置首页 → 软件更新 那一页（UpdateSection.kt）
    item { Group("SIGNING") }
    item {
        // 发布签名公钥：git 提交与 Release 安装包都用它签名，指纹可和 gpg --fingerprint 逐段比对
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        @Suppress("DEPRECATION") val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        Column(Modifier.fillMaxWidth().bottomLine().padding(vertical = 12.dp)) {
            WholeText(tr("签名公钥（OpenPGP）"), 16, p.k, sep = WholeLines.WORD)
            // 一行放不下就前后各五组分成两行，方便逐段比对
            WholeText(Signing.pretty, 13, p.k, Modifier.padding(top = 8.dp), sep = Regex("  "), w = 600, mono = true, lh = 1.5f)
            T("ID ${Signing.longId}", 11, p.s, mono = true)
            Row(Modifier.padding(top = 8.dp)) {
                LinkBtn("复制指纹", 13) { clip.setText(androidx.compose.ui.text.AnnotatedString(Signing.FINGERPRINT)); nav.toast = "已复制公钥指纹" }
                Spacer(Modifier.width(16.dp))
                LinkBtn("查看公钥", 13) { runCatching { uri.openUri(Signing.PUBKEY_URL) }.onFailure { nav.toast = "打不开浏览器" } }
            }
        }
    }
}

private const val LYRIC_DEMO_ORIG = "今も頭上を回って輝く"
