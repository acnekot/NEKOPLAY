package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import cc.catsuki.nekoplay.ui.settings.menu
import java.awt.Cursor
import java.awt.MouseInfo

/**
 * 自绘标题栏（参考 Hydrogen 的样式）：和窗口同底色、不画分隔线；
 * 左边粗体 NEKOPLAY，右边头像（点了进设置）和细线条的 最小化 / 最大化 / 关闭。
 * 空白处可以拖动窗口，双击最大化 / 还原。
 */
@Composable fun FrameWindowScope.TitleBar(state: WindowState, onClose: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val max = WinFrame.maxed || WinFrame.half != 0
    fun toggleMax() { if (max) WinFrame.restore(window) else WinFrame.maximize(window) }
    // 整条标题栏都能拖（按钮、头像除外）；双击最大化 / 还原。只有未拖动且两次点击位置相近才算双击
    var lastTapAt by remember { mutableStateOf(0L) }
    var lastTapX by remember { mutableStateOf(0) }
    var lastTapY by remember { mutableStateOf(0) }
    val side = SidePref.active != 0
    Box(Modifier.fillMaxWidth().height(60.dp).pointerInput(max, side) {
        // 侧拉模式：窗口位置固定，不能拖也不能最大化
        if (side) return@pointerInput
        awaitEachGesture {
            awaitFirstDown()
            val start = MouseInfo.getPointerInfo().location
            var w0 = window.location
            var moved = false
            var lastWinX = w0.x
            var lastWinY = w0.y
            while (true) {
                val ev = awaitPointerEvent()
                if (ev.changes.none { it.pressed }) break
                val p0 = MouseInfo.getPointerInfo().location
                val dx = p0.x - start.x; val dy = p0.y - start.y
                if (!moved && dx * dx + dy * dy < 16) continue
                if (!moved && (WinFrame.maxed || WinFrame.half != 0)) {
                    // 最大化 / 贴边时拖动：还原成原来的大小，鼠标仍按比例落在标题栏同一位置
                    val b = window.bounds
                    val fx = (start.x - b.x).toFloat() / b.width.coerceAtLeast(1)
                    WinFrame.restore(window, keepPos = false)
                    val r = window.bounds
                    window.setLocation(start.x - (r.width * fx).toInt(), start.y - (start.y - b.y))
                    w0 = window.location
                    lastWinX = w0.x; lastWinY = w0.y
                }
                moved = true
                val nx = w0.x + dx; val ny = w0.y + dy
                if (nx != lastWinX || ny != lastWinY) {
                    // macOS：直接让 NSWindow 跟手（合并成最新位置、同一时间只排一个），见 MacWindowMove
                    if (MacWindowMove.on) MacWindowMove.moveTo(window, nx, ny) else window.setLocation(nx, ny)
                    lastWinX = nx; lastWinY = ny
                }
                WinFrame.preview(p0, window)
                ev.changes.forEach { it.consume() }
            }
            if (moved) {
                lastTapAt = 0L
                // macOS 松手时经 AWT 再落一次最终位置，保证 window.bounds 和屏幕上一致（下面的贴边判断要用）
                if (MacWindowMove.on) window.setLocation(lastWinX, lastWinY)
                // 松手：拖到屏幕顶边 = 最大化，拖到左 / 右边 = 占半屏（和 Windows 的贴边一样，但不会盖住任务栏）
                WinFrame.drop(window, MouseInfo.getPointerInfo().location)
            } else {
                val now = System.currentTimeMillis()
                val dx = start.x - lastTapX; val dy = start.y - lastTapY
                if (now - lastTapAt < 350 && dx * dx + dy * dy <= 100) {
                    lastTapAt = 0L
                    toggleMax()
                } else {
                    lastTapAt = now; lastTapX = start.x; lastTapY = start.y
                }
            }
        }
    }) {
        val traffic = UiPref.isMac && UiPref.macTrafficLights
        Row(Modifier.fillMaxSize().padding(start = if (traffic) 16.dp else 26.dp, end = if (traffic) 16.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (traffic) {
                MacTrafficLights(
                    side = side,
                    onClose = onClose,
                    onMin = { MacWindow.minimize(window) { state.isMinimized = true } },
                    onMax = { toggleMax() },
                )
                Spacer(Modifier.width(16.dp))
            }
            // 右键 NEKOPLAY：侧拉模式菜单
            T("NEKOPLAY", Fs.HEAD + 2, w = 900, ls = .01f, modifier = Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed && Features.on("side")) { e.changes.forEach { it.consume() }; SidePref.menu(nav) }
                    }
                }
            }.press { nav.switchRoot(targetTab = 0) })
            if (Screen.wide && !side && !nav.player) {
                Spacer(Modifier.width(12.dp))
                val canBack = nav.canPageBack
                val canFwd = nav.canForward
                TipBox(if (canBack) "后退 (Alt+←)" else "", below = true) {
                    Box(
                        Modifier.size(30.dp).then(if (canBack) Modifier.press(.92f) { nav.pageBack() } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) { NIcon(NIcons.back, 16.dp, if (canBack) p.k else p.k.copy(alpha = .26f)) }
                }
                Spacer(Modifier.width(2.dp))
                TipBox(if (canFwd) "前进 (Alt+→)" else "", below = true) {
                    Box(
                        Modifier.size(30.dp).then(if (canFwd) Modifier.press(.92f) { nav.goForward() } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) { NIcon(NIcons.chevronRight, 16.dp, if (canFwd) p.k else p.k.copy(alpha = .26f)) }
                }
            }
            Spacer(Modifier.weight(1f))
            TopActions(40.dp, 20.dp, 28.dp)
            if (traffic) {
                if (side) {
                    Spacer(Modifier.width(10.dp))
                    CaptionClick(onClick = { SidePref.exit?.invoke() }) { col ->
                        if (SidePref.active < 0) { line(col, -4f, -7f, 4f, 0f); line(col, 4f, 0f, -4f, 7f) }
                        else { line(col, 4f, -7f, -4f, 0f); line(col, -4f, 0f, 4f, 7f) }
                    }
                }
            } else {
                Spacer(Modifier.width(10.dp))
                if (!side) CaptionClick(onClick = { MacWindow.minimize(window) { state.isMinimized = true } }) { col -> line(col, -8f, 0f, 8f, 0f) }
                // 侧拉模式：这个位置换成「退出侧拉」（两个方框 → 一个箭头）
                if (side) CaptionClick(onClick = { SidePref.exit?.invoke() }) { col -> if (SidePref.active < 0) { line(col, -4f, -7f, 4f, 0f); line(col, 4f, 0f, -4f, 7f) } else { line(col, 4f, -7f, -4f, 0f); line(col, -4f, 0f, 4f, 7f) } }
                else CaptionClick(onClick = { toggleMax() }) { col ->
                    if (!max) square(col, 0f, 0f, 14f)
                    else { square(col, -2f, 2f, 11f); line(col, -3f, -6f, 6f, -6f); line(col, 6f, -6f, 6f, 3f) }
                }
                CaptionClick(hoverFg = Color(0xFFE81123), onClick = onClose) { col -> line(col, -8f, -8f, 8f, 8f); line(col, 8f, -8f, -8f, 8f) }
            }
        }
    }
}

/** macOS 风格左上角红黄绿三键：悬停任意一颗时三颗同时显出符号，即时响应开关 */
@Composable private fun MacTrafficLights(side: Boolean, onClose: () -> Unit, onMin: () -> Unit, onMax: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hover by src.collectIsHoveredAsState()
    val closeClick by rememberUpdatedState(onClose)
    val minClick by rememberUpdatedState(onMin)
    val maxClick by rememberUpdatedState(onMax)
    val disabledBg = Color(0x44808080)
    Row(Modifier.hoverable(src).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TrafficDot(Color(0xFFFF5F57), Color(0xFF4D0000), hover, enabled = true, onClick = { closeClick() }) { col ->
            val r = 2.6f * 1.dp.toPx(); val cx = size.width / 2; val cy = size.height / 2; val sw = 1.25f * 1.dp.toPx()
            drawLine(col, Offset(cx - r, cy - r), Offset(cx + r, cy + r), sw)
            drawLine(col, Offset(cx + r, cy - r), Offset(cx - r, cy + r), sw)
        }
        TrafficDot(if (side) disabledBg else Color(0xFFFEBC2E), Color(0xFF995700), hover, enabled = !side, onClick = { minClick() }) { col ->
            val r = 3.2f * 1.dp.toPx(); val cx = size.width / 2; val cy = size.height / 2
            drawLine(col, Offset(cx - r, cy), Offset(cx + r, cy), 1.3f * 1.dp.toPx())
        }
        TrafficDot(if (side) disabledBg else Color(0xFF28C840), Color(0xFF006500), hover, enabled = !side, onClick = { maxClick() }) { col ->
            val r = 2.8f * 1.dp.toPx(); val cx = size.width / 2; val cy = size.height / 2; val sw = 1.25f * 1.dp.toPx()
            drawLine(col, Offset(cx - r, cy), Offset(cx + r, cy), sw)
            drawLine(col, Offset(cx, cy - r), Offset(cx, cy + r), sw)
        }
    }
}

@Composable private fun TrafficDot(
    fill: Color,
    glyphColor: Color,
    showGlyph: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    glyph: DrawScope.(Color) -> Unit,
) {
    Box(
        Modifier.size(12.dp)
            .then(if (enabled) Modifier.handCursor().pointerInput(Unit) { detectTapGestures { onClick() } } else Modifier)
            .drawBehind {
                val r = size.minDimension / 2f
                drawCircle(fill, r)
                drawCircle(Color(0x26000000), r - 0.3f.dp.toPx(), style = Stroke(0.6f.dp.toPx()))
                if (showGlyph && enabled) glyph(glyphColor)
            },
    )
}

/** 标题栏按钮：48 宽，悬停变色；图标以按钮中心为原点、单位 dp 画线 */
@Composable private fun CaptionClick(hoverFg: Color? = null, onClick: () -> Unit, icon: DrawScope.(Color) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hover by src.collectIsHoveredAsState()
    val click by rememberUpdatedState(onClick)
    // 细线图标、无底色；悬停时变成主题色（关闭键变红）
    val fg = if (hover) hoverFg ?: c.p else c.k
    Box(Modifier.width(48.dp).fillMaxHeight().hoverable(src).handCursor()
        .pointerInput(Unit) { detectTapGestures { click() } }.drawBehind { icon(fg) })
}

private fun DrawScope.line(col: Color, x1: Float, y1: Float, x2: Float, y2: Float) {
    val cx = size.width / 2; val cy = size.height / 2; val d = 1.dp.toPx()
    drawLine(col, Offset(cx + x1 * d, cy + y1 * d), Offset(cx + x2 * d, cy + y2 * d), 1.6f * d)
}
private fun DrawScope.square(col: Color, ox: Float, oy: Float, s: Float) {
    val d = 1.dp.toPx(); val cx = size.width / 2 + ox * d; val cy = size.height / 2 + oy * d
    drawRect(col, Offset(cx - s / 2 * d, cy - s / 2 * d), Size(s * d, s * d), style = Stroke(1.6f * d))
}

/** 无边框窗口拖边 / 拖角改大小（最大化时不生效） */
@Composable fun FrameWindowScope.ResizeEdges(state: WindowState) {
    if (WinFrame.maxed || WinFrame.half != 0 || SidePref.active != 0) return
    val e = 5.dp
    Box(Modifier.fillMaxSize()) {
        Edge(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(e), Cursor.N_RESIZE_CURSOR, top = true)
        Edge(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(e), Cursor.S_RESIZE_CURSOR, bottom = true)
        Edge(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(e), Cursor.W_RESIZE_CURSOR, left = true)
        Edge(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(e), Cursor.E_RESIZE_CURSOR, right = true)
        val k = 10.dp
        Edge(Modifier.align(Alignment.TopStart).size(k), Cursor.NW_RESIZE_CURSOR, top = true, left = true)
        Edge(Modifier.align(Alignment.TopEnd).size(k), Cursor.NE_RESIZE_CURSOR, top = true, right = true)
        Edge(Modifier.align(Alignment.BottomStart).size(k), Cursor.SW_RESIZE_CURSOR, bottom = true, left = true)
        Edge(Modifier.align(Alignment.BottomEnd).size(k), Cursor.SE_RESIZE_CURSOR, bottom = true, right = true)
    }
}

@Composable private fun FrameWindowScope.Edge(m: Modifier, cursor: Int, top: Boolean = false, bottom: Boolean = false, left: Boolean = false, right: Boolean = false) {
    Box(m.pointerHoverIcon(PointerIcon(Cursor(cursor))).pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent()
                if (down.changes.none { it.pressed }) continue
                val start = MouseInfo.getPointerInfo().location
                val b0 = window.bounds
                val minW = window.minimumSize.width; val minH = window.minimumSize.height
                var lastX = b0.x; var lastY = b0.y; var lastW = b0.width; var lastH = b0.height
                var pendX = lastX; var pendY = lastY; var pendW = lastW; var pendH = lastH
                val stepNs = if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) 15_000_000L else 7_500_000L
                var lastApplyNs = 0L
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.any { it.pressed }
                    val now = MouseInfo.getPointerInfo().location
                    val dx = now.x - start.x; val dy = now.y - start.y
                    var x = b0.x; var y = b0.y; var w = b0.width; var h = b0.height
                    if (right) w = maxOf(minW, b0.width + dx)
                    if (bottom) h = maxOf(minH, b0.height + dy)
                    if (left) { w = maxOf(minW, b0.width - dx); x = b0.x + b0.width - w }
                    if (top) { h = maxOf(minH, b0.height - dy); y = b0.y + b0.height - h }
                    pendX = x; pendY = y; pendW = w; pendH = h
                    if (!pressed) {
                        if (pendX != lastX || pendY != lastY || pendW != lastW || pendH != lastH) {
                            window.setBounds(pendX, pendY, pendW, pendH)
                        }
                        break
                    }
                    ev.changes.forEach { it.consume() }
                    val tNs = System.nanoTime()
                    // Windows D3D SwapChain 重建成本较高，按 ~60Hz 节流避免积压卡顿；macOS/Linux 按 ~120Hz 节流
                    if ((pendX != lastX || pendY != lastY || pendW != lastW || pendH != lastH) && tNs - lastApplyNs >= stepNs) {
                        window.setBounds(pendX, pendY, pendW, pendH)
                        lastX = pendX; lastY = pendY; lastW = pendW; lastH = pendH
                        lastApplyNs = tNs
                    }
                }
            }
        }
    })
}

/**
 * 无边框窗口的最大化 / 贴边：系统的「最大化」会把任务栏盖住，所以自己算屏幕的可用区域（去掉任务栏）来摆窗口。
 * half：0 不贴边，-1 左半屏，1 右半屏。
 */
object WinFrame {
    var maxed by mutableStateOf(false)
    var half by mutableIntStateOf(0)
    private var normal: java.awt.Rectangle? = null

    /** 某个点所在屏幕的可用区域（去掉任务栏） */
    fun usable(at: java.awt.Point? = null, w: java.awt.Window? = null): java.awt.Rectangle {
        val ge = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
        val gc = at?.let { p -> ge.screenDevices.map { it.defaultConfiguration }.firstOrNull { it.bounds.contains(p) } } ?: w?.graphicsConfiguration ?: ge.defaultScreenDevice.defaultConfiguration
        val b = gc.bounds; val ins = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
        return java.awt.Rectangle(b.x + ins.left, b.y + ins.top, b.width - ins.left - ins.right, b.height - ins.top - ins.bottom)
    }
    private fun remember(w: java.awt.Window) { if (!maxed && half == 0) normal = w.bounds }

    fun maximize(w: java.awt.Window, at: java.awt.Point? = null) { remember(w); w.bounds = usable(at, w); maxed = true; half = 0 }
    fun snap(w: java.awt.Window, side: Int, at: java.awt.Point) {
        remember(w); val u = usable(at, w)
        w.bounds = java.awt.Rectangle(if (side < 0) u.x else u.x + u.width / 2, u.y, u.width / 2, u.height); half = side; maxed = false
    }
    fun restore(w: java.awt.Window, keepPos: Boolean = true) {
        normal?.let { n -> w.bounds = if (keepPos) n else java.awt.Rectangle(w.x, w.y, n.width, n.height) }
        maxed = false; half = 0
    }
    /** 拖动中记录当前命中的贴边预览（0 无，1 最大化，-1 左半屏，2 右半屏） */
    var snapZone by mutableIntStateOf(0)
    fun preview(p: java.awt.Point, w: java.awt.Window? = null) {
        val u = usable(p, w)
        snapZone = when {
            p.y <= u.y + 2 -> 1
            p.x <= u.x + 2 -> -1
            p.x >= u.x + u.width - 3 -> 2
            else -> 0
        }
    }
    fun drop(w: java.awt.Window, p: java.awt.Point) {
        snapZone = 0
        val u = usable(p, w)
        when {
            p.y <= u.y + 2 -> maximize(w, p)
            p.x <= u.x + 2 -> snap(w, -1, p)
            p.x >= u.x + u.width - 3 -> snap(w, 1, p)
            // 标题栏拖到屏幕上方外面了：拉回来，保证还能抓到
            w.y < u.y -> w.setLocation(w.x, u.y)
        }
    }
}

/**
 * macOS 拖动标题栏：不再每个鼠标事件都调一次 window.setLocation。
 * AWT 在 macOS 上的 setLocation 是把「setFrame:display:YES + 回调 Java 同步位置」异步排到 AppKit 主线程，
 * 鼠标事件比主线程处理得快时（高回报率触控板、虚拟机、主线程正忙着画模糊背景）这些请求会排队，窗口就落后于鼠标、一顿一顿地追。
 * 这里改成：只记下最新目标位置，主线程上同一时间最多排一个移动任务，执行时直接取最新位置调 setFrameTopLeftPoint:，
 * 不强制重画；AWT 通过 windowDidMove 自己同步 bounds。拿不到 NSWindow 时退回 setLocation。
 */
internal object MacWindowMove {
    @com.sun.jna.Structure.FieldOrder("x", "y")
    class NSPoint(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0) : com.sun.jna.Structure(), com.sun.jna.Structure.ByValue

    private class Target(val w: java.awt.Window, val x: Int, val y: Int, val primaryH: Int)
    private val target = java.util.concurrent.atomic.AtomicReference<Target?>()
    private val queued = java.util.concurrent.atomic.AtomicBoolean(false)
    // 只在主线程上读写：拖动期间不用每次都反射去找 NSWindow
    private var cachedWin: java.awt.Window? = null
    private var cachedNs: com.sun.jna.Pointer? = null

    val on: Boolean get() = MacObjC.isMac && MacObjC.ok && MacObjC.canMain

    fun moveTo(w: java.awt.Window, x: Int, y: Int) {
        // AWT 的屏幕坐标以主屏左上角为原点、y 向下；Cocoa 以主屏左下角为原点、y 向上（AWT 自己也是按主屏高度换算）
        val ph = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds.height
        target.set(Target(w, x, y, ph))
        if (queued.compareAndSet(false, true)) pump()
    }

    private fun pump(): Unit = MacObjC.main {
        target.getAndSet(null)?.let { t ->
            val ns = (if (cachedWin === t.w && t.w.isDisplayable) cachedNs else null) ?: MacObjC.nsWindow(t.w)?.also { cachedWin = t.w; cachedNs = it }
            if (ns != null) MacObjC.msgVoid(ns, "setFrameTopLeftPoint:", NSPoint(t.x.toDouble(), (t.primaryH - t.y).toDouble()))
            else java.awt.EventQueue.invokeLater { t.w.setLocation(t.x, t.y) }
        }
        queued.set(false)
        // 执行期间又来了新位置：再排一个
        if (target.get() != null && queued.compareAndSet(false, true)) pump()
    }
}
