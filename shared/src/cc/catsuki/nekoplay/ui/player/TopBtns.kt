package cc.catsuki.nekoplay

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// ======================= 播放页 / 歌词页右上角的按钮 =======================
// 放哪几个按「播放页按钮」里手机那套的「顶栏右侧」，默认是翻译。经典、封面沉浸、唱片的顶栏和 Spotify 样式的歌词页（手机、宽屏）共用这一份。

/** 这首歌的歌词有没有译文；译文开关只在有译文时出现 */
@Composable internal fun hasLyricTr(id: String): Boolean {
    val lines by rememberLyricLines(id)
    return lines?.any { it.tr != null } == true
}

/**
 * 右上角那几个按钮，长按（电脑上也能右键）换成别的。现在用不上的不画也不占位置；一个都没有时留一格空的，标题才居中，长按这格照样能换。
 * [skip] 是这一页别处已经有、这里不画的按钮；[lt] 是切到歌词的进度，翻译跟着它淡入；旁边还有别的按钮时，翻译没出来就不占位置，别的按钮才靠得到最右边。
 */
@Composable internal fun TopBtns(x: BtnCtx, skip: String? = null, lt: () -> Float = { 1f }) {
    val nav = LocalNav.current
    val all = PlayerLayout.keys(false, "top").filter { it != skip }
    val hasTr = hasLyricTr(x.t.id)
    val hasDev = deviceBtnShown()
    val ks = all.filter { if (it == "tr") hasTr else it != "device" || hasDev }
    if (ks.isEmpty()) {
        val k = all.lastOrNull()
        Box(Modifier.size(44.dp).then(if (k != null) Modifier.holdOver { topBtnSheet(nav, k) } else Modifier))
    }
    ks.forEach { k ->
        key(k) {
            Box(Modifier.holdOver { topBtnSheet(nav, k) }.then(if (k == "tr") Modifier.trFade(ks.size > 1, lt) else Modifier)) { PBtn(k, x) }
        }
    }
}

/** 翻译跟着 [lt] 淡入；[grow] 时宽度也从 0 长出来 */
private fun Modifier.trFade(grow: Boolean, lt: () -> Float) =
    if (!grow) graphicsLayer { alpha = lt() }
    else graphicsLayer { alpha = lt(); clip = true }.layout { m, cs ->
        val pl = m.measure(cs)
        layout((pl.width * lt().coerceIn(0f, 1f)).roundToInt(), pl.height) { pl.place(0, 0) }
    }

/** 播放页顶栏一行：[title] 按整行居中，不管两边各有几个按钮；左右放不下时才往空的那边让。高度由 [modifier] 定 */
@Composable internal fun TopRow(modifier: Modifier, start: @Composable () -> Unit, title: @Composable () -> Unit, end: @Composable () -> Unit) =
    Layout(listOf(start, title, end), modifier) { (ss, ts, es), cs ->
        val free = cs.copy(minWidth = 0, minHeight = 0)
        val sp = ss.map { it.measure(free) }
        val ep = es.map { it.measure(free) }
        val left = sp.sumOf { it.width }
        val right = ep.sumOf { it.width }
        val w = cs.maxWidth
        val tp = ts.map { it.measure(free.copy(maxWidth = (w - left - right).coerceAtLeast(0))) }
        val h = cs.maxHeight
        layout(w, h) {
            var x = 0
            sp.forEach { it.place(x, (h - it.height) / 2); x += it.width }
            tp.forEach { it.place(((w - it.width) / 2).coerceAtMost(w - right - it.width).coerceAtLeast(left), (h - it.height) / 2) }
            x = w - right
            ep.forEach { it.place(x, (h - it.height) / 2); x += it.width }
        }
    }

/** 选右上角 [cur] 这个位置放哪个按钮；选中的和它对调位置，换下来的不会丢 */
internal fun topBtnSheet(nav: Nav, cur: String) {
    val here = PlayerLayout.keys(false, "top")
    nav.sheet = SheetSpec("顶栏右侧", null, PlayerLayout.BTNS.filter { PlayerLayout.avail(it.key) && (it.key == cur || it.key !in here) }.map { b ->
        SheetItem(b.name, lead = { BtnFace(b.key, it) }, on = b.key == cur) { PlayerLayout.swap(false, cur, b.key) }
    })
}

/** 选择菜单里每个按钮的样子，和播放页上画的一样 */
@Composable private fun BtnFace(k: String, size: Dp) = Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    val icon = when (k) {
        "like" -> NIcons.heartLine
        "mode" -> NIcons.modeSeq
        "sleep" -> NIcons.moon
        "dl" -> NIcons.download
        "more" -> NIcons.more
        "comment" -> NIcons.comment
        "queue" -> NIcons.queue
        "card" -> NIcons.image
        "offset" -> NIcons.shift
        "device" -> DEVICE_ICON
        else -> null
    }
    if (icon != null) NIcon(icon, 22.dp) else CharBox(PlayerLayout.btn(k).short, false)
}

/** 盖在按钮外面的长按：里面的按钮照常点，按住到时间才接管，松手时里面就不算点了；电脑右键等于长按 */
@Composable private fun Modifier.holdOver(act: () -> Unit): Modifier {
    if (LocalStill.current != null) return this // 样式预览里不接长按
    val cur by rememberUpdatedState(act)
    val haptic = LocalHapticFeedback.current
    return pointerInput(Unit) {
        awaitEachGesture {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                e.changes.forEach { it.consume() }
                cur()
                return@awaitEachGesture
            }
            val down = e.changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: return@awaitEachGesture
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (ended != null) return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            cur()
            do {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                ev.changes.forEach { it.consume() }
            } while (ev.changes.any { it.pressed })
        }
    }
}
