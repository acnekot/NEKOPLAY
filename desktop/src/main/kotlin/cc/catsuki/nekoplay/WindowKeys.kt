package cc.catsuki.nekoplay

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * 主窗口的键盘：按键先到 [preview]，再到焦点所在的输入框，都没用掉才到 [bubble]。
 * 从 Main.kt 拆出来，测试不用开窗口就能把同样的按键走一遍。
 */
internal object WindowKeys {
    /** 输入框之前：返回、前进、全屏、退出，以及打字时也要管用的组合键 */
    fun preview(e: KeyEvent, mac: Boolean = UiPref.isMac, toggleFull: () -> Unit = {}, quit: () -> Unit): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val cmd = e.isCtrlPressed || e.isMetaPressed
        return when {
            e.key == Key.Escape -> DesktopPlat.back()
            e.isAltPressed && e.key == Key.DirectionLeft -> DesktopPlat.back()
            e.isAltPressed && e.key == Key.DirectionRight -> Keys.nav?.goForward() == true
            e.key == Key.F11 -> { toggleFull(); true }
            // 只有 Mac 的 ⌘Q 是退出，其它系统的 Ctrl+Q 是播放队列（见 Keys.HELP）
            mac && e.key == Key.Q && e.isMetaPressed -> { quit(); true }
            Debug.on && e.key == Key.T && e.isCtrlPressed && e.isShiftPressed -> { TrayState.menuAt = java.awt.MouseInfo.getPointerInfo().location; true }
            cmd && Keys.yieldsToText(e.key) -> false
            else -> Keys.handleCtrl(e.key, cmd)
        }
    }

    /** 输入框之后：不带修饰键的播放控制，和让给文字编辑优先用的 Ctrl + 方向键 */
    fun bubble(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        if (e.isCtrlPressed || e.isMetaPressed) return Keys.yieldsToText(e.key) && Keys.handleCtrl(e.key, true)
        return !e.isAltPressed && Keys.handlePlain(e.key)
    }
}
