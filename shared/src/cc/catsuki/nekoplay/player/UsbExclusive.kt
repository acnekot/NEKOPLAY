package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 独占 USB 通道：接了 USB 声卡（解码耳放、小尾巴）时，让本应用的声音不经过系统混音和重采样，按音源原样送到声卡。
 *
 * 目前只有安卓 14 及以上能做（系统的「首选混音器属性」，见 app/AndroidUsbExclusive.kt）。平台接上 [host] 才算有这个功能；
 * 开关存在这里，平台按开关去接管 / 交还声卡，再把现在的状态报回来，界面照着显示。
 */
object UsbExclusive {
    enum class State {
        /** 系统版本不够（安卓 14 以下） */
        OLD_SYSTEM,
        /** 没接 USB 声卡 */
        NO_DEVICE,
        /** 接了，但开关没开 */
        OFF,
        /** 这台手机的系统没有给这张声卡开放混音器设置（厂商没做） */
        UNSUPPORTED,
        /** 开着、声卡在，等开始播放再接管 */
        WAITING,
        /** 正在独占：原样直通，不混音、不重采样、不调音量 */
        BIT_PERFECT,
        /** 系统没开放原样直通，但能让声卡跟着音源的采样率走（仍会经过系统混音） */
        RATE_ONLY,
        /** 声卡不支持这首歌的采样率 / 声道，这首交还系统 */
        NO_MATCH,
    }

    /** device 是声卡名；format 是正在用的格式（「44.1 kHz · 16 bit」）；rates 是声卡支持的采样率范围 */
    data class Status(val state: State = State.NO_DEVICE, val device: String = "", val format: String = "", val rates: String = "")

    /** 平台接上：开关变了就去接管 / 交还声卡 */
    interface Host { fun apply(on: Boolean) }

    var host: Host? = null
        set(v) { field = v; v?.apply(on) }
    /** 这个平台有没有独占 USB 通道 */
    val available: Boolean get() = host != null

    private val kv get() = Plat.prefs("play")
    private var loaded = false
    private var onState by mutableStateOf(false)
    /** 用户打开了独占开关 */
    val on: Boolean get() { if (!loaded) { loaded = true; onState = kv.getBoolean("usbExclusive", false) }; return onState }

    var status by mutableStateOf(Status())
        private set

    fun set(v: Boolean) {
        if (v == on) return
        onState = v
        kv.edit().putBoolean("usbExclusive", v).apply()
        host?.apply(v)
    }

    fun report(s: Status) { if (s != status) status = s }

    /** 声卡被本应用占着（开关开着、声卡在）：这时不做两台播放器同时出声的混音过渡 */
    val engaged: Boolean get() = on && status.state in setOf(State.WAITING, State.BIT_PERFECT, State.RATE_ONLY)

    /** 「44.1 kHz · 24 bit」：采样率整数千赫不带小数，位深 0 = 不写 */
    fun fmt(rate: Int, bits: Int): String {
        val k = rate / 1000.0
        val r = if (rate % 1000 == 0) "${rate / 1000}" else oneDecimal(k)
        return "$r kHz" + if (bits > 0) " · $bits bit" else ""
    }

    /** 一位小数、四舍五入（iOS 上没有 String.format） */
    private fun oneDecimal(x: Double): String {
        val t = kotlin.math.floor(x * 10 + 0.5).toLong()
        return "${t / 10}.${t % 10}"
    }

    /** 声卡支持的采样率：「44.1–384 kHz」，只有一个就写那一个 */
    fun rangeOf(rates: Collection<Int>): String {
        val s = rates.filter { it > 0 }.distinct().sorted()
        if (s.isEmpty()) return ""
        fun k(r: Int) = if (r % 1000 == 0) "${r / 1000}" else oneDecimal(r / 1000.0)
        return if (s.size == 1) "${k(s.first())} kHz" else "${k(s.first())}–${k(s.last())} kHz"
    }
}
