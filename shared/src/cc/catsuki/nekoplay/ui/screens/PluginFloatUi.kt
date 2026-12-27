package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.launch

// 插件的应用内悬浮窗（PluginFloats）：贴在左边或右边，能上下拖、能收起，位置记在本机。

/** 悬浮窗贴哪边、在多高：[y] 是 0（最上）到 1（最下），窗口大小变了还在差不多的地方 */
internal data class FloatSpot(val right: Boolean = true, val y: Float = .8f) {
    fun at(area: IntSize, me: IntSize) = Offset(if (right) (area.width - me.width).coerceAtLeast(0).toFloat() else 0f, (area.height - me.height).coerceAtLeast(0) * y)

    companion object {
        /** 松手时在 [p]：靠近哪边就贴哪边 */
        fun of(p: Offset, area: IntSize, me: IntSize): FloatSpot {
            val room = (area.height - me.height).coerceAtLeast(0)
            return FloatSpot(p.x + me.width / 2f > area.width / 2f, if (room == 0) 0f else (p.y / room).coerceIn(0f, 1f))
        }
    }
}

internal object FloatPref {
    private val kv by lazy { Plat.prefs("ui") }
    var spot by mutableStateOf(FloatSpot(kv.getBoolean("floatRight", true), kv.getFloat("floatY", .8f).coerceIn(0f, 1f)))
        private set
    var small by mutableStateOf(kv.getBoolean("floatSmall", false))
        private set
    fun move(s: FloatSpot) { spot = s; kv.edit().putBoolean("floatRight", s.right).putFloat("floatY", s.y).apply() }
    fun fold(v: Boolean) { small = v; kv.edit().putBoolean("floatSmall", v).apply() }
}

/** [top]、[bottom]：顶栏、迷你播放条和底栏占的地方，悬浮窗只在中间这一段里 */
@Composable internal fun PluginFloatHost(top: Dp, bottom: Dp, modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    val f = PluginFloats.shown(nav.stack.lastOrNull())
    if (f == null || nav.player || (Screen.landscape && nav.stack.lastOrNull() == Page.CoverFlow)) return
    val scope = rememberCoroutineScope()
    var area by remember { mutableStateOf(IntSize.Zero) }
    var me by remember { mutableStateOf(IntSize.Zero) }
    // 离该在的位置差多少：拖着时跟手，松手后滑回去
    val off = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val spot = FloatPref.spot
    Box(modifier.fillMaxSize().systemBarsPadding().padding(top = top, bottom = bottom, start = 10.dp, end = 10.dp).imePadding().onSizeChanged { area = it }) {
        Box(
            Modifier.offset {
                val p = (spot.at(area, me) + off.value).round()
                IntOffset(p.x.coerceIn(0, (area.width - me.width).coerceAtLeast(0)), p.y.coerceIn(0, (area.height - me.height).coerceAtLeast(0)))
            }
                .onSizeChanged { me = it }.graphicsLayer { alpha = if (area == IntSize.Zero || me == IntSize.Zero) 0f else 1f }
                .pointerInput(Unit) {
                    fun drop() {
                        val p = FloatPref.spot.at(area, me) + off.value
                        FloatPref.move(FloatSpot.of(p, area, me))
                        val rest = p - FloatPref.spot.at(area, me)
                        scope.launch { off.snapTo(rest); off.animateTo(Offset.Zero, Motion.standard()) }
                    }
                    detectDragGestures(onDragEnd = ::drop, onDragCancel = ::drop) { ch, d -> ch.consume(); scope.launch { off.snapTo(off.value + d) } }
                },
        ) { FloatBody(f, FloatPref.small, spot.right) { openPluginTarget(nav, f.open) } }
    }
}

@Composable private fun FloatBody(f: PluginFloats.Item, small: Boolean, right: Boolean, onOpen: () -> Unit) {
    val p = c
    val skin = Modifier.shadow(6.dp).background(p.sheet).nbf(1.dp, p.k)
    if (small) {
        val what = tr("展开悬浮窗")
        Row(
            Modifier.semantics { contentDescription = what }.press(.96f, true) { FloatPref.fold(false) }.then(skin).height(40.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (f.tone.isNotEmpty()) { StatusDot(f.tone, size = 9.dp); Spacer(Modifier.width(7.dp)) }
            T(trKnown(f.brief.ifEmpty { f.title }), 13, w = 700, lines = 1, modifier = Modifier.widthIn(max = 120.dp))
        }
        return
    }
    Row(skin.height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        val fold: @Composable () -> Unit = {
            val what = tr("收起悬浮窗")
            Box(Modifier.width(34.dp).fillMaxHeight().semantics { contentDescription = what }.press(haptic = true) { FloatPref.fold(true) }, contentAlignment = Alignment.Center) {
                NIcon(if (right) NIcons.chevronRight else NIcons.back, 14.dp, p.s)
            }
        }
        if (!right) fold()
        Row(Modifier.fillMaxHeight().press(.98f, onClick = onOpen).padding(start = if (right) 8.dp else 0.dp, end = if (right) 0.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(f.cover, 40.dp, f.title)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.widthIn(min = 84.dp, max = 150.dp)) {
                T(f.title, 14, w = 700, lines = 1)
                Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (f.tone.isNotEmpty()) { StatusDot(f.tone); Spacer(Modifier.width(5.dp)) }
                    T(listOf(f.status, f.sub).filter { it.isNotEmpty() }.joinToString(" · ") { trKnown(it) }, 12, p.s, lines = 1)
                }
            }
        }
        if (right) fold()
    }
}
