package cc.catsuki.nekoplay

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer

/**
 * 安卓的系统音频输出：设备面板显示声音现在从哪出（本机扬声器、蓝牙、有线 / USB 耳机），并能在已连的输出之间切换。
 *
 * 切换只改本应用的声音走向（ExoPlayer.setPreferredAudioDevice），系统别的声音不受影响；
 * 选中的设备断开后自动跟回系统。
 * 偏好不存盘：设备 id 每次连接都会变，重启后一律跟随系统。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object AndroidAudioOut {
    private var am: AudioManager? = null
    private val players = mutableListOf<ExoPlayer>()
    /** 用户在面板里选的输出；null = 跟随系统 */
    private var preferred: AudioDeviceInfo? = null
    private val main = Handler(Looper.getMainLooper())
    private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val later = Runnable { refresh() }

    fun start(ctx: Context, vararg exo: ExoPlayer) = runCatching {
        val m = ctx.getSystemService(AudioManager::class.java) ?: return@runCatching
        am = m
        players += exo
        AudioOut.chooser = { r -> main.post { choose(r) } }
        AudioOut.refresher = { main.post { refresh() } }
        // 连上 / 断开蓝牙、插拔耳机：马上读一次；系统切路由比设备上报慢一点，过一会儿再读一次
        m.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                // 新连上耳机 / 蓝牙：之前手动选的输出作废，跟系统一起切过去
                if (added.any { kindOf(it.type).let { k -> k != null && k != AudioOut.LOCAL } }) apply(null)
                if (added.any { kindOf(it.type) != null }) changed()
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                val p = preferred
                if (p != null && removed.any { it.id == p.id }) apply(null)
                if (removed.any { kindOf(it.type) != null }) changed()
            }
        }, main)
        refresh()
    }

    private fun changed() {
        refresh()
        main.removeCallbacks(later)
        main.postDelayed(later, 800)
    }

    /** 这类设备算哪一路输出；听筒、通话蓝牙（SCO）、内部总线之类不算 */
    private fun kindOf(t: Int): String? = when (t) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioOut.LOCAL
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST -> AudioOut.BLUETOOTH
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_DOCK -> AudioOut.WIRED
        else -> null
    }

    /** 名字：扬声器和 3.5mm 耳机的 productName 是手机型号，留空让面板按种类叫 */
    private fun toRoute(d: AudioDeviceInfo): AudioOut.Route {
        val kind = kindOf(d.type) ?: AudioOut.LOCAL
        val analog = d.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE)
        val raw = d.productName?.toString()?.trim().orEmpty()
        val name = if (kind == AudioOut.LOCAL || analog || raw == Build.MODEL) "" else raw
        return AudioOut.Route(kind, name, d.id.toString())
    }

    private fun outputs(m: AudioManager): List<AudioDeviceInfo> =
        m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { kindOf(it.type) != null }

    /** 系统现在给媒体声音用的输出；读不到时按「蓝牙 > 有线 > 扬声器」猜 */
    private fun systemNow(m: AudioManager, outs: List<AudioDeviceInfo>): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            m.getAudioDevicesForAttributes(media).firstOrNull { kindOf(it.type) != null }
                ?.let { d -> return outs.firstOrNull { it.id == d.id } ?: d }
        }
        return outs.minByOrNull { rank(it) }
    }

    private fun rank(d: AudioDeviceInfo) = when (kindOf(d.type)) { AudioOut.BLUETOOTH -> 0; AudioOut.WIRED -> 1; else -> 2 }

    private fun refresh() = runCatching {
        val m = am ?: return@runCatching
        val outs = outputs(m)
        val p = preferred
        if (p != null && outs.none { it.id == p.id }) apply(null)
        val now = preferred ?: systemNow(m, outs)
        // 同一副耳机可能同时报经典蓝牙和 LE 两条，按名字合并；扬声器排前面，其余按连接顺序
        val list = outs.sortedBy { if (kindOf(it.type) == AudioOut.LOCAL) 0 else 1 }
            .map { toRoute(it) }.distinctBy { it.kind + "|" + it.name }
            .map { r -> if (now != null && r.kind == kindOf(now.type) && r.name == toRoute(now).name) toRoute(now) else r }
        AudioOut.reportOutputs(list)
        AudioOut.update(now?.let { toRoute(it) } ?: AudioOut.Route())
    }

    private fun choose(r: AudioOut.Route) = runCatching {
        val m = am ?: return@runCatching
        val outs = outputs(m)
        val d = outs.firstOrNull { it.id.toString() == r.id } ?: run { refresh(); return@runCatching }
        // 点的就是正在用的那一路：不动。系统读路由时可能已经算上了我们自己的偏好，所以一旦选过就一直明确指定，直到设备断开
        val cur = preferred ?: systemNow(m, outs)
        if (cur?.id != d.id) apply(d)
        refresh()
    }

    private fun apply(d: AudioDeviceInfo?) {
        preferred = d
        players.forEach { runCatching { it.setPreferredAudioDevice(d) } }
    }
}
