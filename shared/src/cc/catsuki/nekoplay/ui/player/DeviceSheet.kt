package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** 播放设备图标（显示器 + 音箱） */
const val DEVICE_ICON = "s|M3 5h12v9H3zM7 18h4M9 14v4M18 6h3v12h-3zM19.5 15h.01"
/** 投放设备（电视 + 信号） */
private const val CAST_ICON = "s|M3 6h18v11H3zM8 21h8M5 3.5c4.5-1.5 9.5-1.5 14 0"
private const val BT_ICON = "s|M7 7l10 10-5 4V3l5 4L7 17"
/** AirPlay（屏幕 + 三角） */
private const val AIRPLAY_ICON = "s|M6 17H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1h16a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1h-2M12 15l5 6H7z"
/** 耳机（蓝牙 / 有线 / USB 输出） */
private const val HEADPHONE_ICON = "s|M4 15v-3a8 8 0 0 1 16 0v3M4 15h3v6H4zM17 15h3v6h-3z"
/** 手机扬声器 */
private const val SPEAKER_ICON = "s|M7 2h10v20H7zM11 18h2"
/** 车载 */
private const val CAR_ICON = "s|M5 16V11l2-5h10l2 5v5zM3 16h18v3H3zM7.5 13.5h.01M16.5 13.5h.01"
internal const val VOL_ICON = "s|M4 9h4l5-4v14l-5-4H4zM16 9c1.3 1.6 1.3 4.4 0 6M18.5 6.5c2.7 3 2.7 8 0 11"

/**
 * 打开「播放设备」面板（#107）：当前设备 + 音量 + 选择设备（本机、远端会话、插件报的投放设备、安卓蓝牙）。
 * 选远端后，播放条、播放页、系统媒体控件、快捷键都改为显示和控制那台设备；随时可以切回本机。
 */
fun deviceSheet(nav: Nav) {
    nav.sheet = null
    nav.devices = true
}

/** 设备面板的音量：本机调播放器音量，远端发 volume 命令（那台设备声明支持才有） */
object DeviceVolume {
    fun supported(a: Remote.Session?): Boolean = a == null || ("volume" in a.ops && a.connected)
    fun value(a: Remote.Session?): Float = if (a == null) Vol.v else a.volume.takeIf { it >= 0f } ?: .5f
    fun set(a: Remote.Session?, v: Float, done: Boolean) {
        val x = v.coerceIn(0f, 1f)
        if (a == null) Vol.set(x, save = done)
        else if (done) Remote.send(a, JSONObject().put("op", "volume").put("volume", x.toDouble()))
    }
    /** 快捷键加减音量：正在控制哪台就调哪台，那台不支持时 [Remote.send] 会提示 */
    fun step(d: Float) { val a = Remote.active.value; set(a, value(a) + d, true) }
}

/** 手机从底部滑上来，宽屏在中间弹出 */
@Composable fun DevicePanel(wide: Boolean) {
    val nav = LocalNav.current
    val p = c
    val spotify = nav.player && PlayerLayout.spotify && !wide
    LaunchedEffect(nav.devices) { if (nav.devices) { CastTargets.refresh(); AudioOut.refresh() } }
    AnimatedVisibility(nav.devices, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(0x80000000)).pointerInput(Unit) { detectTapGestures { nav.devices = false } })
    }
    AnimatedVisibility(nav.devices, Modifier.fillMaxSize(),
        enter = if (wide) fadeIn(Motion.standard()) + scaleIn(Motion.standard(), .96f) else slideInVertically(sp) { it },
        exit = if (wide) fadeOut(Motion.quick()) else slideOutVertically(sp) { it }) {
        val pull = rememberPanelPull(Unit, nav.devices) { nav.devices = false }
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = if (wide) Alignment.Center else Alignment.BottomCenter) {
            Column((if (wide) Modifier.widthIn(max = 420.dp).fillMaxWidth() else Modifier.fillMaxWidth()).heightIn(max = maxHeight * .85f)
                .then(if (wide) Modifier else Modifier.panelPull(pull))
                .then(if (spotify) Modifier.clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).height(maxHeight * .70f) else Modifier)
                .background(if (spotify && p.dark) Color(0xFF202020) else p.sheet).drawBehind { if (!spotify && !Look.flat) drawRect(p.k, size = Size(size.width, 3.dp.toPx())) }
                .pointerInput(Unit) { detectTapGestures { } }) {
                if (spotify) SpGrip() else if (!wide) PanelGrip()
                Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 8.dp, top = if (wide) 8.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (spotify) T("Connect", 22, p.k, 800, modifier = Modifier.weight(1f))
                    else NavLabel("NOW PLAYING ON", modifier = Modifier.weight(1f))
                    CloseBtn { nav.devices = false }
                }
                Column(Modifier.weight(1f, fill = spotify).verticalScroll(rememberScrollState())) { DeviceContent(spotify) }
                if (spotify && "bluetooth" in Plat.impl.systemPanels) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(54.dp).clip(RoundedCornerShape(10.dp))
                        .background(p.l1).press { Plat.impl.openSystemPanel("bluetooth") }, contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NIcon(BT_ICON, 21.dp, p.k)
                            Spacer(Modifier.width(8.dp))
                            T(tr("连接蓝牙设备"), 14, p.k, 700)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (!wide) Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

/** 标题行以下的内容：当前设备、音量、选择设备 */
@Composable fun DeviceContent(spotify: Boolean = false) {
    val p = c
    val list by Remote.sessions.collectAsState()
    val cur by Remote.active.collectAsState()
    val casts by CastTargets.devices.collectAsState()
    val searching by CastTargets.searching.collectAsState()
    val panels = Plat.impl.systemPanels
    val outs = AudioOut.outputs
    val route = AudioOut.route
    // 当前设备
    val a = cur
    val col = when { a == null -> p.k; a.connected -> p.p; else -> p.bad }
    // 本机播放、声音走蓝牙 / 耳机 / 车载时，这里直接显示那台输出设备
    val viaOut = a == null && route.kind in OUT_KINDS
    val info = if (spotify) Modifier.padding(horizontal = Sz.PAGE).clip(RoundedCornerShape(14.dp)).background(p.l1) else Modifier
    Row(Modifier.fillMaxWidth().then(info).padding(horizontal = Sz.PAGE).padding(top = if (spotify) 8.dp else 0.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(Sz.HIT).background(p.l2), contentAlignment = Alignment.Center) { NIcon(if (viaOut) outIcon(route.kind) else DEVICE_ICON, 22.dp, if (viaOut) p.p else col) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            T(a?.name ?: if (viaOut) outName(route) else DeviceIdentity.name, Fs.TITLE, p.k, 700)
            if (spotify) {
                val song by Now.state.collectAsState()
                song.current?.let { T(it.title + " · " + it.artist, 13, if (p.dark) Color(0xFF1ED760) else Color(0xFF087638), 600) }
            }
            T(when { a == null -> localStatus(); a.connected -> sessionStatus(a); else -> tr("已断开") + a.error.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty() },
                Fs.SUB, if (a != null && !a.connected) p.bad else p.s)
        }
    }
    if (DeviceVolume.supported(a)) VolumeRow(a)
    Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(if (Look.flat) Color.Transparent else p.l2))
    Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = Sz.PAGE, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        T(tr("选择设备"), Fs.SUB, p.s, 700)
        if (searching) { Spacer(Modifier.width(8.dp)); Spinner(12.dp) }
    }
    DeviceRow(DEVICE_ICON, tr("这台设备"), DeviceIdentity.name, on = a == null && outs.size < 2) { Remote.select(null) }
    // 这台设备的声音从哪出（安卓）：已连的蓝牙 / 耳机和本机扬声器都列在下面，点一下就切过去；只有扬声器时不列
    if (outs.size > 1) outs.forEach { o ->
        DeviceRow(outIcon(o.kind), outName(o), null, on = a == null && o.id == route.id, indent = true) {
            if (a != null) Remote.select(null)
            AudioOut.choose(o)
        }
    }
    list.forEach { s ->
        val sub = (if (!s.connected) tr("已断开") else if (s.cast) sessionStatus(s) else tr("已连接")) + s.error.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        DeviceRow(DEVICE_ICON, s.name, sub, on = a?.key == s.key, bad = !s.connected) { Remote.select(s.key) }
        if (s.actions.isNotEmpty()) Row(Modifier.padding(start = Sz.PAGE + Sz.HIT + 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.actions.forEach { (id, label) -> SmallBtn(label) { Remote.send(s, JSONObject().put("op", "action").put("id", id)) } }
        }
    }
    // 投放是另起一路，和上面「在哪台设备上控制」可以同时成立：正在投放的标蓝写「正在投放」，不打勾
    casts.forEach { d ->
        val sub = listOfNotNull(tr("正在投放").takeIf { d.active }, d.sub.ifEmpty { null }).joinToString(" · ")
        DeviceRow(CAST_ICON, d.name, sub, on = d.active, chevron = true) { CastTargets.select(d) }
    }
    if (!spotify && "bluetooth" in panels) DeviceRow(BT_ICON, tr("连接蓝牙设备"), null, chevron = true) { Plat.impl.openSystemPanel("bluetooth") }
    // AirPlay（iOS，#145）：系统列表里选设备，切回本机也在那里选；这一路只管声音从哪出，和上面的远端控制互不影响
    if (AudioOut.pickable) {
        val r = AudioOut.route
        DeviceRow(AIRPLAY_ICON, "AirPlay", if (r.airplay) tr("正在播放") + " · " + r.name else tr("当前输出") + " · " + r.name.ifEmpty { tr("这台设备") },
            on = r.airplay, chevron = true) { Plat.impl.openSystemPanel(AudioOut.AIRPLAY) }
        if (r.airplay) AirPlayTuneRow(r)
    }
    if (list.isEmpty() && casts.isEmpty() && !searching) {
        Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            T(tr("未发现设备？请把设备和本机连到同一个 Wi-Fi"), Fs.SUB, p.s, lines = 2, modifier = Modifier.weight(1f))
            if ("wifi" in panels) SmallBtn("去设置") { Plat.impl.openSystemPanel("wifi") }
        }
    }
}

/** 本机播放时的状态：声音走 AirPlay 时写出那台设备，走蓝牙 / 耳机 / 车载时写明走的哪一路 */
private fun localStatus(): String {
    val r = AudioOut.route
    return when (r.kind) {
        AudioOut.AIRPLAY -> tr("正在通过 AirPlay 播放") + " · " + r.name
        AudioOut.BLUETOOTH -> tr("正在通过蓝牙播放")
        AudioOut.WIRED -> tr("正在通过耳机播放")
        AudioOut.CAR -> tr("正在通过车载音响播放")
        else -> tr("正在本机播放")
    }
}

/** 设备面板直接显示成「输出设备」的几种输出（AirPlay 另有一行） */
private val OUT_KINDS = setOf(AudioOut.BLUETOOTH, AudioOut.WIRED, AudioOut.CAR)

private fun outIcon(kind: String) = when (kind) {
    AudioOut.BLUETOOTH, AudioOut.WIRED -> HEADPHONE_ICON
    AudioOut.CAR -> CAR_ICON
    AudioOut.AIRPLAY -> AIRPLAY_ICON
    else -> SPEAKER_ICON
}

/** 输出的名字：系统没给名字时按种类叫（本机扬声器、有线耳机…） */
private fun outName(r: AudioOut.Route) = r.name.ifEmpty {
    when (r.kind) {
        AudioOut.BLUETOOTH -> tr("蓝牙设备")
        AudioOut.WIRED -> tr("有线耳机")
        AudioOut.CAR -> tr("车载音响")
        else -> tr("本机扬声器")
    }
}

/** AirPlay 设备的歌词微调：系统已经按缓冲补偿过，听着还差一点时再调，每台设备单独记 */
@Composable private fun AirPlayTuneRow(r: AudioOut.Route) {
    val p = c
    val ms = AudioOut.tuneOf(r)
    // 和歌词偏移面板一个读法：[ − ] 读数 [ + ]，正数 = 歌词提前
    Row(Modifier.fillMaxWidth().padding(start = Sz.PAGE + Sz.HIT + 12.dp, end = Sz.PAGE, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        T(tr("歌词同步"), Fs.META, p.s, 700, modifier = Modifier.weight(1f))
        OffsetStepper(ms, AudioOut.STEP, AudioOut.MAX, "按系统补偿") { AudioOut.setTune(r, it) }
        if (ms != 0L) IconHit(NIcons.close, Sz.ICON_CLOSE, p.s) { AudioOut.setTune(r, 0) }
    }
}

/** 一行设备：图标 + 名字 / 说明 + 右边的勾或 › */
@Composable private fun DeviceRow(icon: String, title: String, sub: String?, on: Boolean = false, bad: Boolean = false, chevron: Boolean = false,
                                  indent: Boolean = false, onClick: () -> Unit) {
    val p = c
    val fg = when { bad -> p.bad; on -> p.p; else -> p.k }
    // indent：「这台设备」下面的输出，往里缩一格、矮一点
    Row(Modifier.fillMaxWidth().heightIn(min = if (indent) 48.dp else 56.dp).press(onClick = onClick)
        .padding(start = Sz.PAGE + if (indent) Sz.HIT * .5f else 0.dp, end = Sz.PAGE), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(Sz.HIT), contentAlignment = Alignment.Center) { NIcon(icon, 20.dp, fg) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            T(title, Fs.BODY, fg, if (on) 700 else 400)
            if (!sub.isNullOrEmpty()) T(sub, Fs.META, when { bad -> p.bad; on && chevron -> p.p; else -> p.s })
        }
        if (chevron) NIcon(NIcons.chevronRight, 16.dp, if (on) p.p else p.s)
        else if (on) CheckMark()
    }
}

/** 音量：拖动时本机马上生效，远端松手才发出去 */
@Composable private fun VolumeRow(a: Remote.Session?) {
    val p = c
    var v by remember(a?.key) { mutableFloatStateOf(DeviceVolume.value(a)) }
    LaunchedEffect(a?.key, a?.volume) { v = DeviceVolume.value(a) }
    Row(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(Sz.HIT), contentAlignment = Alignment.Center) { NIcon(VOL_ICON, 18.dp, p.s) }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) { NSlider(v, 0f..1f, onDone = { DeviceVolume.set(a, v, true) }, stableDrag = true) { v = it; DeviceVolume.set(a, it, false) } }
        Spacer(Modifier.width(12.dp))
        T("${(v * 100).toInt()}", Fs.META, p.s, mono = true, modifier = Modifier.width(28.dp))
    }
}

/** 搜索中的小转圈；关掉动画时是一段静止的弧 */
@Composable private fun Spinner(size: Dp) {
    val p = c
    val turn = if (AnimStyle.off) null else rememberInfiniteTransition(label = "spin")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "r")
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = turn?.value ?: 0f }) {
        drawArc(p.s, 0f, 270f, false, style = Stroke(1.5.dp.toPx()))
    }
}

/** 连着的远端会话怎么称呼：投放写「正在投放」，设备报不出进度时补一句（#143） */
private fun sessionStatus(a: Remote.Session): String =
    (if (a.cast) tr("正在投放") else tr("正在控制")) + if (!a.posKnown) " · " + tr("设备没有报告进度") else ""

/** 声音现在放到了哪台别的设备上：正在控制的、正在投放的、AirPlay；就在本机放时是 null */
internal fun deviceNow(): String? = Remote.active.value?.name ?: CastTargets.devices.value.firstOrNull { it.active }?.name
    ?: AudioOut.route.takeIf { it.airplay }?.name?.ifEmpty { null }

/** 播放设备按钮现在出不出现。iOS 能选 AirPlay，一直在；迷你播放条（[mini]）上只在正在用 AirPlay 时出现，免得挤 */
@Composable internal fun deviceBtnShown(mini: Boolean = false): Boolean {
    val list by Remote.sessions.collectAsState()
    val cur by Remote.active.collectAsState()
    return list.isNotEmpty() || cur != null || CastTargets.available || AudioOut.route.airplay || (!mini && (AudioOut.pickable || AudioOut.outputs.size > 1))
}

/** 播放条 / 播放页上的设备按钮：没有远端会话、也没有投放插件时不显示；正在控制远端时高亮并显示设备名 */
@Composable fun DeviceBtn(size: Dp = 44.dp, label: Boolean = false, mini: Boolean = false, modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    val cur by Remote.active.collectAsState()
    val air = AudioOut.route.airplay
    if (!deviceBtnShown(mini)) return
    val col = when { cur == null -> if (air) c.p else c.k; cur!!.connected -> c.p; else -> c.bad }
    Row(modifier.height(size).press(haptic = true) { deviceSheet(nav) }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size * .5f), contentAlignment = Alignment.Center) { NIcon(DEVICE_ICON, size * .5f, col) }
        if (label && cur != null) {
            Spacer(Modifier.width(6.dp))
            val now = cur!!
            T((if (now.cast && now.connected) tr("正在投放") + " · " else "") + now.name + if (!now.connected) " · " + tr("已断开") else "", 12, col, 700,
                modifier = Modifier.widthIn(max = 180.dp))
        }
        if (label && cur == null && air) {
            Spacer(Modifier.width(6.dp))
            T(AudioOut.route.name, 12, col, 700, modifier = Modifier.widthIn(max = 140.dp))
        }
    }
}
