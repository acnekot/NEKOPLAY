package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 设置二级页分组（外观 / 歌词 / 高级 / 关于）拆分，保持 SettingsScreen 简洁可维护 */
internal fun LazyListScope.settingsLookSection(nav: Nav, p: Pal, sysDark: Boolean) {
    // 原来是「跟随系统」「深色模式」两个开关管同一个设置，合成一行三选一
    item {
        val sub = when {
            SkinStore.activePal() != null -> "当前主题自带配色，切回默认主题后生效"
            ThemePref.mode == 0 -> if (sysDark) "跟随系统，现在是深色" else "跟随系统，现在是浅色"
            else -> "界面用浅色还是深色"
        }
        SetLine("深色模式", sub) { ChipRow(listOf("跟随系统", "浅色", "深色").map { tr(it) }, ThemePref.mode.coerceIn(0, 2)) { ThemePref.set(it) } }
    }
    item { BgColorSettings() }
    item {
        SetLine("主题与皮肤", "一键切换配色主题或完整皮肤；制作、导入导出在皮肤工坊（长按自定义项可删除）") {
            SkinPickerRow()
            Row(Modifier.padding(top = 10.dp)) { LinkBtn("皮肤工坊", 12) { nav.push(Page.SkinStudio) } }
        }
    }
    item {
        NavRow("界面风格", "BenchLab 粗线框 / 无边框（默认）；完整皮肤会用自己的边框", Look.NAMES[Look.style]) {
            nav.sheet = SheetSpec("界面风格", null, Look.NAMES.mapIndexed { i, n -> SheetItem((if (i == Look.style) "✓  " else "    ") + n) { Look.set(i) } })
        }
    }
    if (Plat.isDesktop) item { SwitchRow("自适应大小", "按窗口宽度自动微调界面比例（以 1280 宽为基准），拖大窗口更饱满、缩窄更紧凑", UiPref.autoScale) { UiPref.autoScale = it; UiPref.save() } }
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
                if (draft != 100) { Spacer(Modifier.width(8.dp)); T(tr("重置"), 13, p.s, modifier = Modifier.press { draft = 100; UiScalePreview.liveUserScale = null; UiPref.scale = 100; UiPref.save() }) }
            }
        }
    }
    item { NavRow("字体", "默认 Inter 无衬线；也可以改用系统字体", if (Typo.sans == 0) "系统字体" else "Inter") { Typo.set(1 - Typo.sans) } }
    if (Features.on("monet")) item { MonetSettings() }
    if (Features.on("bg")) item { NavRow("自定义背景", "选一张图片，可调模糊、透明度、位置和大小", if (Bg.on) "已设置" else "未设置") { nav.push(Page.Background) } }
    if (Features.on("bg") && Bg.on) item {
        SetLine("栏位不透明度", "有自定义背景时，侧边栏、顶栏、播放条的不透明度") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(UiPref.barAlpha, 0f..1f, onDone = { UiPref.save() }) { UiPref.barAlpha = it } }
                Spacer(Modifier.width(10.dp)); T("%.0f%%".format(UiPref.barAlpha * 100), 14, p.p, 700, mono = true)
            }
        }
    }
    if (Features.on("motion")) {
        item { NavRow("动效", "简单配置 / 高级曲线与外置动效插件", "${AnimStyle.activeLabel} · ${Anim.labels[Anim.level]}") { nav.push(Page.Tuning) } }
        item {
            val hint = if (AnimStyle.off) "已关闭界面动效，播放页将直接切换" else "点播放条展开、点箭头或下拉收起时生效"
            SetLine("封面过渡", hint) {
                ChipRow(CoverTransition.entries.map { tr(it.label) }, MotionEffects.coverTransition.ordinal) {
                    MotionEffects.coverTransition = CoverTransition.entries[it]
                    MotionEffects.save()
                }
            }
        }
    }
}

internal fun LazyListScope.settingsLyricSection(nav: Nav, p: Pal) {
    item {
        val copy = rememberCopy()
        SetLine("歌词滚动样式", "选择内置滚动风格（含 580ms 平滑跟进与逐字浮光效果），或通过 JSON 导入 / 导出自定义样式") {
            ChipRow(LyricPref.STYLES.map { tr(it) }, LyricPref.style) { LyricPref.applyPreset(it) }
            if (LyricPref.customName.isNotBlank()) T("当前导入样式：${LyricPref.customName}", 12, p.p, mono = true, modifier = Modifier.padding(top = 6.dp))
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
            T("今も頭上を回って輝く", LyricPref.size.toFloat(), p.k, 800)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(LyricPref.size.toFloat(), 16f..40f, onDone = { LyricPref.set(LyricPref.size) }) { LyricPref.size = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${LyricPref.size}", 14, p.p, 700, mono = true)
            }
        }
    }
    item {
        SetLine("歌词翻译字号", "只改译文，原文大小不变；拖到最左边是默认大小") {
            T("今も頭上を回って輝く", LyricPref.size.toFloat(), p.k, 800)
            T("至今仍在头顶旋转闪耀", LyricPref.trSp(Fs.SUB.toFloat()), p.s, modifier = Modifier.padding(top = 4.dp))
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
        NavRow("桌面歌词设置", "样式、窗口外观、锁定与位置，以及插件样式的选项", style) { nav.push(Page.SetSub("desklyric")) }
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
    NavRow("图片缓存", "封面、头像等图片存在本地，翻页时不用重新加载", mb) {
        nav.sheet = SheetSpec("图片缓存", tr("已用") + " " + mb, listOf(SheetItem("清空图片缓存", danger = true) {
            loader.memoryCache?.clear(); loader.diskCache?.clear(); bytes = 0; nav.toast = "已清理图片缓存"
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
        // 看得到这一行时才让性能采样跑起来
        DisposableEffect(Unit) { Perf.watchers.value++; onDispose { Perf.watchers.value-- } }
        // 读不到的项（如 iOS 的 GPU）整项不显示；还没采到第一次时先占位
        val ps by Perf.stat.collectAsState()
        val line = if (ps.sampled) Perf.line(ps) else "…"
        if (line.isNotEmpty()) T(line, 11, p.s, mono = true, lines = 3, lh = 1.5f, modifier = Modifier.padding(vertical = 10.dp))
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
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).bottomLine().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(tr("内存占用"), 16)
                T(mem, 13, p.s, lines = 3, lh = 1.4f)
                if (analysis.isNotEmpty()) T(analysis, 11, p.k, mono = true, lines = 8, lh = 1.4f)
            }
            Column(horizontalAlignment = Alignment.End) {
                LinkBtn("分析", 14) { scope.launch { onAnalysis(withContext(Dispatchers.IO) { Plat.impl.memAnalysis() }) } }
            }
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

/** 关于页的信息行：和 NavRow 同一套样式（细分隔线、无卡片），左侧多一个单色线条图标，副标题用等宽字 */
@Composable private fun AboutRow(icon: String, title: String, sub: String, trailing: String?, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).cascadeEnter().originRippleItem().press(onClick = onClick).bottomLine().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        NIcon(icon, 20.dp, c.s)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { T(tr(title), 16); T(sub, 13, c.s, mono = true, lh = 1.4f, lines = 3) }
        if (trailing != null) T(tr(trailing), 13, c.s)
        Spacer(Modifier.width(6.dp)); NIcon(NIcons.chevronRight, 16.dp, c.s)
    }

private fun devTap(nav: Nav) {
    when (val left = Debug.unlockTap()) {
        -1 -> nav.toast = tr("开发者选项已经打开了，在 设置 → 高级 里")
        0 -> nav.toast = tr("已打开开发者选项，在 设置 → 高级 里")
        in 1..3 -> nav.toast = tr("再点 %d 下打开开发者选项").replace("%d", "$left")
    }
}

private fun buildText() = "${Updater.current} / ${if (Edition.store) "Store" else if (Updater.nightly) "Beta" else "Direct"}"

private fun shortUrl(u: String) = when (u) {
    LICENSE_URL -> "All Rights Reserved · LICENSE"
    else -> u.removePrefix("https://").removePrefix("http://").removeSuffix("/")
}

internal fun LazyListScope.settingsAboutSection(nav: Nav, p: Pal, scope: CoroutineScope) {
    // 顶部：猫 logo + 字标 + 版本号
    item {
        Column(
            Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NekoAboutIcon(96.dp, onLongPress = { CatWidget.dock() })
            Spacer(Modifier.height(12.dp))
            T("NEKOPLAY", 22, p.k, 900)
            // 连点版本号解锁开发者选项（和安卓系统「关于手机」一样）；最后几下提示还差几下
            T(Updater.current, 12, p.s, mono = true, ls = .1f, modifier = Modifier.press(scale = 1f) { devTap(nav) }.padding(horizontal = 12.dp, vertical = 4.dp))
        }
    }

    item { Group("BUILD") }
    item {
        val copy = rememberCopy()
        AboutRow(NIcons.code, "版本", buildText(), "复制") { copy("NEKOPLAY ${buildText()}", "版本号") }
    }
    item {
        val copy = rememberCopy()
        val devInfo = remember { Plat.impl.deviceInfo() }
        AboutRow(NIcons.phone, "系统", devInfo, "复制") { copy("NEKOPLAY ${buildText()}\n$devInfo", "设备信息") }
    }

    item { NavRow("新手向导", "重新走一遍首次打开时的设置向导", null, icon = NIcons.info) { Onboard.open() } }
    item { Group("LINKS") }
    listOf(
        Triple(NIcons.globe, "官网", HOMEPAGE_URL),
        Triple(NIcons.github, "GitHub", GITHUB_URL),
        Triple(NIcons.doc, "授权条款", LICENSE_URL),
        Triple(NIcons.shield, "隐私政策", Edition.PRIVACY_URL),
    ).forEach { (icon, title, url) ->
        item {
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            AboutRow(icon, title, shortUrl(url), null) { runCatching { uri.openUri(url) }.onFailure { nav.toast = "打不开浏览器" } }
        }
    }

    item { Group("UPDATE") }
    if (Edition.store) item { NavRow("更新", "此版本由 Microsoft Store 自动更新", null, clickable = false) {} }
    if (Edition.selfUpdate) item { SwitchRow("启动时检查更新", "打开应用时自动检查新版本并弹窗提醒", Updater.autoOn) { Updater.setAuto(it) } }
    if (Edition.selfUpdate) item {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).bottomLine().padding(bottom = 12.dp)) {
            T(tr("更新通道"), 16); T(tr("正式版：GitHub Release；测试版：GitHub Pre-release 预发布包"), 13, p.s, lines = 2, lh = 1.4f)
            Spacer(Modifier.height(10.dp))
            ChipRow(listOf("正式版", "测试版").map { tr(it) }, if (Updater.nightly) 1 else 0) { Updater.useNightly(it == 1) }
        }
    }
    if (Edition.selfUpdate && UpdateDownload.supported) item {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).bottomLine().padding(bottom = 12.dp)) {
            T(tr("下载线路"), 16); T(tr("自动：先连 GitHub，下不动再换加速镜像；镜像下的包同样核对官方 SHA-256"), 13, p.s, lines = 3, lh = 1.4f)
            Spacer(Modifier.height(10.dp))
            val keys = listOf(UpdateMirror.AUTO, UpdateMirror.DIRECT) + UpdateMirror.all.map { it.host }
            val labels = listOf(tr("自动"), tr("仅直连")) + UpdateMirror.all.map { it.host }
            ChipRow(labels, keys.indexOf(UpdateMirror.choice).coerceAtLeast(0)) { UpdateMirror.choose(keys[it]) }
        }
    }
    if (Edition.selfUpdate) item {
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        val info = Updater.latest
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).bottomLine().padding(bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T(tr("检查更新"), 16)
                    T(trKnown(when {
                        Updater.checking -> "正在检查…"
                        Updater.error != null -> "检查失败：${Updater.error}"
                        info == null -> "还没检查"
                        info.found -> "有新版本：${info.title}"
                        else -> "已经是最新（${info.title}）"
                    }), 13, if (info?.found == true) p.p else p.s, lines = 2, lh = 1.4f)
                }
                LinkBtn("检查", 14) { if (!Updater.checking) scope.launch { runCatching { Updater.check() }.onSuccess { if (it.found) Updater.dialog = it } } }
            }
            if (info != null && info.found) {
                if (info.notes.isNotBlank()) T(info.notes, 12, p.s, lines = 8, lh = 1.4f, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 10.dp)) {
                    info.url?.let { u -> PrimaryBar("下载", NIcons.download, Modifier.weight(1f)) { runCatching { uri.openUri(u) }.onFailure { nav.toast = "打不开浏览器" } }; Spacer(Modifier.width(8.dp)) }
                    OutlineBtn("查看页面") { runCatching { uri.openUri(info.page) } }
                }
                if (Updater.nightly) T(tr("预发布包包含最新修复与试验功能，直接下载对应平台安装包即可"), 11, p.s, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
    item { Group("SIGNING") }
    item {
        // 发布签名公钥：git 提交与 Release 安装包都用它签名，指纹可和 gpg --fingerprint 逐段比对
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        @Suppress("DEPRECATION") val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).bottomLine().padding(bottom = 12.dp)) {
            T(tr("签名公钥（OpenPGP）"), 16)
            T(tr("git 提交和 GitHub Release 安装包都用这把钥匙签名，可以用它校验下载的安装包是否被篡改"), 13, p.s, lines = 3, lh = 1.4f)
            T(Signing.pretty, 13, p.k, 600, mono = true, lines = 2, lh = 1.5f, modifier = Modifier.padding(top = 8.dp))
            T("ID ${Signing.longId}", 11, p.s, mono = true)
            Row(Modifier.padding(top = 8.dp)) {
                LinkBtn("复制指纹", 13) { clip.setText(androidx.compose.ui.text.AnnotatedString(Signing.FINGERPRINT)); nav.toast = "已复制公钥指纹" }
                Spacer(Modifier.width(16.dp))
                LinkBtn("查看公钥", 13) { runCatching { uri.openUri(Signing.PUBKEY_URL) }.onFailure { nav.toast = "打不开浏览器" } }
            }
        }
    }
}
