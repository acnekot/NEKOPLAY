@file:Suppress("ktlint:standard:function-naming")

package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState

/**
 * macOS 窗口辅助：
 * - 用 setHidden:YES 隐藏原生红黄绿三键（避免 removeFromSuperview 破坏 NSThemeFrame）
 * - 最小化前截取 SkiaLayer 当前帧并写入 NSWindow.miniwindowImage，修复 Dock 缩略图空白问题
 */
object MacWindow {
    fun hideTrafficLights() {
        if (!UiPref.isMac || !MacObjC.ok || !MacObjC.canMain) return
        MacObjC.main {
            runCatching {
                val app = MacObjC.msg(MacObjC.cls("NSApplication"), "sharedApplication") ?: return@runCatching
                val wins = MacObjC.msg(app, "windows") ?: return@runCatching
                val n = MacObjC.msgLong(wins, "count")
                for (i in 0L until n) {
                    val w = MacObjC.msg(wins, "objectAtIndex:", i) ?: continue
                    for (btn in 0L..2L) {
                        MacObjC.msg(w, "standardWindowButton:", btn)?.let { MacObjC.msgVoid(it, "setHidden:", 1) }
                    }
                }
            }
        }
    }

    /** 计算 Dock 缩略图目标尺寸（保持宽高比且不放大） */
    internal fun thumbnailSize(srcW: Int, srcH: Int, maxSide: Int = 256): Pair<Int, Int> {
        if (srcW <= 0 || srcH <= 0 || maxSide <= 0) return 0 to 0
        val longest = maxOf(srcW, srcH)
        if (longest <= maxSide) return srcW to srcH
        val scale = maxSide.toDouble() / longest.toDouble()
        return (srcW * scale).toInt().coerceAtLeast(1) to (srcH * scale).toInt().coerceAtLeast(1)
    }

    /** 最小化前先刷新 Dock 缩略图再最小化（非 macOS 直接执行 fallback） */
    fun minimize(window: java.awt.Window, fallback: () -> Unit) {
        if (!UiPref.isMac || !MacObjC.ok || !MacObjC.canMain) {
            fallback()
            return
        }
        val png = captureWindowPng(window) ?: fallbackIconPng()
        if (png != null && png.isNotEmpty()) {
            MacObjC.main {
                runCatching {
                    val nsWin = MacObjC.nsWindow(window) ?: return@runCatching
                    val mem = com.sun.jna.Memory(png.size.toLong()).apply { write(0, png, 0, png.size) }
                    val data = MacObjC.msg(MacObjC.cls("NSData"), "dataWithBytes:length:", mem, png.size.toLong()) ?: return@runCatching
                    val alloc = MacObjC.msg(MacObjC.cls("NSImage"), "alloc") ?: return@runCatching
                    val img = MacObjC.msg(alloc, "initWithData:", data) ?: return@runCatching
                    MacObjC.msgVoid(nsWin, "setMiniwindowImage:", img)
                    MacObjC.msgVoid(img, "release")
                }
            }
        }
        fallback()
    }

    private fun captureWindowPng(root: java.awt.Component): ByteArray? = runCatching {
        val layer = findSkiaLayer(root) ?: return null
        val shot = layer.javaClass.getMethod("screenshot").invoke(layer) as? org.jetbrains.skia.Bitmap ?: return null
        if (shot.width <= 0 || shot.height <= 0) return null
        val (tw, th) = thumbnailSize(shot.width, shot.height, 256)
        if (tw <= 0 || th <= 0) return null
        val img = org.jetbrains.skia.Image.makeFromBitmap(shot)
        val surf = org.jetbrains.skia.Surface.makeRasterN32Premul(tw, th)
        surf.canvas.drawImageRect(
            img,
            org.jetbrains.skia.Rect.makeWH(img.width.toFloat(), img.height.toFloat()),
            org.jetbrains.skia.Rect.makeWH(tw.toFloat(), th.toFloat()),
            org.jetbrains.skia.SamplingMode.LINEAR,
            null,
            true,
        )
        surf.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes
    }.getOrNull()

    private fun findSkiaLayer(c: java.awt.Component): java.awt.Component? {
        if (c.javaClass.name.endsWith("SkiaLayer")) return c
        if (c is java.awt.Container) {
            for (child in c.components) {
                findSkiaLayer(child)?.let { return it }
            }
        }
        return null
    }

    private fun fallbackIconPng(): ByteArray? = runCatching {
        Thread.currentThread().contextClassLoader?.getResourceAsStream("icon.png")?.use { it.readBytes() }
    }.getOrNull()
}

/** 点击穿透（Windows：WS_EX_TRANSPARENT；macOS：NSWindow.ignoresMouseEvents）、隐藏辅助窗口任务栏图标（WS_EX_TOOLWINDOW）与绑定进程 AppUserModelID */
object ClickThrough {
    private interface U32 : com.sun.jna.Library {
        fun GetWindowLongW(h: com.sun.jna.Pointer, i: Int): Int
        fun SetWindowLongW(h: com.sun.jna.Pointer, i: Int, v: Int): Int
    }
    private interface Shell32 : com.sun.jna.Library {
        fun SetCurrentProcessExplicitAppUserModelID(appId: com.sun.jna.WString): Int
    }
    private val isWin = System.getProperty("os.name").orEmpty().lowercase().contains("win")
    private val u32 by lazy { runCatching { com.sun.jna.Native.load("user32", U32::class.java) }.getOrNull() }
    fun setAppId() {
        if (!isWin) return
        runCatching { com.sun.jna.Native.load("shell32", Shell32::class.java).SetCurrentProcessExplicitAppUserModelID(com.sun.jna.WString("cc.catsuki.nekoplay")) }
    }
    fun hideFromTaskbar(w: java.awt.Window) {
        runCatching { w.type = java.awt.Window.Type.UTILITY }
        if (!isWin) return
        runCatching {
            val h = com.sun.jna.Native.getWindowPointer(w) ?: return
            val u = u32 ?: return
            val ex = u.GetWindowLongW(h, -20)
            u.SetWindowLongW(h, -20, (ex or 0x80) and 0x40000.inv())
        }
    }
    fun set(w: java.awt.Window, on: Boolean) {
        if (MacObjC.isMac) { MacClickThrough.set(w, on); return }
        if (!isWin) return
        runCatching {
            val h = com.sun.jna.Native.getWindowPointer(w) ?: return
            val u = u32 ?: return
            val ex = u.GetWindowLongW(h, -20)
            u.SetWindowLongW(h, -20, if (on) ex or 0x20 or 0x80000 else ex and 0x20.inv())
        }
    }
}

/**
 * macOS 的点击穿透：锁定时让桌面歌词窗口 ignoresMouseEvents，鼠标点击、滚轮直接落到下面的窗口；解锁时恢复，可以拖动。
 * 窗口刚建出来时 NSWindow 可能还没就绪，读不到就每 100ms 重试，最多 3 秒。
 * 悬停解锁靠定时读鼠标位置（MouseInfo），不依赖窗口收到鼠标事件，穿透时照样能用。
 */
internal object MacClickThrough {
    // 每个窗口最后一次要的状态：重试时按最新值来，免得先锁后解时旧的重试把穿透又打开
    private val want = java.util.Collections.synchronizedMap(java.util.WeakHashMap<java.awt.Window, Boolean>())

    fun set(w: java.awt.Window, on: Boolean) { want[w] = on; apply(w, 30) }

    private fun apply(w: java.awt.Window, tries: Int) {
        MacObjC.main {
            if (!w.isDisplayable) return@main
            val on = want[w] ?: return@main
            val ns = MacObjC.nsWindow(w)
            if (ns == null) {
                if (tries > 0) java.util.Timer(true).schedule(object : java.util.TimerTask() { override fun run() { apply(w, tries - 1) } }, 100)
                else Debug.log("clickthrough", 0, 0, "mac", "NSWindow not found: ${(w as? java.awt.Frame)?.title}")
                return@main
            }
            MacObjC.msgVoid(ns, "setIgnoresMouseEvents:", if (on) 1 else 0)
        }
    }
}

/** 把 Now.state 订阅隔离开，避免播放状态变化触发整个 application 顶层重组 */
@Composable
internal fun NekoTrayHost(appIcon: androidx.compose.ui.graphics.painter.Painter, show: () -> Unit, quit: () -> Unit) {
    val st by Now.state.collectAsState()
    NekoTray(appIcon, st.playing, st.current?.let { "${it.title} - ${it.artist}" } ?: "NEKOPLAY", show, quit)
}

/** 系统托盘：图标 + 自绘 Compose 右键菜单 */
@Composable
private fun NekoTray(appIcon: androidx.compose.ui.graphics.painter.Painter, playing: Boolean, tip: String, show: () -> Unit, quit: () -> Unit) {
    val img = remember { javax.imageio.ImageIO.read(Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")) }
    val showS by rememberUpdatedState(show); val quitS by rememberUpdatedState(quit)
    val icon = remember {
        val size = java.awt.SystemTray.getSystemTray().trayIconSize
        java.awt.TrayIcon(img.getScaledInstance(size.width, size.height, java.awt.Image.SCALE_SMOOTH), "NEKOPLAY").apply {
            isImageAutoSize = false
            addActionListener { java.awt.EventQueue.invokeLater { showS() } }
            addMouseListener(object : java.awt.event.MouseAdapter() {
                override fun mouseReleased(e: java.awt.event.MouseEvent) {
                    val p = java.awt.MouseInfo.getPointerInfo()?.location ?: e.locationOnScreen
                    if (e.button == java.awt.event.MouseEvent.BUTTON3 || e.isPopupTrigger) java.awt.EventQueue.invokeLater { TrayState.menuAt = p }
                    else if (e.button == java.awt.event.MouseEvent.BUTTON1) java.awt.EventQueue.invokeLater { showS() }
                }
            })
        }
    }
    icon.toolTip = tip.take(120)
    DisposableEffect(Unit) {
        runCatching { java.awt.SystemTray.getSystemTray().add(icon) }
        onDispose { runCatching { java.awt.SystemTray.getSystemTray().remove(icon) } }
    }
    TrayState.menuAt?.let { at -> TrayMenu(appIcon, at, playing, { TrayState.menuAt = null }, showS, quitS) }
}

object TrayState { var menuAt by mutableStateOf<java.awt.Point?>(null) }

/** 托盘右键菜单：出现在鼠标旁边，失焦自动关闭 */
@Composable
private fun TrayMenu(appIcon: androidx.compose.ui.graphics.painter.Painter, at: java.awt.Point, playing: Boolean, close: () -> Unit, show: () -> Unit, quit: () -> Unit) {
    val items = buildList<Pair<String, (() -> Unit)?>> {
        add("显示窗口" to show); add("" to null)
        add((if (playing) "暂停" else "播放") to { Ctl.toggle() })
        add("上一首" to { Ctl.prev() }); add("下一首" to { Ctl.next() }); add("" to null)
        if (Features.on("desk")) {
            add((if (DeskLyric.on) "关闭桌面歌词" else "打开桌面歌词") to { DeskLyric.on = !DeskLyric.on; DeskLyric.save() })
            if (DeskLyric.on) add("回正桌面歌词" to { DeskLyric.resetPos() })
            if (DeskLyric.on && DeskLyric.locked) add("解锁桌面歌词" to { DeskLyric.locked = false; DeskLyric.save() })
            add("" to null)
        }
        val pluginTray = PluginExtV4.trayItems().filter {
            PluginBindings.evalBool(it.visibleWhen, PluginBindings.Ctx(pid = it.pid, playing = playing))
        }
        if (pluginTray.isNotEmpty()) {
            pluginTray.forEach { t -> add(t.title to { dispatchPluginExtAction(t.pid, t.action, Keys.nav) }) }
            add("" to null)
        }
        add("退出" to quit)
    }
    val w = 180; val h = items.sumOf { if (it.second == null) 9 else 36 } + 8
    val u = WinFrame.usable(at)
    val x = (at.x - w).coerceIn(u.x, (u.x + u.width - w).coerceAtLeast(u.x))
    val y = (if (at.y - h >= u.y) at.y - h else at.y).coerceIn(u.y, (u.y + u.height - h).coerceAtLeast(u.y))
    val ws = rememberWindowState(size = DpSize(w.dp, h.dp), position = WindowPosition(x.dp, y.dp))
    Window(onCloseRequest = close, state = ws, title = "NEKOPLAY", icon = appIcon, undecorated = true, resizable = false, alwaysOnTop = true) {
        LaunchedEffect(Unit) {
            ClickThrough.hideFromTaskbar(window)
            window.toFront(); window.requestFocus()
            window.addWindowFocusListener(object : java.awt.event.WindowFocusListener {
                override fun windowGainedFocus(e: java.awt.event.WindowEvent?) {}
                override fun windowLostFocus(e: java.awt.event.WindowEvent?) { close() }
            })
        }
        NekoTheme {
            val p = c
            Column(Modifier.fillMaxSize().background(p.page).nbf(2.dp, p.k).padding(4.dp)) {
                items.forEach { (label, act) ->
                    if (act == null) Box(Modifier.fillMaxWidth().height(9.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(p.l2))
                    } else {
                        val src = remember { MutableInteractionSource() }
                        val hover by src.collectIsHoveredAsState()
                        Box(Modifier.fillMaxWidth().height(36.dp).background(if (hover) p.k else Color.Transparent)
                            .hoverable(src).press(hover = Hov.OFF) { close(); act() }.padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                            T(tr(label), 14, if (hover) p.tagFg else if (label == "退出") p.bad else p.k)
                        }
                    }
                }
            }
        }
    }
}
