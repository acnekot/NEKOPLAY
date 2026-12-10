package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** 播放设备图标（显示器 + 音箱） */
const val DEVICE_ICON = "s|M3 5h12v9H3zM7 18h4M9 14v4M18 6h3v12h-3zM19.5 15h.01"

/**
 * 播放设备选择（#57 player.devicePicker）：本机 + 插件发布的远端会话；每个会话下面列出插件给的操作（如「在此设备播放」）。
 * 选远端后，播放条、播放页、系统媒体控件、快捷键都改为显示和控制那台设备；随时可以切回本机。
 */
fun deviceSheet(nav: Nav) {
    val list = Remote.sessions.value
    val cur = Remote.active.value
    val sub = cur?.let { tr("正在控制") + "：${it.name}" + if (!it.connected) " · " + tr("已断开") else "" } ?: (tr("正在本机播放") + "：${DeviceIdentity.name}")
    nav.sheet = SheetSpec(tr("播放设备"), sub, buildList {
        add(SheetItem((if (cur == null) "✓  " else "    ") + tr("这台设备") + "（${DeviceIdentity.name}）") { Remote.select(null) })
        list.forEach { s ->
            val state = if (s.connected) tr("已连接") else tr("已断开")
            val err = s.error.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""
            add(SheetItem((if (cur?.key == s.key) "✓  " else "    ") + "${s.name} · $state$err", danger = !s.connected) { Remote.select(s.key) })
            s.actions.forEach { (id, label) -> add(SheetItem("        $label") { Remote.send(s, JSONObject().put("op", "action").put("id", id)) }) }
        }
    })
}

/** 播放条 / 播放页上的设备按钮：没有远端会话时不显示；正在控制远端时高亮并显示设备名 */
@Composable fun DeviceBtn(size: Dp = 44.dp, label: Boolean = false) {
    val nav = LocalNav.current
    val list by Remote.sessions.collectAsState()
    val cur by Remote.active.collectAsState()
    if (list.isEmpty() && cur == null) return
    val col = when { cur == null -> c.k; cur!!.connected -> c.p; else -> c.bad }
    Row(Modifier.height(size).press(haptic = true) { deviceSheet(nav) }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size * .5f), contentAlignment = Alignment.Center) { NIcon(DEVICE_ICON, size * .5f, col) }
        if (label && cur != null) {
            Spacer(Modifier.width(6.dp))
            T(cur!!.name + if (!cur!!.connected) " · " + tr("已断开") else "", 12, col, 700, modifier = Modifier.widthIn(max = 140.dp))
        }
    }
}
