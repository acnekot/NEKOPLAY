package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import org.jetbrains.skiko.GraphicsApi

fun main() {
    if (!SingleInstance.acquire()) kotlin.system.exitProcess(0)
    // 崩溃记录最先装：后面任何一步闪退都能记下来
    DesktopCrash.install()
    ClickThrough.setAppId()
    Perf.markLaunch()
    FreezeWatch.start()
    Plat.impl = DesktopPlat()
    DesktopNet.start()
    PluginExtV4.deskSurface = DeskLyric.pluginSurface
    if (Plat.prefs("ui").getString("render", "gpu") == "soft" && System.getProperty("skiko.renderApi") == null) System.setProperty("skiko.renderApi", "SOFTWARE_FAST")
    CrashLog.uiStart()
    // 连续几次打不开：设置、插件、播放队列先不加载，先开安全模式窗口，用户选好再 boot()
    if (CrashLog.safe) SafeMode.active = true else boot()
    val w = (System.getenv("NEKOPLAY_W") ?: System.getProperty("nekoplay.width"))?.toIntOrNull() ?: 1280
    val h = (System.getenv("NEKOPLAY_H") ?: System.getProperty("nekoplay.height"))?.toIntOrNull() ?: 800
    application {
        if (SafeMode.active) SafeModeWindow() else MainWindows(w, h)
    }
}

/** 安全模式窗口：只有安全模式页，不加载主题、插件、播放器 */
@Composable private fun ApplicationScope.SafeModeWindow() {
    val close = { CrashLog.left(); SingleInstance.release(); exitApplication() }
    Window(onCloseRequest = close, state = rememberWindowState(size = DpSize(720.dp, 780.dp)), title = "NEKOPLAY") {
        window.minimumSize = java.awt.Dimension(360, 480)
        Box(Modifier.nestedScroll(rememberSmoothWheel(window))) { cc.catsuki.nekoplay.ui.SafeModePage { boot() } }
    }
}

private var booted = false

/** 正常初始化（安全模式里选了启动方式后也走这里） */
private fun boot() {
    if (booted) return
    booted = true
    Boot.initFast()
    Perf.start()
    Thread {
        Thread.sleep(150)
        Boot.initDeferred()
        if (Features.on("vst")) (Plat.impl.vst as? DesktopVstHost)?.initSaved()
        Store.refreshAll()
    }.apply { isDaemon = true; name = "boot-deferred" }.start()
    if (System.getenv("NEKOPLAY_BENCH") == "1") {
        Perf.watchers.value++
        Thread {
            val out = java.io.File(System.getProperty("user.home"), ".nekoplay/perf-bench.log")
            out.writeText("# NEKOPLAY macOS bench start\n")
            for (sec in 1..20) {
                Thread.sleep(1000)
                val s = Perf.stat.value
                out.appendText("t=${sec}s coldStartMs=${s.coldStartMs ?: 0} rssMB=${s.pss ?: 0} heapMB=${s.heapMb ?: 0} cpu=${"%.2f".format(s.cpu ?: 0f)}% fps=${s.fps ?: 0} jank=${s.jank ?: 0}\n")
            }
        }.apply { isDaemon = true; name = "perf-bench" }.start()
    }
    SingletonImageLoader.setSafe { ctx ->
        val client = SourceApi.http.newBuilder().addInterceptor { ch ->
            // 图片 CDN 需要的 Referer / UA 由音源插件声明（MediaHeaders），宿主不写死任何平台
            val r = ch.request()
            val hs = MediaHeaders.forHost(r.url.host)
            ch.proceed(if (hs.isEmpty()) r else r.newBuilder().apply { hs.forEach { (k, v) -> header(k, v) } }.build())
        }.build()
        ImageLoader.Builder(ctx)
            .memoryCache { MemoryCache.Builder().maxSizeBytes((if (UiPref.lowMem) 16L else 64L) * 1024 * 1024).build() }
            .diskCache { Covers.diskCache(Plat.impl.cacheDir.resolve("img"), songs = false) }
            .components { add(Covers.fallback); add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .build()
    }
    DiscordRpc.start()
}

@Composable private fun ApplicationScope.MainWindows(w: Int, h: Int) {
    val kv = remember { Plat.prefs("ui") }
    val savedW = remember { kv.getInt("winW", w).coerceIn(360, 4096) }
    val savedH = remember { kv.getInt("winH", h).coerceIn(560, 2160) }
    val savedPos = remember {
        val sx = kv.getInt("winX", Int.MIN_VALUE); val sy = kv.getInt("winY", Int.MIN_VALUE)
        if (System.getenv("NEKOPLAY_W") != null) androidx.compose.ui.window.WindowPosition(0.dp, 0.dp)
        else if (sx != Int.MIN_VALUE && sy != Int.MIN_VALUE && sx > -200 && sy > -200) androidx.compose.ui.window.WindowPosition(sx.dp, sy.dp)
        else androidx.compose.ui.window.WindowPosition.PlatformDefault
    }
    val state = rememberWindowState(size = DpSize(savedW.dp, savedH.dp), position = savedPos)
    val winRef = remember { arrayOfNulls<java.awt.Window>(1) }
    val saveWinBounds = {
        winRef[0]?.let { win ->
            if (!WinFrame.maxed && WinFrame.half == 0 && SidePref.active == 0) {
                val b = win.bounds
                if (b.width >= 360 && b.height >= 560) {
                    kv.edit().putInt("winW", b.width).putInt("winH", b.height).putInt("winX", b.x).putInt("winY", b.y).putBoolean("winMax", false).apply()
                }
            } else if (WinFrame.maxed) {
                kv.edit().putBoolean("winMax", true).apply()
            }
        }
    }
    val quit = { saveWinBounds(); CrashLog.left(); Engine.savePosition(); Stats.flushSync(); (Plat.impl.vst as? DesktopVstHost)?.shutdown(); SingleInstance.release(); exitApplication() }
    DesktopPlat.quitApp = quit
    var visible by remember { mutableStateOf(true) }
    val appIcon = remember {
        val bytes = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")!!.readBytes()
        androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
    }
    val trayOk = remember { runCatching { java.awt.SystemTray.isSupported() }.getOrDefault(false) }
    val show = {
        visible = true
        state.isMinimized = false
        runCatching { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().requestForeground(true) }
        java.awt.EventQueue.invokeLater {
            winRef[0]?.let { win ->
                if (!win.isVisible) win.isVisible = true
                (win as? java.awt.Frame)?.let { it.extendedState = it.extendedState and java.awt.Frame.ICONIFIED.inv() }
                win.toFront()
                win.requestFocus()
                if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                    win.isAlwaysOnTop = true
                    win.isAlwaysOnTop = false
                }
            }
        }
        Unit
    }
    val showRef by rememberUpdatedState(show)
    DisposableEffect(Unit) {
        SingleInstance.onWake = { java.awt.EventQueue.invokeLater { showRef() } }
        val reopen = java.awt.desktop.AppReopenedListener { java.awt.EventQueue.invokeLater { showRef() } }
        runCatching { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().addAppEventListener(reopen) }
        onDispose {
            SingleInstance.onWake = null
            runCatching { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().removeAppEventListener(reopen) }
        }
    }
    if (UiPref.tray && trayOk) NekoTrayHost(appIcon, show, quit)
    val close = { saveWinBounds(); if (UiPref.tray && trayOk) { visible = false; if (UiPref.lowMem) Thread { Thread.sleep(1500); System.gc(); WinMem.trim() }.apply { isDaemon = true }.start() } else quit() }
    val toggleFull = {
        state.placement = if (state.placement == androidx.compose.ui.window.WindowPlacement.Fullscreen) androidx.compose.ui.window.WindowPlacement.Floating
        else androidx.compose.ui.window.WindowPlacement.Fullscreen
    }
    var prevPlace by remember { mutableStateOf(state.placement) }
    SideEffect {
        DesktopPlat.setVideoFullscreen = { on ->
            if (on) {
                if (state.placement != androidx.compose.ui.window.WindowPlacement.Fullscreen) prevPlace = state.placement
                state.placement = androidx.compose.ui.window.WindowPlacement.Fullscreen
            } else if (state.placement == androidx.compose.ui.window.WindowPlacement.Fullscreen) {
                state.placement = prevPlace
            }
        }
    }
    if (DeskLyric.on && Features.on("desk")) UnifiedDeskLyricWindow(appIcon)
    if (TaskbarLyric.on) WinTaskbarLyricWindow()
    PluginOverlayWindows(appIcon)
    BindPluginGlobalHotkeys()
    remember { MeterBar.load() }
    if (MeterBar.visible && Plugins.enabledMeters.isNotEmpty()) MeterBarWindow(appIcon)
    val macNativeRound = remember { UiPref.isMac && UiPref.round }
    Window(onCloseRequest = close, state = state, visible = visible, title = "NEKOPLAY", icon = appIcon, undecorated = !macNativeRound, transparent = false,
        onPreviewKeyEvent = { WindowKeys.preview(it, quit = quit, toggleFull = toggleFull) }, onKeyEvent = { WindowKeys.bubble(it) }) {
        window.minimumSize = java.awt.Dimension(360, 560)
        winRef[0] = window
        LaunchedEffect(Unit) { if (kv.getBoolean("winMax", false) && SidePref.active == 0) WinFrame.maximize(window) }
        remember(window) { DesktopFrames.attach(window) }
        var renderer by remember(window) { mutableStateOf(window.renderApi) }
        DisposableEffect(window) {
            window.onRenderApiChanged { renderer = window.renderApi }
            val detachMediaSession = WinMediaSession.attach(window)
            val detachNowPlaying = MacNowPlaying.attach()
            val detachMenuBarLyric = MacMenuBarLyric.attach()
            onDispose { detachMediaSession(); detachNowPlaying(); detachMenuBarLyric() }
        }
        if (macNativeRound) LaunchedEffect(Unit) {
            window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
            window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
            window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
            kotlinx.coroutines.delay(120)
            MacWindow.hideTrafficLights()
            kotlinx.coroutines.delay(400)
            MacWindow.hideTrafficLights()
        }
        LaunchedEffect(state.isMinimized) {
            if (state.isMinimized && UiPref.lowMem) {
                SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).memoryCache?.clear(); System.gc()
                kotlinx.coroutines.delay(1500); WinMem.trim()
            }
        }
        NekoTheme {
            val winBg = c.page
            LaunchedEffect(winBg) {
                val awtBg = java.awt.Color((winBg.red * 255f + 0.5f).toInt().coerceIn(0, 255), (winBg.green * 255f + 0.5f).toInt().coerceIn(0, 255), (winBg.blue * 255f + 0.5f).toInt().coerceIn(0, 255))
                window.background = awtBg
                window.contentPane?.background = awtBg
            }
            Box(Modifier.fillMaxSize().mouseBack({ DesktopPlat.back() }, { Keys.nav?.goForward() }).nestedScroll(rememberSmoothWheel(window))) {
                // 以实际渲染器为准，包括驱动不可用时 Skiko 自动回退的软件渲染。
                val software = renderer == GraphicsApi.SOFTWARE_FAST || renderer == GraphicsApi.SOFTWARE_COMPAT
                CompositionLocalProvider(LocalSoftwareRendering provides software) {
                    Root(chrome = { TitleBar(state, close) })
                }
                if (!macNativeRound) ResizeEdges(state)
                SideTracker()
                FolderPickHost()
            }
        }
    }
}
