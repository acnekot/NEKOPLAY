package cc.catsuki.nekoplay

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.pointerInput

/** 鼠标侧键（后退 / 前进）= 返回 / 前进，一次走一层。先于页面里的控件接住，光标底下的按钮不会跟着被点 */
internal fun Modifier.mouseBack(onBack: () -> Unit): Modifier = mouseBack(onBack, {})

internal fun Modifier.mouseBack(onBack: () -> Unit, onForward: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        var heldBack = false
        var heldFwd = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val back = e.buttons.isBackPressed
            val fwd = e.buttons.isForwardPressed
            if (e.type == PointerEventType.Press) {
                if (back && !heldBack) { onBack(); e.changes.forEach { it.consume() } }
                else if (fwd && !heldFwd) { onForward(); e.changes.forEach { it.consume() } }
            }
            heldBack = back
            heldFwd = fwd
        }
    }
}
