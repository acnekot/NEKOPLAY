package cc.catsuki.nekoplay.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ChipRow
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.Fx
import cc.catsuki.nekoplay.FxStore
import cc.catsuki.nekoplay.HoldEnd
import cc.catsuki.nekoplay.LinkBtn
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.Motion
import cc.catsuki.nekoplay.NSlider
import cc.catsuki.nekoplay.NSwitch
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.TagRow
import cc.catsuki.nekoplay.awaitHold
import cc.catsuki.nekoplay.bottomLine
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.switchRow
import cc.catsuki.nekoplay.tr
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable fun FxPage() {
    val p = c
    val fx = FxStore.fx
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("EFFECTS"); Spacer(Modifier.height(4.dp))
                Row(Modifier.switchRow(fx.on) { FxStore.set(fx.copy(on = it)) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { T(tr("效果器"), Fs.HERO, w = 800, lh = 1.3f); if (LocalRowSubs.current) T(tr("均衡器、低音、环绕、响度"), 13, p.s) }
                    NSwitch(fx.on) { FxStore.set(fx.copy(on = it)) }
                }
                Spacer(Modifier.height(12.dp)); Rule()
            }
        }
        item {
            Column(Modifier.padding(top = 18.dp)) {
                TagRow("PRESET", 0.dp); Spacer(Modifier.height(10.dp))
                val names = Fx.PRESETS.map { it.first } + if (Fx.PRESETS.none { it.first == fx.preset }) listOf(fx.preset) else emptyList()
                ChipRow(names, names.indexOf(fx.preset)) { i -> Fx.PRESETS.getOrNull(i)?.let { (n, b) -> FxStore.set(fx.copy(preset = n, bands = b, on = true)) } }
            }
        }
        item {
            Column(Modifier.padding(top = 22.dp)) {
                TagRow("EQUALIZER", 0.dp) { LinkBtn("归零") { FxStore.set(fx.copy(bands = List(10) { 0f }, preset = "默认")) } }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().height(230.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Fx.FREQS.forEachIndexed { i, f ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            val bInt = fx.bands[i].roundToInt()
                            T((if (bInt > 0) "+" else "") + "$bInt", 11, if (fx.bands[i] != 0f) p.p else p.s, 600, mono = true)
                            Spacer(Modifier.height(4.dp))
                            VSlider(fx.bands[i], -12f..12f, Modifier.weight(1f), onDone = { FxStore.set(FxStore.fx) }) { v ->
                                FxStore.set(FxStore.fx.copy(bands = FxStore.fx.bands.toMutableList().also { it[i] = (v * 2).toInt() / 2f }, preset = "自定义", on = true), save = false)
                            }
                            Spacer(Modifier.height(6.dp))
                            T(if (f >= 1000) "${f / 1000}k" else "$f", 11, p.s, mono = true)
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(top = 22.dp)) {
                TagRow("EFFECTS", 0.dp); Spacer(Modifier.height(4.dp))
                FxRow("低音增强", fx.bass) { FxStore.set(FxStore.fx.copy(bass = it, on = true), save = false) }
                FxRow("环绕 / 3D", fx.surround) { FxStore.set(FxStore.fx.copy(surround = it, on = true), save = false) }
                FxRow("响度增强", fx.loud) { FxStore.set(FxStore.fx.copy(loud = it, on = true), save = false) }
                if (LocalRowSubs.current) T(tr("效果因设备而异；部分手机不支持某些效果时会自动跳过。"), 12, p.s, lines = 3, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

@Composable private fun FxRow(label: String, v: Float, onChange: (Float) -> Unit) {
    val p = c
    Column(Modifier.fillMaxWidth().bottomLine().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { T(tr(label), 16, w = 600, modifier = Modifier.weight(1f)); T("${(v * 100f).roundToInt()}%", 13, p.p, 600, mono = true) }
        NSlider(v, 0f..1f, onDone = { FxStore.set(FxStore.fx) }, onChange = onChange)
    }
}

/**
 * 竖向滑块（均衡器用）：中线是 0dB，往上加、往下减。
 * 和设置里的横滑条一样，手指按住约 0.3 秒才开始拖，鼠标按下立刻生效：滑条竖着，碰到就动的话上下滚页面全会误改
 */
@Composable fun VSlider(value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier, onDone: () -> Unit, onChange: (Float) -> Unit) {
    val p = c
    val curChange = androidx.compose.runtime.rememberUpdatedState(onChange)
    val curDone = androidx.compose.runtime.rememberUpdatedState(onDone)
    val f = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val curF = androidx.compose.runtime.rememberUpdatedState(f)
    var active by remember { mutableStateOf(false) }
    var hold by remember { mutableStateOf(false) }
    val nav = LocalNav.current
    val haptic = LocalHapticFeedback.current
    val grow = animateFloatAsState(if (active) 1f else if (hold) .5f else 0f, Motion.quick(), label = "vs")
    Box(modifier.width(32.dp).pointerInput(range) {
        fun at(y: Float) = range.start + (1f - (y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)) * (range.endInclusive - range.start)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type != PointerType.Mouse) {
                hold = true
                val r = awaitHold(down)
                hold = false
                // 按着方块就直接拖：像是想调，不是滚页面，提示一下
                val onThumb = abs(down.position.y - size.height * (1f - curF.value)) < 18.dp.toPx()
                if (r == HoldEnd.MOVED && onThumb) nav.toast = tr("长按后再拖动")
                if (r != HoldEnd.HELD) return@awaitEachGesture
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            active = true
            try {
                curChange.value(at(down.position.y)); down.consume()
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    curChange.value(at(ch.position.y)); ch.consume()
                }
            } finally { active = false }
            curDone.value()
        }
    }.drawBehind {
        val x = size.width / 2; val w = (4f + 2f * grow.value).dp.toPx(); val t = (14f + 4f * grow.value).dp.toPx()
        val mid = size.height / 2; val y = size.height * (1 - f)
        drawRect(p.l3, Offset(x - w / 2, 0f), Size(w, size.height))
        drawRect(p.p, Offset(x - w / 2, minOf(mid, y)), Size(w, abs(mid - y)))
        drawRect(p.k, Offset(x - 6.dp.toPx(), mid - .5.dp.toPx()), Size(12.dp.toPx(), 1.dp.toPx()))
        drawRect(p.p, Offset(x - t / 2, (y - t / 2).coerceIn(0f, (size.height - t).coerceAtLeast(0f))), Size(t, t))
    })
}
