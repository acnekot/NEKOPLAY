package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 新手向导浮层（状态在 Onboard.kt）：手机铺满全屏，电脑和宽屏是居中的卡片。
 * 跳去备份恢复、WebDAV、插件登录这些页面时先藏起来，退回来接着走。
 * topInset：电脑版自绘标题栏的高度，向导不盖住它，窗口照样能拖动和关闭。
 */
@Composable fun OnboardLayer(topInset: Dp = 0.dp) {
    val nav = LocalNav.current
    val depth = nav.stack.size
    LaunchedEffect(depth, Onboard.awayDepth) { if (Onboard.awayDepth > 0 && depth < Onboard.awayDepth) Onboard.clearAway() }
    val visible = Onboard.showing && !Onboard.hiddenFor(depth)
    // 弹窗、输入框、插件权限确认开着时把返回键让给它们
    Plat.impl.BackHandler(visible && nav.sheet == null && nav.input == null && PluginConsent.req == null) {
        if (Onboard.step > 0) Onboard.prev() else Onboard.finish()
    }
    AnimatedVisibility(visible, Modifier.fillMaxSize().padding(top = topInset), enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        val card = Screen.wide || Plat.isDesktop
        val p = c
        Box(Modifier.fillMaxSize().background(if (card) Color(0x80000000) else p.page).pointerInput(Unit) { detectTapGestures { } },
            contentAlignment = Alignment.Center) {
            val shape = if (card) Modifier.padding(24.dp).widthIn(max = 560.dp).heightIn(max = 720.dp).fillMaxWidth().background(p.sheet).nbf(1.dp, p.k)
            else Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            Column(shape) {
                OnboardHeader()
                AnimatedContent(Onboard.step, Modifier.weight(1f, fill = card.not()).fillMaxWidth(),
                    transitionSpec = { fadeIn(Motion.standard()) togetherWith fadeOut(Motion.quick()) }, label = "onboardStep") { s ->
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Sz.PAGE).padding(bottom = 12.dp)) {
                        // 向导是给新用户解释用的：设置行的说明小字在这里照常显示
                        ShowRowSubs {
                            when (s) {
                                0 -> WelcomeStep(nav)
                                1 -> LookStep()
                                2 -> MusicStep(nav)
                                else -> PlayerStep()
                            }
                        }
                    }
                }
                OnboardFooter()
            }
        }
    }
}

/** 跳到别的页面办事：记下页面栈深度，退回来向导再出现 */
private fun go(nav: Nav, page: Page) { Onboard.away(nav.stack.size + 1, page); nav.push(page) }

@Composable private fun OnboardHeader() {
    val p = c
    Column(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 6.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("NEKOPLAY")
            Spacer(Modifier.width(10.dp))
            T("${Onboard.step + 1} / ${Onboard.STEPS}", 12, p.s, mono = true)
            Spacer(Modifier.weight(1f))
            LinkBtn("跳过", 13, p.s) { Onboard.finish() }
        }
        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(Onboard.STEPS) { i -> Box(Modifier.weight(1f).height(3.dp).background(if (i <= Onboard.step) p.p else p.l2)) }
        }
    }
}

@Composable private fun OnboardFooter() {
    val last = Onboard.step == Onboard.STEPS - 1
    Row(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
        if (Onboard.step > 0) OutlineBtn("上一步", Btn.L, modifier = Modifier.weight(1f)) { Onboard.prev() }
        FillBtn(if (last) "开始使用" else "下一步", Modifier.weight(1f), Btn.L) { Onboard.next() }
    }
}

@Composable private fun StepTitle(title: String, sub: String) {
    T(tr(title), Fs.HERO, w = 800, lh = 1.3f, lines = 2, modifier = Modifier.padding(top = 8.dp))
    T(tr(sub), 14, c.s, lines = 4, lh = 1.5f, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
}

@Composable private fun WelcomeStep(nav: Nav) {
    StepTitle("欢迎使用 NEKOPLAY", "花一分钟选好外观和音乐来源。每一步都能跳过，之后在设置里也都能改。")
    NavRow("语言", "立即生效，无需重启应用", I18n.currentLabel, icon = NIcons.globe) {
        nav.sheet = SheetSpec("选择语言", "立即生效，无需重启应用", I18n.options.map { opt ->
            SheetItem((if (opt.code == I18n.code) "✓  " else "    ") + I18n.optionLabel(opt)) { I18n.set(opt.code) }
        })
    }
    NavRow("从备份恢复", "以前导出过备份就从这里导入，恢复完向导直接结束", null) { go(nav, Page.Backup) }
}

@Composable private fun LookStep() {
    StepTitle("外观", "深浅色、配色主题和界面风格，选了马上生效。")
    val sysDark = androidx.compose.foundation.isSystemInDarkTheme()
    val sub = when {
        SkinStore.activePal() != null -> "当前主题自带配色，切回默认主题后生效"
        ThemePref.mode == 0 -> if (sysDark) "跟随系统，现在是深色" else "跟随系统，现在是浅色"
        else -> "界面用浅色还是深色"
    }
    SetLine("深色模式", sub) { ChipRow(listOf("跟随系统", "浅色", "深色").map { tr(it) }, ThemePref.mode.coerceIn(0, 2)) { ThemePref.set(it) } }
    SetLine("主题与皮肤", "一键切换配色主题或完整皮肤") { SkinPickerRow() }
    if (Features.on("monet")) MonetSettings()
    SetLine("界面风格", "BenchLab 粗线框，或者无边框（默认）") { ChipRow(Look.NAMES.map { tr(it) }, Look.style) { Look.set(it) } }
}

@Composable private fun MusicStep(nav: Nav) {
    StepTitle("音乐从哪来", "可以放本地的歌、装在线音源插件，或者连自己的网盘。")
    LocalBlock()
    SourceBlock(nav)
    NavRow("WebDAV 音乐", "连上自己的网盘或 NAS，直接播放里面的歌", null) { go(nav, Page.Dav) }
    Box(Modifier.padding(top = 10.dp)) { LinkBtn("更多插件：设置 → 插件", 12) { go(nav, Page.PluginMgr) } }
}

@Composable private fun LocalBlock() {
    val nav = LocalNav.current
    val p = c
    val scope = rememberCoroutineScope()
    val list by LocalMusic.list.collectAsState()
    val (granted, ask) = Plat.impl.audioPermission()
    var asked by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    fun scan() {
        if (LocalMusic.scanning) return
        scope.launch {
            runCatching { LocalMusic.scan() }.onFailure { nav.toast = "扫描失败：${it.message}" }
            scanned = true
        }
    }
    // 刚点了授权、系统那边同意了：直接扫一遍
    LaunchedEffect(granted) { if (granted && asked) scan() }
    val sub = when (Plat.impl.name) {
        "desktop" -> "扫描「音乐」文件夹里的歌（mp3 / flac / m4a / ogg / wav …）"
        "ios" -> "用「文件」App 把歌放进 NEKOPLAY 文件夹，再扫描一遍"
        else -> "读取手机媒体库里的歌，同名 .lrc 会当作歌词"
    }
    SetLine("本地音乐", sub) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                !granted -> OutlineBtn("允许读取音乐", Btn.M) { asked = true; ask() }
                LocalMusic.scanning -> OutlineBtn("扫描中…", Btn.M) {}
                else -> OutlineBtn(if (scanned || list.isNotEmpty()) "重新扫描" else "扫描本地音乐", Btn.M) { scan() }
            }
            if (scanned || list.isNotEmpty()) {
                Spacer(Modifier.width(12.dp))
                T(trKnown("${list.size} 首"), 13, p.s, mono = true)
            }
        }
    }
}

/** 在线音源：订阅里的音源插件，装好能登录的直接去登录；商店版没有自带订阅，给添加订阅和导入文件 */
@Composable private fun SourceBlock(nav: Nav) {
    val p = c
    val scope = rememberCoroutineScope()
    val installed by Plugins.list.collectAsState()
    val accounts by PluginStore.accounts.collectAsState()
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (PluginSubs.subs.isEmpty() && !PluginSubs.loading) runCatching { PluginSubs.refresh() } }
    val items = PluginSubs.subs.values.flatMap { it.items }.filter { !it.isFeature }.distinctBy { it.id }
    val picker = Plat.impl.filePicker { bytes -> importScript(nav, bytes.decodeToString(), "file") { b -> busy = if (b) "file" else null } }
    val sub = if (Edition.store) "商店版不带插件订阅：有订阅地址可以在这里添加，也能导入插件脚本文件"
    else "在线的歌靠音源插件提供，装好后在首页切换来源"
    SetLine("在线音源", sub) {
        when {
            items.isNotEmpty() -> items.forEach { i -> SourceRow(nav, i, installed.firstOrNull { it.id == i.id }, accounts[i.id], busy) { busy = it } }
            PluginSubs.loading -> T(tr("正在读取订阅…"), 13, p.s)
            PluginSubs.urls.isNotEmpty() -> T(tr("订阅暂时打不开，可以稍后在 设置 → 插件 里安装"), 13, p.s, lines = 2)
        }
        if (Edition.store || items.isEmpty()) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(Sz.GAP)) {
            OutlineBtn("添加订阅", Btn.M) {
                nav.input = InputSpec("添加订阅", "https://…/index.json") { url ->
                    confirmPluginNotice(nav) {
                        runCatching { PluginSubs.add(url) }.onSuccess { scope.launch { runCatching { PluginSubs.refresh() } } }.onFailure { nav.toast = it.message }
                    }
                }
            }
            if (picker != null) OutlineBtn(if (busy == "file") "导入中…" else "从文件导入…", Btn.M) { if (busy == null) confirmPluginNotice(nav) { picker() } }
        }
    }
}

@Composable private fun SourceRow(nav: Nav, i: PluginSubs.Item, plugin: JsSource?, account: String?, busy: String?, setBusy: (String?) -> Unit) {
    val p = c
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(i.name, 15, w = 700)
            if (i.desc.isNotEmpty()) T(i.desc, 12, p.s, lines = 1)
        }
        Spacer(Modifier.width(10.dp))
        when {
            plugin != null && plugin.canLogin && account == null -> OutlineBtn("登录", Btn.M) { go(nav, Page.PluginLogin(plugin.id)) }
            plugin != null -> T(if (account != null) account else tr("已安装"), 12, p.s, lines = 1)
            busy == i.id -> T(tr("安装中…"), 12, p.s)
            else -> OutlineBtn("安装", Btn.M) {
                if (busy == null) confirmPluginNotice(nav) { installFromSub(nav, i) { b -> setBusy(if (b) i.id else null) } }
            }
        }
    }
}

@Composable private fun PlayerStep() {
    StepTitle("播放页和歌词", "选好播放页和歌词的样子就可以开始听歌了。这些都能在 设置 → 外观 / 歌词 里再改。")
    if (!Plat.isDesktop) SetLine("播放页样式", "手机竖屏播放页的样子") {
        ChipRow(PlayerLayout.STYLES.map { tr(it) }, PlayerLayout.style) { PlayerLayout.setStyle(it) }
    }
    SetLine("歌词样式", "歌词怎么滚动、当前句怎么突出") {
        ChipRow(LyricPref.STYLES.map { tr(it) }, LyricPref.style) { LyricPref.applyPreset(it) }
        val p = c
        // 示例歌词：原文、译文和下一句，不跟界面语言翻译
        val (cur, trans, next) = SAMPLE_LYRIC
        Column(Modifier.fillMaxWidth().padding(top = 14.dp).background(p.l3).padding(14.dp)) {
            T(cur, 20, p.k, 800)
            T(trans, 13, p.s, modifier = Modifier.padding(top = 2.dp))
            T(next, 15, p.s, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

private val SAMPLE_LYRIC = Triple("今も頭上を回って輝く", "至今仍在头顶旋转闪耀", "Still spinning, shining overhead")
