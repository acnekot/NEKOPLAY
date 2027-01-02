package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 桌面歌词（电脑版悬浮窗 / 手机通知栏共用的设置和取词逻辑） */
object DeskLyric {
    val LINE_MODES = listOf("单行", "双行 · 译文", "双行 · 下一句")
    val ALIGNS = listOf("居中", "左对齐", "右对齐")
    val COLOR_NAMES = listOf("跟随主题", "冰蓝", "樱粉", "琥珀", "翠绿", "纯白")
    val COLORS = listOf(null, Color(0xFF5580F7), Color(0xFFFF5C8A), Color(0xFFFFB703), Color(0xFF2EC4B6), Color(0xFFFFFFFF))

    var on by mutableStateOf(false)          // 电脑：显示悬浮歌词窗
    var locked by mutableStateOf(false)      // 锁定：不能拖动，鼠标点击穿透
    var hoverUnlock by mutableStateOf(true)
    var size by mutableIntStateOf(30)
    var x by mutableIntStateOf(-1); var y by mutableIntStateOf(-1)
    var width by mutableIntStateOf(860); var height by mutableIntStateOf(140)
    /** 当前选中的桌面歌词样式：空串 = NEKOPLAY 经典，否则为 "<pid>:<overlayId>" */
    var styleKey by mutableStateOf("")
    var notify by mutableStateOf(false)      // 手机：通知栏 / 状态栏歌词
    var showTr by mutableStateOf(true)       // 兼容旧字段：true = 译文优先
    var lineMode by mutableIntStateOf(1)     // 0 单行 / 1 双行(译文优先) / 2 双行(下一句)
    var align by mutableIntStateOf(0)        // 0 居中 / 1 左 / 2 右
    var colorIdx by mutableIntStateOf(0)     // 0 跟随主题 / 1..5 预设高亮色
    var bold by mutableStateOf(true)         // 粗体
    var stroke by mutableStateOf(true)       // 深色描边
    var karaoke by mutableStateOf(true)      // 逐字染色进度
    var textAlpha by mutableFloatStateOf(1f) // 歌词整体不透明度
    var bgAlpha by mutableFloatStateOf(0f)   // 常驻底板不透明度（0 = 仅悬停显示）
    var hideInApp by mutableStateOf(true)    // 手机：回到 NEKOPLAY 时先藏起来
    /** 每次点击「回正」递增，通知桌面歌词窗口立即居中归位 */
    var resetRev by mutableIntStateOf(0); private set

    private val k get() = Plat.prefs("ui")
    fun load() {
        on = k.getBoolean("dl_on", false); locked = k.getBoolean("dl_lock", false); size = k.getInt("dl_size", if (Plat.isDesktop) 30 else 22).coerceIn(18, 60)
        hoverUnlock = k.getBoolean("dl_hover_unlock", true)
        x = k.getInt("dl_x", -1); y = k.getInt("dl_y", -1); notify = k.getBoolean("lyric_notify", false); showTr = k.getBoolean("dl_tr", true)
        width = k.getInt("dl_w", 860).coerceAtLeast(320); height = k.getInt("dl_h", 140).coerceAtLeast(80)
        styleKey = k.getString("dl_style", "") ?: ""
        lineMode = k.getInt("dl_lines", if (showTr) 1 else 2).coerceIn(0, 2)
        align = k.getInt("dl_align", 0).coerceIn(0, 2)
        colorIdx = k.getInt("dl_color", 0).coerceIn(0, COLORS.lastIndex)
        bold = k.getBoolean("dl_bold", true)
        stroke = k.getBoolean("dl_stroke", true)
        karaoke = k.getBoolean("dl_kara", true)
        textAlpha = k.getFloat("dl_alpha", 1f).coerceIn(.3f, 1f)
        bgAlpha = k.getFloat("dl_bg", 0f).coerceIn(0f, .85f)
        hideInApp = k.getBoolean("dl_hide_app", true)
        // iOS 画中画在应用重开后不会自己出来，开关留着「已开启」会对不上（#220）
        if (on && !onAfterLaunch(on, Plat.impl.deskLyric)) { on = false; save() }
    }
    /** 重开应用后开关该是什么状态：浮窗自己回不来的平台一律先关 */
    fun onAfterLaunch(saved: Boolean, host: DeskLyricHost?): Boolean = saved && host?.restoresOnLaunch != false
    fun save() {
        showTr = lineMode == 1
        k.edit().putBoolean("dl_on", on).putBoolean("dl_lock", locked).putInt("dl_size", size)
            .putBoolean("dl_hover_unlock", hoverUnlock)
            .putInt("dl_x", x).putInt("dl_y", y).putInt("dl_w", width).putInt("dl_h", height).putString("dl_style", styleKey)
            .putBoolean("lyric_notify", notify).putBoolean("dl_tr", showTr)
            .putInt("dl_lines", lineMode).putInt("dl_align", align).putInt("dl_color", colorIdx)
            .putBoolean("dl_bold", bold).putBoolean("dl_stroke", stroke).putBoolean("dl_kara", karaoke)
            .putFloat("dl_alpha", textAlpha).putFloat("dl_bg", bgAlpha).putBoolean("dl_hide_app", hideInApp).apply()
    }
    fun resetPos() { x = -1; y = -1; width = 860; height = 140; save(); resetRev++ }

    /** 当前生效的桌面歌词插件样式（surface: 'desklyric'）；未选中或插件已停用时返回 null（回落经典样式） */
    fun activePluginOverlay(): PluginExtV4.OverlaySpec? {
        if (styleKey.isEmpty()) return null
        return PluginExtV4.deskLyricOverlays().firstOrNull { it.fullKey == styleKey }
    }

    /** 插件对自己的 desklyric 样式调用 nk.overlay / 托盘 / 快捷键时，落到这个共用窗口（插件接口 v4 5.1）；桌面端启动时登记 */
    val pluginSurface = object : PluginExtV4.DeskSurface {
        override fun selected(fullKey: String) = styleKey == fullKey
        override fun show(fullKey: String, visible: Boolean) {
            if (visible) { styleKey = fullKey; on = true } else if (styleKey == fullKey) on = false
            save()
        }
        override fun setLocked(locked: Boolean?) { this@DeskLyric.locked = locked ?: !this@DeskLyric.locked; save() }
        override fun reset() = resetPos()
        override fun state(fullKey: String): org.json.JSONObject = org.json.JSONObject()
            .put("surface", "desklyric").put("selected", selected(fullKey)).put("visible", on && selected(fullKey))
            .put("locked", locked).put("x", x).put("y", y).put("width", width).put("height", height)
        override fun release(pid: String, keep: Set<String>) {
            if (styleKey.startsWith("$pid:") && styleKey !in keep) { styleKey = ""; save() }
        }
    }

    /** 当前一句和下一句（或翻译），给通知栏用 */
    fun lineAt(lines: List<LyricLine>, pos: Long): Pair<String, String>? {
        if (lines.isEmpty()) return null
        val i = Lrc.indexAt(lines, pos).coerceAtLeast(0)
        val cur = lines.getOrNull(i) ?: return null
        val second = cur.tr ?: lines.drop(i + 1).firstOrNull { it.text.isNotEmpty() }?.text ?: ""
        return cur.text.ifEmpty { "♪" } to second
    }
}

/** 开关桌面歌词并提示；安卓第一次打开先去要悬浮窗权限（#53），iOS 走画中画（#154） */
@Composable fun rememberDeskToggle(nav: Nav): (Boolean) -> Unit {
    val host = Plat.impl.deskLyric?.toggler()
    val hint = Plat.impl.deskLyric?.unavailableHint ?: "请允许 NEKOPLAY 显示在其他应用上层"
    return remember(host, hint, nav) {
        { on ->
            val done = host?.invoke(on) ?: run { DeskLyric.on = on; DeskLyric.save(); true }
            nav.toast = when { !done -> hint; on -> "已打开桌面歌词"; else -> "已关闭桌面歌词" }
        }
    }
}

/** 设置 → 歌词 → 桌面歌词设置 子页（#26）：样式、外观、窗口；插件样式的选项由设置页接在后面 */
fun LazyListScope.deskLyricSettings(p: Pal) {
    // iOS 画中画的窗口是系统的：底板、描边、锁定、位置这些调了也没用，不列出来（#359）
    val own = Plat.impl.deskLyric?.ownWindow != false
    val pluginStyles = if (own) PluginExtV4.deskLyricOverlays() else emptyList()
    if (pluginStyles.isNotEmpty()) item { Group("STYLE") }
    if (pluginStyles.isNotEmpty()) item(key = "dl_style_picker") {
        val labels = listOf(tr("NEKOPLAY 经典")) + pluginStyles.map { it.title }
        val keys = listOf("") + pluginStyles.map { it.fullKey }
        val sel = keys.indexOf(DeskLyric.styleKey).coerceAtLeast(0)
        SetLine("桌面歌词样式", "经典样式与已启用插件样式共用同一个悬浮窗；插件停用或异常时自动回落经典样式") {
            ChipRow(labels, sel) { i -> DeskLyric.styleKey = keys[i]; DeskLyric.save() }
        }
    }
    item { Group("APPEARANCE") }
    item {
        SetLine("桌面歌词字号", "悬浮歌词主句大小（18–60）") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(DeskLyric.size.toFloat(), 18f..60f, onDone = { DeskLyric.save() }) { DeskLyric.size = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${DeskLyric.size}", 14, p.p, 700, mono = true)
            }
        }
    }
    item { SetLine("显示行数", "单行极简、双行优先显示翻译，或双行显示下一句预告") { ChipRow(DeskLyric.LINE_MODES.map { tr(it) }, DeskLyric.lineMode) { DeskLyric.lineMode = it; DeskLyric.save() } } }
    item { SetLine("水平对齐", "悬浮窗内文字的对齐方向") { ChipRow(DeskLyric.ALIGNS.map { tr(it) }, DeskLyric.align) { DeskLyric.align = it; DeskLyric.save() } } }
    item { SetLine("高亮颜色", "已演唱部分的强调色") { ChipRow(DeskLyric.COLOR_NAMES.map { tr(it) }, DeskLyric.colorIdx) { DeskLyric.colorIdx = it; DeskLyric.save() } } }
    item {
        SetLine("文字不透明度", "调低后更融入桌面壁纸") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(DeskLyric.textAlpha, .3f..1f, onDone = { DeskLyric.save() }) { DeskLyric.textAlpha = it } }
                Spacer(Modifier.width(10.dp)); T("${(DeskLyric.textAlpha * 100).toInt()}%", 14, p.p, 700, mono = true)
            }
        }
    }
    if (own) item {
        SetLine("常驻背景底板", if (Plat.isDesktop) "0% 表示仅鼠标移上去时显示背景；调高后常驻半透明底条" else "0% 表示仅点按歌词时显示背景；调高后常驻半透明底条") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(DeskLyric.bgAlpha, 0f..0.85f, onDone = { DeskLyric.save() }) { DeskLyric.bgAlpha = it } }
                Spacer(Modifier.width(10.dp)); T("${(DeskLyric.bgAlpha * 100).toInt()}%", 14, p.p, 700, mono = true)
            }
        }
    }
    item { SwitchRow("桌面歌词逐字高亮", "随播放进度平滑染色；关闭后整句以高亮色显示", DeskLyric.karaoke) { DeskLyric.karaoke = it; DeskLyric.save() } }
    item { SwitchRow("字体加粗", "开启使用 800 粗体，关闭使用 500 常规字重", DeskLyric.bold) { DeskLyric.bold = it; DeskLyric.save() } }
    if (own) item { SwitchRow("文字深色描边", "在浅色或复杂壁纸上保持歌词清晰可读", DeskLyric.stroke) { DeskLyric.stroke = it; DeskLyric.save() } }
    if (!own) return
    item { Group("WINDOW") }
    if (!Plat.isDesktop) item { SwitchRow("在 NEKOPLAY 里隐藏", "回到本应用时先收起桌面歌词，离开后再出现", DeskLyric.hideInApp) { DeskLyric.hideInApp = it; DeskLyric.save() } }
    item {
        val sub = when {
            !Plat.isDesktop -> "锁定后不能拖动且点击穿透；在通知栏或这里解锁"
            DeskLyric.hoverUnlock -> "锁定后不能拖动且点击穿透；鼠标移到歌词上悬停 3 秒自动弹出解锁按钮"
            else -> "锁定后不能拖动且点击穿透"
        }
        SwitchRow("锁定桌面歌词", sub, DeskLyric.locked) { DeskLyric.locked = it; DeskLyric.save() }
    }
    if (Plat.isDesktop) item {
        SwitchRow("悬停 3 秒显示解锁按钮", "锁定后生效；关闭后仍可通过托盘解锁", DeskLyric.hoverUnlock) {
            DeskLyric.hoverUnlock = it
            DeskLyric.save()
        }
    }
    item {
        val where = when {
            !Plat.isDesktop -> if (DeskLyric.y >= 0) "上下拖动歌词可以换位置（点击回到默认位置）" else "当前为默认位置；上下拖动歌词可以换位置"
            DeskLyric.x >= 0 -> "当前坐标：${DeskLyric.x}, ${DeskLyric.y}（点击立即水平居中回正）"
            else -> "当前为默认底部居中位置"
        }
        SetLine("悬浮窗位置", where) {
            Box(Modifier.press { DeskLyric.resetPos() }.nbf(1.dp, p.k).padding(horizontal = 12.dp, vertical = 6.dp)) { T(tr("一键回正"), 12, p.k, 700) }
        }
    }
}

/**
 * 悬浮歌词：当前句（唱过的部分染成主色）+ 下面一行（翻译或下一句）。
 * 字带深色描边，放在任何壁纸上都看得清；换句时新句从下面淡入。没锁时鼠标移上去出现半透明底板和控制条。
 */
@Composable fun DeskLyricView(hover: Boolean, unlockReady: Boolean = false, unlockProgress: Float = 0f, compact: Boolean = false, onMainLines: (Int) -> Unit = {},
                            onHitRect: (Rect?) -> Unit = {}, onClose: () -> Unit) {
    val p = c
    val st by Now.state.collectAsState()
    val t = st.current
    val offset = t?.let { LyricOffset.of(it.id) } ?: 0L
    val lines by rememberLyricLines(t?.id)
    val l = lines.orEmpty()
    val sweep = remember { DeskSweep() }
    // now 仅在 derivedStateOf / drawWithContent 读取，扫光期间 0 重组
    val now = rememberLyricNow(t?.id, st.playing, offset, rest = remember(l, DeskLyric.karaoke) { { at -> sweep.rest(l, at, DeskLyric.karaoke) } })
    val i by remember(l) { derivedStateOf { if (l.isEmpty()) -1 else Lrc.indexAt(l, now.longValue).coerceAtLeast(0) } }
    val cur = l.getOrNull(i)
    val text = cur?.text?.ifEmpty { "♪" } ?: t?.let { "${it.title} - ${it.artist}" } ?: "NEKOPLAY"
    val nextText = remember(l, i) { l.drop(i + 1).firstOrNull { it.text.isNotEmpty() }?.text ?: "" }
    val sub = when (DeskLyric.lineMode) {
        0 -> ""
        1 -> cur?.tr ?: nextText
        else -> nextText
    }
    val showBar = hover && !DeskLyric.locked
    val showUnlock = DeskLyric.locked && unlockReady
    val showUnlockHint = DeskLyric.locked && !unlockReady && unlockProgress > 0.1f
    val panel = androidx.compose.animation.core.animateFloatAsState(if (showBar || showUnlock) 1f else 0f, Motion.standard(), label = "pn")
    val panelVisible by remember { derivedStateOf { panel.value > 0.01f } }
    // 手机悬浮窗只让歌词本身接收点击：报告歌词所占的区域，控制条出现时报 null（整条）
    val hit = remember { DeskHit() }; val hitCb by rememberUpdatedState(onHitRect)
    LaunchedEffect(panelVisible || showUnlockHint, hit.main, hit.sub, sub.isNotEmpty()) { hitCb(hit.rect(panelVisible || showUnlockHint, sub.isNotEmpty())) }
    val ink = Color(0xFF0E1015)
    val accent = DeskLyric.COLORS.getOrNull(DeskLyric.colorIdx) ?: p.p
    val tAlign = when (DeskLyric.align) { 1 -> TextAlign.Start; 2 -> TextAlign.End; else -> TextAlign.Center }
    val hAlign = when (DeskLyric.align) { 1 -> Alignment.Start; 2 -> Alignment.End; else -> Alignment.CenterHorizontally }
    val main = remember(DeskLyric.size, DeskLyric.bold, Typo.family, tAlign) {
        TextStyle(fontSize = DeskLyric.size.sp, fontWeight = FontWeight(if (DeskLyric.bold) 800 else 500), fontFamily = Typo.family, textAlign = tAlign)
    }
    // 手机屏窄，长句折成两行，第二行还放不下才省略
    val mainMax = if (compact) 2 else 1
    val mainStrokePx = DeskLyric.size * .28f
    // Alpha layers are bounded by layout, but glyph ink can extend beyond its advance width.
    val inkInset = with(LocalDensity.current) {
        val strokeRadius = if (DeskLyric.stroke) mainStrokePx / 2 else 0f
        (main.fontSize.toPx() * .2f + strokeRadius).toDp()
    }
    // 和 App 一样的风格：悬停时出现底板和控制条；锁定后悬停满 3 秒弹出解锁按钮
    Box(Modifier.fillMaxSize().deskLyricEnter(rise = !compact).padding(6.dp)
        .drawBehind {
            val pv = panel.value
            val bgA = maxOf(DeskLyric.bgAlpha, if (showBar) .92f * pv else .68f * pv)
            if (bgA > 0.005f) drawRect(p.page.copy(alpha = bgA))
            if (pv > 0f && !Look.flat) drawRect(p.k.copy(alpha = pv), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
        }) {
        // 手机上控制条放在歌词下面：歌词能一直拖到屏幕最上沿，点开控制条也不会把歌词往下挤
        val bar: @Composable ColumnScope.() -> Unit = {
            // 控制条：正常悬停显示完整工具栏；锁定后悬停 3 秒显示解锁与回正，悬停计时期间显示柔和倒计时条
            Row(Modifier.height(30.dp).align(Alignment.CenterHorizontally).graphicsLayer {
                alpha = if (showUnlockHint) .9f else panel.value }, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                @Composable fun I(icon: String, on: Boolean = false, act: () ->
                    Unit) = Box(Modifier.size(30.dp).press(.92f) { act() }.background(if (on) p.p else Color.Transparent).nbf(1.dp, p.k), contentAlignment = Alignment.Center) {
                        NIcon(icon, 15.dp, if (on) Color.White else p.k) }
                @Composable fun L(label: String, on: Boolean = false, act: () -> Unit) = DeskLabelButton(label, on, act)
                when {
                    showUnlock || showUnlockHint -> DeskUnlockControls(unlockReady, unlockProgress)
                    panelVisible && !DeskLyric.locked -> {
                        I(NIcons.prev) { Ctl.prev() }; I(if (st.playing) NIcons.pause else NIcons.play) { Ctl.toggle() }; I(NIcons.next) { Ctl.next() }
                        Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
                        L("A−") { DeskLyric.size = (DeskLyric.size - 2).coerceAtLeast(18); DeskLyric.save() }
                        L("A+") { DeskLyric.size = (DeskLyric.size + 2).coerceAtMost(60); DeskLyric.save() }
                        L(when (DeskLyric.lineMode) { 0 -> "单"; 1 -> "译"; else -> "双" }, DeskLyric.lineMode != 0) { DeskLyric.lineMode = (DeskLyric.lineMode + 1) % 3; DeskLyric.save() }
                        // 手机上拖动换位置，控制条省出回正的位子
                        if (!compact) L("回正") { DeskLyric.resetPos() }
                        Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
                        I(NIcons.lock) { DeskLyric.locked = true; DeskLyric.save() }; I(NIcons.close) { onClose() }
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (compact) 8.dp else 18.dp, vertical = if (compact) 2.dp else 6.dp),
            horizontalAlignment = hAlign, verticalArrangement = if (compact) Arrangement.Top else Arrangement.Center,
        ) {
            if (!compact) { bar(); Spacer(Modifier.height(2.dp)) }
            // 换句：新句从下面淡入
            val contentAlign = when (DeskLyric.align) { 1 -> Alignment.CenterStart; 2 -> Alignment.CenterEnd; else -> Alignment.Center }
            // 手机上换句时主句行数变了（两行变一行或反过来）：排版高度在动画开始或结束时一下变过去，
            // 改成让歌词按一个平滑变化的高度 [lineH] 居中，翻译行跟着这个高度走，整体向当前的中心靠拢，不再在动画结束时跳一下。
            // 主句框本身的大小不变：窗口和点击区域照旧按排版来，动画期间窗口保持两者中较高的那个，画的东西不会跑出窗口
            val lineH = remember { Animatable(-1f) }
            var newH by remember { mutableIntStateOf(0) }
            var boxH by remember { mutableIntStateOf(0) }
            LaunchedEffect(newH) {
                if (!compact || newH <= 0) return@LaunchedEffect
                if (lineH.value < 0f) lineH.snapTo(newH.toFloat()) else lineH.animateTo(newH.toFloat(), Motion.standard())
            }
            // 新旧两句都在平滑高度里居中摆（不往上越过顶边）；在排版阶段读动画值，只重新摆放、不重组
            val lineAlign = remember(contentAlign, compact) {
                if (!compact) contentAlign
                else object : Alignment {
                    override fun align(
                        size: androidx.compose.ui.unit.IntSize,
                        space: androidx.compose.ui.unit.IntSize,
                        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                    ): androidx.compose.ui.unit.IntOffset {
                        val base = contentAlign.align(size, space, layoutDirection)
                        val hv = lineH.value
                        if (hv < 0f) return base
                        val y = kotlin.math.round(maxOf(0f, (hv - size.height) / 2f)).toInt().coerceIn(0, maxOf(0, space.height - size.height))
                        return androidx.compose.ui.unit.IntOffset(base.x, y)
                    }
                }
            }
            fun belowShift(): Float = if (!compact || lineH.value < 0f || boxH <= 0) 0f else lineH.value - boxH
            androidx.compose.animation.AnimatedContent(text, Modifier.graphicsLayer { alpha = DeskLyric.textAlpha }.hitTrack(compact) { hit.main = it }
                .then(if (compact) Modifier.onSizeChanged { boxH = it.height } else Modifier), transitionSpec = {
                // 手机上不做尺寸动画：悬浮窗跟着歌词大小变，换句时只变两次
                ((androidx.compose.animation.fadeIn(Motion.standard()) + androidx.compose.animation.slideInVertically(Motion.standard()) { it / 4 }) togetherWith
                    androidx.compose.animation.fadeOut(Motion.quick())).using(if (compact) null else androidx.compose.animation.SizeTransform())
            }, contentAlignment = lineAlign, label = "dl") { tx ->
                var lay by remember { mutableStateOf<TextLayoutResult?>(null) }
                Box(Modifier.then(if (compact) Modifier.onSizeChanged { if (tx == text) newH = it.height } else Modifier)
                    .padding(horizontal = inkInset), contentAlignment = Alignment.Center) {
                    if (DeskLyric.stroke) BasicText(tx, style = main.copy(color = ink, drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(mainStrokePx,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round)), maxLines = mainMax, overflow = TextOverflow.Ellipsis)
                    BasicText(tx, style = main.copy(color = Color.White), maxLines = mainMax, overflow = TextOverflow.Ellipsis, onTextLayout = {
                        lay = it
                        if (tx == text) { onMainLines(it.lineCount); sweep.laid(tx, it.inkWidth()) }
                    })
                    BasicText(tx, style = main.copy(color = accent), maxLines = mainMax, overflow = TextOverflow.Ellipsis, modifier = Modifier.drawWithContent {
                        val f = when {
                            tx != text || !DeskLyric.karaoke -> 1f
                            cur == null -> 0f
                            cur.words != null -> {
                                val nt = now.longValue
                                val ws = cur.words; val total = ws.sumOf { it.s.length }.coerceAtLeast(1)
                                var done = 0f
                                for (w in ws) { val wf = ((nt - w.t).toFloat() / w.d.coerceAtLeast(1)).coerceIn(0f, 1f); done += wf * w.s.length; if (wf < 1f) break }
                                done / total
                            }
                            else -> {
                                val nt = now.longValue
                                ((nt - cur.t).toFloat() / DeskSweep.lineMs(l, i)).coerceIn(0f, 1f)
                            }
                        }
                        if (f <= 0f) return@drawWithContent
                        if (f >= 1f) {
                            drawContent()
                            return@drawWithContent
                        }
                        val lr = lay ?: return@drawWithContent
                        // 两行时按字数比例先染满第一行再染第二行；只裁正在走的那条边，首字的出血保留
                        val n = lr.lineCount
                        val total = lr.inkWidth()
                        var rest = total * f
                        val bleed = inkInset.roundToPx().toFloat()
                        for (k in 0 until n) {
                            if (rest <= 0f) break
                            val left = lr.getLineLeft(k); val w = lr.getLineRight(k) - left
                            val top = if (k == 0) -bleed else lr.getLineTop(k)
                            val bottom = if (k == n - 1) size.height + bleed else lr.getLineBottom(k)
                            val right = if (rest >= w) size.width + bleed else left + rest
                            clipRect(left = if (k == 0) -bleed else left - bleed, top = top, right = right, bottom = bottom) { this@drawWithContent.drawContent() }
                            rest -= w
                        }
                    })
                }
            }
            if (DeskLyric.lineMode != 0 || sub.isNotEmpty()) {
                val st2 = remember(main, DeskLyric.size, DeskLyric.bold) {
                    main.copy(fontSize = (DeskLyric.size * .52f).sp, fontWeight = FontWeight(if (DeskLyric.bold) 600 else 400))
                }
                val showSub = sub.isNotEmpty()
                val subText = if (showSub) sub else " "
                // 翻译 / 下一句跟着主句一起换：淡入并从下面浮上来一点；不做尺寸动画，免得窗口和点击区域跟着抖
                androidx.compose.animation.AnimatedContent(subText, Modifier.padding(top = 2.dp).hitTrack(compact) { hit.sub = it }
                    .drawWithContent { translate(top = belowShift()) { this@drawWithContent.drawContent() } }.graphicsLayer { alpha = if (showSub) DeskLyric.textAlpha else 0f },
                    transitionSpec = {
                        ((androidx.compose.animation.fadeIn(Motion.standard()) + androidx.compose.animation.slideInVertically(Motion.standard()) { it / 3 }) togetherWith
                            androidx.compose.animation.fadeOut(Motion.quick())).using(null)
                    }, contentAlignment = contentAlign, label = "dl_sub") { sx ->
                    Box(Modifier.padding(horizontal = inkInset), contentAlignment = Alignment.Center) {
                        if (DeskLyric.stroke && sx.isNotBlank()) BasicText(sx, style = st2.copy(color = ink, drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(DeskLyric.size * .16f,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicText(sx, style = st2.copy(color = Color.White.copy(alpha = .9f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (compact) { Spacer(Modifier.height(4.dp)); Column(Modifier.fillMaxWidth().drawWithContent { translate(top = belowShift()) { this@drawWithContent.drawContent() } }) { bar() } }
        }
    }
}

/**
 * 桌面歌词出现时的入场：淡入，同时从 94% 放大到原大小；电脑版（[rise]）再从下面浮上来一点。
 * 缩放和位移只在绘制时做，不改排版：手机悬浮窗按歌词位置定窗口大小，排版一动窗口就会跟着变。
 * 动效形式选「关闭」时直接显示。
 */
@Composable internal fun Modifier.deskLyricEnter(rise: Boolean): Modifier {
    val a = remember { Animatable(if (AnimStyle.off) 1f else 0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, Motion.page()) }
    val risePx = if (rise) with(LocalDensity.current) { DESK_ENTER_RISE_DP.dp.toPx() } else 0f
    return graphicsLayer { alpha = a.value }.drawWithContent {
        val v = a.value
        if (v >= 1f) { drawContent(); return@drawWithContent }
        val s = DESK_ENTER_SCALE + (1f - DESK_ENTER_SCALE) * v
        withTransform({ translate(top = risePx * (1f - v)); scale(s, s, center) }) { this@drawWithContent.drawContent() }
    }
}
internal const val DESK_ENTER_SCALE = .94f
internal const val DESK_ENTER_RISE_DP = 10

/** 几行字加起来有多宽 */
private fun TextLayoutResult.inkWidth(): Float = (0 until lineCount).sumOf { (getLineRight(it) - getLineLeft(it)).toDouble() }.toFloat()

/** 桌面歌词控制条上的文字按钮 */
@Composable internal fun DeskLabelButton(label: String, on: Boolean = false, act: () -> Unit) {
    val p = c
    Box(Modifier.height(30.dp).defaultMinSize(minWidth = 30.dp).press(.92f) { act() }.background(if (on) p.p else Color.Transparent).nbf(1.dp, p.k)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { T(trKnown(label), 12, if (on) Color.White else p.k, 700, mono = true) }
}

/** 锁定后悬停：满 3 秒出现「解锁」和「回正」，之前显示倒计时条。经典样式和插件样式共用，放在 spacedBy 的 Row 里 */
@Composable internal fun DeskUnlockControls(unlockReady: Boolean, unlockProgress: Float) {
    if (!DeskLyric.locked) return
    val p = c
    if (unlockReady) {
        DeskLabelButton("解锁桌面歌词", true) { DeskLyric.locked = false; DeskLyric.save() }
        DeskLabelButton("回正") { DeskLyric.resetPos() }
    } else if (unlockProgress > 0.1f) {
        val remain = kotlin.math.ceil((1f - unlockProgress) * 3f).toInt().coerceIn(1, 3)
        Column(Modifier.background(p.page.copy(alpha = .85f)).nbf(1.dp, p.k).padding(horizontal = 10.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            T(tr("保持悬停 ${remain}s 解锁"), 11, p.k, 700, mono = true)
            Spacer(Modifier.height(2.dp))
            Box(Modifier.width(96.dp).height(2.dp).background(p.l2)) {
                Box(Modifier.fillMaxWidth(unlockProgress.coerceIn(0f, 1f)).fillMaxHeight().background(p.p))
            }
        }
    }
}

/** Discord 状态（电脑版）：在 Discord 上显示正在听什么 */
object DiscordPref {
    var on by mutableStateOf(false)
    var clientId by mutableStateOf("")
    var status by mutableStateOf("")   // 连接状态，给设置页看
    private val k get() = Plat.prefs("ui")
    fun load() { on = k.getBoolean("dc_on", false); clientId = k.getString("dc_id", "") ?: "" }
    fun save() { k.edit().putBoolean("dc_on", on).putString("dc_id", clientId).apply() }
}
