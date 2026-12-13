package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/**
 * 播放页歌词旁的按钮竖栏：自动隐藏时什么时候显示。
 * 鼠标：靠近（进入这块区域）就显示，离开就收起。
 * 触屏：隐藏时点一下只把竖栏呼出来，这一下不传给下面的按钮；显示后再点才执行按钮。划过照样呼出。
 * 触屏呼出后 [touchHoldMs] 内没再碰就收起。
 */
class SideReveal(val touchHoldMs: Long = 4000L) {
    var mouseNear by mutableStateOf(false)
    var touchShown by mutableStateOf(false)
    /** 每次触碰加一，用来重新计时 */
    var touchTick by mutableIntStateOf(0)
    /** 关掉「自动隐藏」时一直显示 */
    var alwaysShow by mutableStateOf(false)
    val shown: Boolean get() = alwaysShow || mouseNear || touchShown

    /** 触屏按下：返回 true 表示这一下要吞掉（竖栏原本是隐藏的） */
    fun onTouchDown(): Boolean {
        val swallow = !shown
        touchShown = true; touchTick++
        return swallow
    }
    fun onTouchMove() { touchShown = true; touchTick++ }
}

@Composable fun rememberSideReveal(alwaysShow: Boolean): SideReveal {
    val s = remember { SideReveal() }
    s.alwaysShow = alwaysShow
    LaunchedEffect(s.touchTick) {
        if (s.touchShown) { delay(s.touchHoldMs); s.touchShown = false }
    }
    return s
}

/** 套在竖栏外层：在 Initial 阶段先看到事件，隐藏时把触屏的整次按下吞掉，按钮收不到 */
fun Modifier.sideReveal(s: SideReveal): Modifier = pointerInput(s) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val touch = e.changes.any { it.type != PointerType.Mouse }
            if (!touch) {
                when (e.type) {
                    PointerEventType.Enter, PointerEventType.Move -> s.mouseNear = true
                    PointerEventType.Exit -> s.mouseNear = false
                }
                continue
            }
            when (e.type) {
                PointerEventType.Press -> if (s.onTouchDown()) {
                    e.changes.forEach { it.consume() }
                    // 这一下剩下的移动和抬起也吞掉，直到手指全部离开
                    while (true) {
                        val n = awaitPointerEvent(PointerEventPass.Initial)
                        n.changes.forEach { it.consume() }
                        if (n.type == PointerEventType.Move) s.onTouchMove()
                        if (n.changes.none { it.pressed }) break
                    }
                }
                PointerEventType.Move -> s.onTouchMove()
            }
        }
    }
}
