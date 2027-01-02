package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp

// ======================= 音量条：电脑底栏和电脑播放页共用 =======================
// 播放页盖住整个窗口，底栏那条音量够不到，所以每种播放页样式里都要有一条。
// 手机和平板用机身的音量键，播放页里不放（控制别的设备时在播放设备面板里调）。

internal const val VOL_MUTE_ICON = "s|M4 9h4l5-4v14l-5-4H4zM16 9l5 6M21 9l-5 6"

/** 音量条调的是哪台：本机，或者正在控制的远端。远端的先记在 [mine]，松手才发出去 */
internal class VolumeKnob(private val remote: Remote.Session?, private val mine: MutableFloatState, private val lastNonZero: MutableFloatState) {
    val key get() = remote?.key
    val supported get() = DeviceVolume.supported(remote)
    val v get() = if (remote == null) Vol.v else mine.floatValue
    fun set(x: Float, done: Boolean) {
        val clamped = x.coerceIn(0f, 1f)
        if (clamped > 0.001f) lastNonZero.floatValue = clamped
        if (remote != null) mine.floatValue = clamped
        DeviceVolume.set(remote, clamped, done)
    }
    fun toggleMute() {
        if (!supported) return
        if (remote == null) Vol.toggleMute()
        else if (v > 0.001f) { lastNonZero.floatValue = v; set(0f, true) }
        else set(if (lastNonZero.floatValue > 0.001f) lastNonZero.floatValue else 0.5f, true)
    }
}

@Composable internal fun rememberVolumeKnob(): VolumeKnob {
    val remote by Remote.active.collectAsState()
    val mine = remember(remote?.key) { mutableFloatStateOf(DeviceVolume.value(remote)) }
    val lastNonZero = remember(remote?.key) { mutableFloatStateOf(DeviceVolume.value(remote).takeIf { it > 0.001f } ?: 0.5f) }
    LaunchedEffect(remote?.key, remote?.volume) {
        if (remote != null) {
            val nv = DeviceVolume.value(remote)
            mine.floatValue = nv
            if (nv > 0.001f) lastNonZero.floatValue = nv
        }
    }
    return VolumeKnob(remote, mine, lastNonZero)
}

/** 滚轮一格 5%，和 Ctrl + ↑ / ↓ 一样；wheelSteps 让平滑滚动别把一格拆碎。触控板一次只给零点几格，按比例走 */
private fun Modifier.volumeWheel(k: VolumeKnob): Modifier = if (!k.supported) this else wheelSteps().pointerInput(k.key) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            if (e.type != PointerEventType.Scroll) continue
            val d = e.changes.fold(0f) { a, ch -> a + ch.scrollDelta.y + ch.scrollDelta.x }.coerceIn(-2f, 2f)
            e.changes.forEach { it.consume() }
            if (d != 0f) k.set(k.v - d * .05f, true)
        }
    }
}

/** 点或拖动直接设置并持久化；远端设备支持调音量时松手下发，不支持时置灰不可拖 */
@Composable private fun VolumeTrack(k: VolumeKnob, modifier: Modifier) {
    val p = c
    val name = tr("音量")
    val drag = if (!k.supported) Modifier else Modifier.pointerInput(k.key) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(); val ch = e.changes.firstOrNull() ?: continue
                if (ch.pressed) {
                    k.set((ch.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f), false)
                    ch.consume()
                } else if (ch.previousPressed) k.set(k.v, true)
            }
        }
    }
    Box(modifier.height(24.dp).then(if (k.supported) Modifier.handCursor() else Modifier).semantics {
        contentDescription = name
        progressBarRangeInfo = ProgressBarRangeInfo(k.v, 0f..1f)
        if (k.supported) setProgress { k.set(it, true); true } else disabled()
    }.then(drag).drawBehind {
        val y = size.height / 2; val h = 4.dp.toPx()
        drawRect(if (k.supported) p.l3 else p.l3.copy(alpha = p.l3.alpha * .45f), Offset(0f, y - h / 2), Size(size.width, h))
        if (k.supported) {
            drawRect(p.k, Offset(0f, y - h / 2), Size(size.width * k.v, h))
            val s = 10.dp.toPx(); drawRect(p.k, Offset((size.width * k.v - s / 2).coerceIn(0f, (size.width - s).coerceAtLeast(0f)), y - s / 2), Size(s, s))
        }
    })
}

@Composable private fun MuteIcon(k: VolumeKnob, sizeDp: androidx.compose.ui.unit.Dp = 18.dp, tint: Color = c.s) {
    val muted = k.v <= 0.001f
    val label = tr(if (muted) "取消静音" else "静音")
    Box(Modifier.size(28.dp).semantics { contentDescription = label }.then(if (k.supported) Modifier.press(.9f) { k.toggleMute() } else Modifier),
        contentAlignment = Alignment.Center) {
        NIcon(if (muted) VOL_MUTE_ICON else VOL_ICON, sizeDp, if (muted) c.p else tint)
    }
}

/** 底栏的音量条 */
@Composable internal fun VolumeBar() {
    val k = rememberVolumeKnob()
    Row(Modifier.volumeWheel(k), verticalAlignment = Alignment.CenterVertically) {
        MuteIcon(k)
        Spacer(Modifier.width(4.dp))
        VolumeTrack(k, Modifier.width(86.dp))
    }
}

/** 播放页里的音量：喇叭 + 音量条，占满给它的宽度；鼠标停在喇叭上滚也行、点了静音。只在电脑上有 */
@Composable internal fun VolumeLine(modifier: Modifier = Modifier) {
    if (!Plat.isDesktop) return
    val k = rememberVolumeKnob()
    Row(modifier.height(28.dp).volumeWheel(k), verticalAlignment = Alignment.CenterVertically) {
        MuteIcon(k)
        Spacer(Modifier.width(4.dp))
        VolumeTrack(k, Modifier.weight(1f))
    }
}

/** YT Music 样式窄窗口：和旁边的胶囊按钮一个样子 */
@Composable internal fun VolumeChip() {
    if (!Plat.isDesktop) return
    Box(Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = .1f)).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center) { VolumeLine(Modifier.width(112.dp)) }
}

/**
 * YT Music 样式宽窗口：平时只有一个喇叭，不挤歌名；鼠标移上去往左展开音量条，移开收起。
 * 触屏没有悬停，点一下展开、再点一下收起。
 */
@Composable internal fun VolumeBtn() {
    if (!Plat.isDesktop) return
    val k = rememberVolumeKnob()
    val name = tr("音量")
    val src = remember { MutableInteractionSource() }
    val hover by src.collectIsHoveredAsState()
    var pinned by remember { mutableStateOf(false) }
    // 按着拖的时候指针可以滑到外面，不能半路收起来
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(hover) { if (!hover) pinned = false }
    val w by animateDpAsState(if (hover || pinned || held) VOL_OPEN else 0.dp, Motion.quick(), label = "vol")
    Row(Modifier.hoverable(src).volumeWheel(k).pointerInput(Unit) {
        awaitPointerEventScope { while (true) held = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
    }, verticalAlignment = Alignment.CenterVertically) {
        if (w > 0.dp) Box(Modifier.width(w).clipToBounds(), contentAlignment = Alignment.CenterEnd) {
            VolumeTrack(k, Modifier.wrapContentWidth(Alignment.End, unbounded = true).width(VOL_OPEN - 8.dp))
        }
        Box(Modifier.size(44.dp).semantics { contentDescription = name }.press { pinned = !pinned }, contentAlignment = Alignment.Center) { NIcon(VOL_ICON, 22.dp) }
    }
}

private val VOL_OPEN = 98.dp
