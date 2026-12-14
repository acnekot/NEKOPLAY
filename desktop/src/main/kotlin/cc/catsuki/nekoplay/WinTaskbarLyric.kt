package cc.catsuki.nekoplay

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.delay

/** 任务栏几何矩形（屏幕物理像素，纯数据便于跨平台单测） */
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/** Windows 任务栏空位定位与全屏遮挡判定（纯逻辑） */
internal object WinTaskbarGeo {
    /**
     * 计算任务栏歌词的落位矩形：
     * - Win11 居中任务栏（任务图标区左侧留有足够空位）优先落在左侧空白区
     * - 否则落在右侧系统托盘（TrayNotifyWnd）左侧的空白区
     */
    fun computeSlot(bar: RectI, tray: RectI?, tasks: RectI?, desiredWidth: Int, userOffsetX: Int = 0): RectI? {
        if (bar.width < 240 || bar.height !in 24..140) return null
        val w = desiredWidth.coerceIn(TaskbarLyric.MIN_WIDTH, (bar.width / 2).coerceAtLeast(TaskbarLyric.MIN_WIDTH))
        val h = bar.height
        val leftSpace = if (tasks != null) tasks.left - bar.left else 0
        val baseX = if (leftSpace >= w + 48) {
            bar.left + 16
        } else {
            val rightEdge = tray?.left ?: bar.right
            rightEdge - w - 12
        }
        val minX = bar.left + 8
        val maxX = (bar.right - w - 8).coerceAtLeast(minX)
        val x = (baseX + userOffsetX).coerceIn(minX, maxX)
        return RectI(x, bar.top, x + w, bar.top + h)
    }

    /** 前台窗口覆盖整个屏幕（游戏 / 全屏视频）时自动隐藏任务栏歌词 */
    fun isFullscreenCovering(fg: RectI?, screen: RectI): Boolean {
        if (fg == null || screen.width <= 0 || screen.height <= 0) return false
        return fg.left <= screen.left && fg.top <= screen.top &&
            fg.right >= screen.right && fg.bottom >= screen.bottom
    }
}

private object WinTaskbarProbe {
    val isWin = System.getProperty("os.name").orEmpty().lowercase().contains("win")

    @Structure.FieldOrder("left", "top", "right", "bottom")
    class WinRect : Structure() {
        @JvmField var left: Int = 0
        @JvmField var top: Int = 0
        @JvmField var right: Int = 0
        @JvmField var bottom: Int = 0
    }

    private interface User32 : StdCallLibrary {
        fun FindWindowW(cls: String?, title: String?): Pointer?
        fun FindWindowExW(parent: Pointer?, after: Pointer?, cls: String?, title: String?): Pointer?
        fun GetWindowRect(hwnd: Pointer?, rect: WinRect): Boolean
        fun GetForegroundWindow(): Pointer?
        fun GetSystemMetrics(index: Int): Int
    }

    private val u32: User32? by lazy {
        if (!isWin) null else runCatching { Native.load("user32", User32::class.java) }.getOrNull()
    }

    private fun rectOf(hwnd: Pointer?): RectI? {
        val api = u32 ?: return null
        if (hwnd == null) return null
        val r = WinRect()
        if (!api.GetWindowRect(hwnd, r)) return null
        return RectI(r.left, r.top, r.right, r.bottom)
    }

    fun probe(desiredWidth: Int, userOffsetX: Int): Pair<RectI?, Boolean> {
        val api = u32 ?: return null to false
        val barHwnd = api.FindWindowW("Shell_TrayWnd", null) ?: return null to false
        val bar = rectOf(barHwnd) ?: return null to false
        val tray = rectOf(api.FindWindowExW(barHwnd, null, "TrayNotifyWnd", null))
        val rebar = api.FindWindowExW(barHwnd, null, "ReBarWindow32", null)
        val tasks = rectOf(if (rebar != null) api.FindWindowExW(rebar, null, "MSTaskSwWClass", null) else null)
        val slot = WinTaskbarGeo.computeSlot(bar, tray, tasks, desiredWidth, userOffsetX)

        val fgHwnd = api.GetForegroundWindow()
        val screen = RectI(0, 0, api.GetSystemMetrics(0), api.GetSystemMetrics(1))
        val fgRect = if (fgHwnd != null && fgHwnd != barHwnd) rectOf(fgHwnd) else null
        val hidden = WinTaskbarGeo.isFullscreenCovering(fgRect, screen)
        return slot to hidden
    }
}

@Composable
fun ApplicationScope.WinTaskbarLyricWindow() {
    if (!WinTaskbarProbe.isWin) return
    val st by Now.state.collectAsState()
    val track = st.current ?: return
    val likedIds by Store.likedIds.collectAsState()
    val pos by Now.position.collectAsState()
    val rev by LyricCache.rev.collectAsState()

    var lines by remember(track.id) { mutableStateOf<List<LyricLine>>(emptyList()) }
    LaunchedEffect(track.id, rev) {
        lines = LyricCache.peek(track.id) ?: runCatching { LyricCache.get(track.id) }.getOrDefault(emptyList())
    }

    var slot by remember { mutableStateOf<RectI?>(null) }
    var hidden by remember { mutableStateOf(false) }
    val widthPx = TaskbarLyric.maxWidth
    val offsetX = TaskbarLyric.winOffsetX
    LaunchedEffect(widthPx, offsetX) {
        while (true) {
            val (s, h) = WinTaskbarProbe.probe(widthPx, offsetX)
            slot = s
            hidden = h
            delay(1000L)
        }
    }

    val curSlot = slot ?: return
    if (hidden) return
    val adjPos = pos + LyricOffset.song(track.id) + AudioOut.lyricMs
    val (primary, _) = TaskbarLyric.pickDisplay(track, lines, adjPos)
    if (primary.isEmpty()) return

    val idx = Lrc.indexAt(lines, adjPos)
    val lineStart = lines.getOrNull(idx)?.ms ?: 0L
    val lineEnd = lines.getOrNull(idx + 1)?.ms ?: (lineStart + 4000L)
    val shown = TaskbarLyric.marqueeWindow(
        primary,
        (curSlot.width / 7).coerceAtLeast(12),
        (adjPos - lineStart).coerceAtLeast(0L),
        (lineEnd - lineStart).coerceAtLeast(2500L),
        TaskbarLyric.marquee,
    )

    val winState = rememberWindowState(
        position = WindowPosition(curSlot.left.dp, curSlot.top.dp),
        size = DpSize(curSlot.width.dp, curSlot.height.dp),
    )
    LaunchedEffect(curSlot) {
        winState.position = WindowPosition(curSlot.left.dp, curSlot.top.dp)
        winState.size = DpSize(curSlot.width.dp, curSlot.height.dp)
    }

    Window(
        onCloseRequest = { TaskbarLyric.updateOn(false) },
        state = winState,
        title = "NEKOPLAY Taskbar Lyric",
        undecorated = true,
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        LaunchedEffect(window) {
            ClickThrough.hideFromTaskbar(window)
        }
        val hoverSrc = remember { MutableInteractionSource() }
        val isHovered by hoverSrc.collectIsHoveredAsState()
        val p = c
        val playing = Now.isPlaying
        val liked = track.id in likedIds
        Box(
            Modifier.fillMaxSize().hoverable(hoverSrc).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isHovered && TaskbarLyric.hoverControls) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TaskbarCtrlBtn(NIcons.prevFill) { TaskbarLyric.runAction(TaskbarLyric.HoverBtn.PREV) }
                    TaskbarCtrlBtn(if (playing) NIcons.pauseFill else NIcons.play) {
                        TaskbarLyric.runAction(TaskbarLyric.HoverBtn.TOGGLE)
                    }
                    TaskbarCtrlBtn(NIcons.nextFill) { TaskbarLyric.runAction(TaskbarLyric.HoverBtn.NEXT) }
                    TaskbarCtrlBtn(if (liked) NIcons.heart else NIcons.heartLine, liked) {
                        TaskbarLyric.runAction(TaskbarLyric.HoverBtn.LIKE)
                    }
                }
            } else {
                T(shown, 13, p.k, w = 600, lines = 1)
            }
        }
    }
}

@Composable
private fun TaskbarCtrlBtn(icon: String, accent: Boolean = false, onClick: () -> Unit) {
    val p = c
    Box(
        Modifier.size(28.dp).press(.9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        NIcon(icon, 15.dp, if (accent) p.p else p.k)
    }
}
