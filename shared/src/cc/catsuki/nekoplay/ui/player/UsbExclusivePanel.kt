package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** USB 接口图标（三叉） */
const val USB_ICON = "s|M12 3v14M9.5 5.5L12 3l2.5 2.5M10 19a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M12 14l-5-3V9" +
    "M6 8a1 1 0 1 0 2 0a1 1 0 1 0 -2 0M12 12l5-3V7M16 5h2v2h-2z"
private const val ALERT_ICON = "s|M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 7v6M12 16v1"

/** 播放页「更多」里的那一行：开着时带上现在的状态 */
fun usbExclusiveLabel(): String {
    val s = UsbExclusive.status
    val tail = when {
        !UsbExclusive.on -> ""
        s.state == UsbExclusive.State.BIT_PERFECT -> " · " + tr("原样直通")
        s.state == UsbExclusive.State.RATE_ONLY -> " · " + tr("跟随采样率")
        else -> " · " + tr("已开启")
    }
    return tr("独占 USB 通道") + tail
}

/** 独占 USB 通道面板：开关 + 声卡状态（照网易云那样一张开关卡、一张状态卡） */
fun usbExclusiveSheet(nav: Nav) {
    nav.sheet = SheetSpec("独占 USB 通道", null, emptyList(), body = { UsbExclusivePanel() })
}

@Composable fun UsbExclusivePanel() {
    val p = c
    val st = UsbExclusive.status
    val old = st.state == UsbExclusive.State.OLD_SYSTEM
    Column(Modifier.fillMaxWidth().padding(horizontal = Sz.PAGE)) {
        val row = Modifier.fillMaxWidth().switchRow(UsbExclusive.on, !old) { UsbExclusive.set(it) }
        Row(row.background(p.l1).padding(start = 16.dp, end = 6.dp).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            T(tr("启用 USB 硬件独占"), Fs.TITLE, if (old) p.s else p.k, 700, modifier = Modifier.weight(1f))
            Box(Modifier.graphicsLayer { alpha = if (old) .45f else 1f }) { NSwitch(UsbExclusive.on && !old) { if (!old) UsbExclusive.set(it) } }
        }
        Spacer(Modifier.height(10.dp))
        val (title, line, tone) = describe(st)
        val col = when (tone) { Tone.GOOD -> p.p; Tone.WARN -> p.bad; Tone.PLAIN -> p.k }
        Row(Modifier.fillMaxWidth().background(p.l1).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            NIcon(if (tone == Tone.WARN) ALERT_ICON else USB_ICON, 24.dp, if (tone == Tone.PLAIN) p.s else col)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                T(title, Fs.BODY, col, 700)
                if (line.isNotEmpty()) { Spacer(Modifier.height(3.dp)); T(line, Fs.SUB, p.s, lines = 3) }
            }
        }
        if (UsbExclusive.on && st.state == UsbExclusive.State.BIT_PERFECT) {
            Spacer(Modifier.height(10.dp))
            T(tr("独占时音量由声卡控制，其他应用暂时没有声音"), Fs.META, p.s, lines = 2)
        }
        Spacer(Modifier.height(8.dp))
    }
}

private enum class Tone { GOOD, WARN, PLAIN }

private fun dev(s: UsbExclusive.Status) = s.device.ifEmpty { tr("USB 声卡") }

/** 状态卡：标题、一行说明、颜色 */
private fun describe(s: UsbExclusive.Status): Triple<String, String, Tone> {
    val rates = if (s.rates.isNotEmpty()) tr("声卡支持") + " " + s.rates else ""
    fun join(vararg x: String) = x.filter { it.isNotEmpty() }.joinToString(" · ")
    return when (s.state) {
        UsbExclusive.State.OLD_SYSTEM -> Triple(tr("需要 Android 14 及以上"), tr("这台手机的系统版本还不能独占 USB 声卡"), Tone.WARN)
        UsbExclusive.State.NO_DEVICE -> Triple(tr("尚未接入 USB 声卡"), tr("请插紧 USB 耳放 / 小尾巴，或检查 Type-C 连接"), Tone.WARN)
        UsbExclusive.State.OFF -> Triple(tr("已接入") + " " + dev(s), tr("打开后，播放时由本应用独占声卡"), Tone.PLAIN)
        UsbExclusive.State.UNSUPPORTED -> Triple(tr("系统没有开放 USB 独占"), join(dev(s), tr("这台手机的厂商没有给 USB 声卡开放这项设置")), Tone.WARN)
        UsbExclusive.State.WAITING -> Triple(dev(s), join(tr("开始播放后接管声卡"), rates), Tone.PLAIN)
        UsbExclusive.State.BIT_PERFECT -> Triple(tr("正在独占 · 原样直通"), join(dev(s), s.format), Tone.GOOD)
        UsbExclusive.State.RATE_ONLY -> Triple(tr("跟随音源采样率"), join(s.format, tr("系统没开放原样直通，声音仍会经过系统混音")), Tone.PLAIN)
        UsbExclusive.State.NO_MATCH -> Triple(tr("声卡不支持这首歌的格式"), join(s.format, tr("这首交还系统播放"), rates), Tone.WARN)
    }
}
