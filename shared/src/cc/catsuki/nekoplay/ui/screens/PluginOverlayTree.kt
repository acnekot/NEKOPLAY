package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/*
 * 插件画面（layout(ctx)）的驱动：电脑的桌面歌词窗口、独立浮窗和安卓的悬浮歌词共用（#112），
 * 平台只负责窗口本身，画什么由这里按播放状态、歌词、设置和主题触发重算。
 */

internal fun colorToHex6(col: Color): String {
    val r = (col.red * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = (col.green * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = (col.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
    return "#%02X%02X%02X".format(r, g, b)
}

/** 驱动 PluginOverlayRuntime 会话并订阅 7 种重算时机（刻意排除 hovered / locked） */
@Composable
fun rememberOverlayTreeState(spec: PluginExtV4.OverlaySpec, widthDp: Int, heightDp: Int): OverlayTreeState {
    val p = c
    val st by Engine.state.collectAsState()
    val pos by Engine.position.collectAsState()
    val track = st.current
    val lines by rememberLyricLines(track?.id)
    val l = lines ?: emptyList()
    val offset = track?.let { LyricOffset.of(it.id) } ?: 0L
    // 第一句开始之前 index = -1（5.2），和渲染器一致
    val curIdx = remember(l, pos, offset) { if (l.isEmpty() || pos + offset < l[0].t) -1 else Lrc.indexAt(l, pos + offset) }
    val theme = remember(p.dark, p.p) { PluginOverlayRuntime.ThemeInfo(p.dark, colorToHex6(p.p)) }
    val snap = PluginOverlayRuntime.Snapshot(widthDp, heightDp, st.playing, track, l, curIdx, pos + offset, theme)

    val session = remember(spec.fullKey) { PluginOverlayRuntime.session(spec) }
    LaunchedEffect(spec) { session.updateSpec(spec) }
    DisposableEffect(spec.fullKey) { onDispose { PluginOverlayRuntime.release(spec.fullKey) } }

    LaunchedEffect(spec.fullKey) { session.trigger("init", snap) }
    LaunchedEffect(track?.id, l.size) { session.trigger("track", snap) }
    LaunchedEffect(curIdx) { session.trigger("line", snap) }
    // 只在本插件的设置值变了才重算：别的插件（或 layout 自己）写存储不触发
    val settingsKey = remember(spec.pid, PluginExtV4.storeRev) { PluginExtV4.settingValues(spec.pid).toString() }
    LaunchedEffect(settingsKey) { session.trigger("settings", snap) }
    LaunchedEffect(st.playing) { session.trigger("play", snap) }
    LaunchedEffect(theme) { session.trigger("theme", snap) }
    LaunchedEffect(widthDp, heightDp) { session.triggerResize(snap) }

    val state by session.state.collectAsState()
    return state
}
