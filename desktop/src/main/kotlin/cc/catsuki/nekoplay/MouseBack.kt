package cc.catsuki.nekoplay

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.pointerInput

/** 鼠标侧键（后退）= 返回，和 Esc 一样一次退一层。先于页面里的控件接住，光标底下的按钮不会跟着被点 */
internal fun Modifier.mouseBack(onBack: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        var held = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val down = e.buttons.isBackPressed
            if (down && !held && e.type == PointerEventType.Press) { onBack(); e.changes.forEach { it.consume() } }
            held = down
        }
    }
}
