package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * 歌词页自动隐藏控件（设置 → 歌词，默认关）。
 * 开着时：歌词页在播放、[holdMs] 内没碰屏幕也没动鼠标，就把进度条和播放键淡出，空出来的地方给歌词；
 * 点一下、划一下、动一下鼠标或滚一下滚轮就回来。暂停时、看评论时一直显示。
 * 控件藏着时点在它们原来的位置上，这一下只把控件叫出来，不会误按到按钮（[lyricChromeGuard]）。
 */
class LyricChrome(val holdMs: Long = 3000L) {
    /** 歌词页、在播放、开关开着：这时才会计时隐藏 */
    var active by mutableStateOf(false)
    /** 每碰一下加一，重新计时 */
    var tick by mutableIntStateOf(0)
    var idle by mutableStateOf(false)
    /** 鼠标停在控件上时不藏 */
    var hoverControls by mutableStateOf(false)
    val hidden: Boolean get() = active && idle && !hoverControls
    /** 0 = 完全显示，1 = 完全隐藏；只在绘制 / 布局阶段读 */
    internal val anim = Animatable(0f)
    fun hide(): Float = anim.value
    fun poke() { idle = false; tick++ }
}

val LocalLyricChrome = staticCompositionLocalOf<LyricChrome?> { null }

/** 当前播放页的隐藏进度；没有提供时恒为 0（一直显示） */
@Composable fun lyricChromeHide(): () -> Float {
    val ch = LocalLyricChrome.current ?: return { 0f }
    return remember(ch) { { ch.hide() } }
}

@Composable fun rememberLyricChrome(active: Boolean, holdMs: Long = 3000L): LyricChrome {
    val s = remember(holdMs) { LyricChrome(holdMs) }
    s.active = active
    LaunchedEffect(active, s.tick) {
        s.idle = false
        if (active) { delay(s.holdMs); s.idle = true }
    }
    val hidden = s.hidden
    LaunchedEffect(hidden) {
        s.anim.animateTo(if (hidden) 1f else 0f, if (AnimStyle.off) snap() else tween(if (hidden) 520 else 200))
    }
    return s
}

/** 套在整个播放页外层：在 Initial 阶段看一眼，任何按下、移动、滚轮都算碰了一下；不吞事件 */
fun Modifier.lyricChromePoke(s: LyricChrome): Modifier = pointerInput(s) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            when (e.type) {
                PointerEventType.Press, PointerEventType.Move, PointerEventType.Scroll -> if (s.active) s.poke()
            }
        }
    }
}

/**
 * 套在控件外层：藏着（还没淡回来一半）时按下去，这次按下连同后面的移动、抬起都吞掉，下面的按钮收不到；
 * 鼠标停在上面时不藏。
 */
fun Modifier.lyricChromeGuard(s: LyricChrome?): Modifier = if (s == null) this else pointerInput(s) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val mouse = e.changes.all { it.type == PointerType.Mouse }
            if (mouse) when (e.type) {
                PointerEventType.Enter, PointerEventType.Move -> s.hoverControls = true
                PointerEventType.Exit -> s.hoverControls = false
            }
            if (e.type == PointerEventType.Press && s.hide() > .5f) {
                e.changes.forEach { it.consume() }
                while (true) {
                    val n = awaitPointerEvent(PointerEventPass.Initial)
                    n.changes.forEach { it.consume() }
                    if (n.changes.none { it.pressed }) break
                }
            }
        }
    }
}

/** 控件原地淡出、位置不动（宽屏左边的控制键），藏着时照样先挡一下 */
internal fun Modifier.lyricChromeFade(s: LyricChrome?): Modifier =
    graphicsLayer { alpha = 1f - (s?.hide() ?: 0f) }.lyricChromeGuard(s)

/**
 * 跟着隐藏进度收起高度：量出原本的高度，按进度往下缩（最少留 [keepPx]，比如手势条那一截），
 * 内容贴着顶摆、多出来的部分画到下面去，配合淡出看着像往下沉。
 */
fun Modifier.lyricChromeCollapse(hide: () -> Float, keepPx: Int = 0): Modifier = layout { m, c ->
    val p = m.measure(c)
    val h = hide().coerceIn(0f, 1f)
    val keep = keepPx.coerceAtMost(p.height)
    val out = if (h <= 0f) p.height else (keep + (p.height - keep) * (1f - h)).roundToInt()
    layout(p.width, out) { p.placeWithLayer(0, 0) { alpha = 1f - h } }
}
