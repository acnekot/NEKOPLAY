package cc.catsuki.nekoplay

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink

/**
 * 独占 USB 通道（安卓 14+）：用系统的「首选混音器属性」（AudioManager.setPreferredMixerAttributes）把 USB 声卡交给本应用。
 *
 * 播放器每次建好 AudioTrack（换歌、换采样率）时读它的格式，在声卡支持的混音器属性里找：
 * 1. 一样格式的 BIT_PERFECT（原样直通）：不混音、不重采样、不调音量，数据原样送到声卡；
 * 2. 没有的话找同采样率、同声道的 DEFAULT：声卡跟着音源采样率走，不重采样，但系统仍会混音；
 * 3. 都没有（声卡不支持这个采样率）：交还系统，这首照常放。
 * 系统设好以后会重开输出流，播放器的 AudioTrack 被系统作废、自己重建一次（第一句可能顿一下）。
 *
 * 暂停 15 秒交还声卡：独占时别的应用（导航、通知、视频）没有声音，停下来不该一直占着。
 * 只认主播放器（混音过渡时两台轮流当主播放器；独占开着时不做过渡，见 MixPlanner）。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object AndroidUsbExclusive : UsbExclusive.Host {
    private const val RELEASE_AFTER_PAUSE_MS = 15_000L
    private var am: AudioManager? = null
    private val main = Handler(Looper.getMainLooper())
    private var lead: () -> ExoPlayer = { error("not started") }
    /** 主播放器最近一次建好的 AudioTrack 格式；换主或者释放时清掉 */
    private var track: AudioSink.AudioTrackConfig? = null
    private var trackOwner: ExoPlayer? = null
    /** 现在交给系统的那份属性（null = 没占着） */
    private var applied: Any? = null
    private var appliedDevice: Int = -1
    private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val releaseLater = Runnable { release(); update() }

    fun start(ctx: Context, lead: () -> ExoPlayer, vararg players: ExoPlayer) = runCatching {
        val m = ctx.getSystemService(AudioManager::class.java) ?: return@runCatching
        am = m
        this.lead = lead
        players.forEach { p ->
            p.addAnalyticsListener(object : AnalyticsListener {
                override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                    track = audioTrackConfig; trackOwner = p
                    update()
                }
            })
            p.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (p !== this@AndroidUsbExclusive.lead()) return
                    main.removeCallbacks(releaseLater)
                    if (isPlaying) update() else if (applied != null) main.postDelayed(releaseLater, RELEASE_AFTER_PAUSE_MS)
                }
            })
        }
        m.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (added.any { isUsb(it) }) update() }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.any { it.id == appliedDevice }) { applied = null; appliedDevice = -1 }
                if (removed.any { isUsb(it) }) update()
            }
        }, main)
        if (Build.VERSION.SDK_INT >= 34) watchSystem(ctx, m)
        UsbExclusive.host = this
    }

    /** 系统把属性清掉了（别的应用抢走、声卡重置）：记下来，界面跟着变 */
    @RequiresApi(34)
    private fun watchSystem(ctx: Context, m: AudioManager) {
        m.addOnPreferredMixerAttributesChangedListener(ctx.mainExecutor) { _, device, mix ->
            if (device.id == appliedDevice && mix != applied) { applied = mix; if (mix == null) appliedDevice = -1; update() }
        }
    }

    override fun apply(on: Boolean) { main.post { if (!on) release(); update() } }

    private fun isUsb(d: AudioDeviceInfo) = d.isSink && (d.type == AudioDeviceInfo.TYPE_USB_HEADSET || d.type == AudioDeviceInfo.TYPE_USB_DEVICE)

    private fun usbDevice(m: AudioManager): AudioDeviceInfo? = m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { isUsb(it) }

    private fun name(d: AudioDeviceInfo): String = d.productName?.toString()?.trim().orEmpty().takeIf { it.isNotEmpty() && it != Build.MODEL }.orEmpty()

    private fun update() {
        val m = am ?: return
        val d = usbDevice(m)
        val dev = d?.let { name(it) }.orEmpty()
        fun report(s: UsbExclusive.State, format: String = "", rates: String = "") = UsbExclusive.report(UsbExclusive.Status(s, dev, format, rates))
        if (Build.VERSION.SDK_INT < 34) return report(UsbExclusive.State.OLD_SYSTEM)
        if (d == null) { release(); return report(UsbExclusive.State.NO_DEVICE) }
        if (!UsbExclusive.on) { release(); return report(UsbExclusive.State.OFF) }
        val all = runCatching { m.getSupportedMixerAttributes(d) }.getOrNull().orEmpty()
        if (all.isEmpty()) { release(); return report(UsbExclusive.State.UNSUPPORTED) }
        val rates = UsbExclusive.rangeOf(all.map { it.format.sampleRate })
        val cfg = track?.takeIf { trackOwner === lead() && !it.offload }
            ?: return report(if (applied != null) currentState() else UsbExclusive.State.WAITING, appliedFormat(), rates)
        if (!lead().isPlaying && applied == null) return report(UsbExclusive.State.WAITING, rates = rates)
        val pick = pick(all, cfg)
        if (pick == null) {
            release()
            return report(UsbExclusive.State.NO_MATCH, UsbExclusive.fmt(cfg.sampleRate, bitsOf(cfg.encoding)), rates)
        }
        if (!same(pick, applied)) {
            val ok = runCatching { m.setPreferredMixerAttributes(media, d, pick) }.getOrDefault(false)
            if (!ok) { release(); return report(UsbExclusive.State.NO_MATCH, UsbExclusive.fmt(cfg.sampleRate, bitsOf(cfg.encoding)), rates) }
            applied = pick; appliedDevice = d.id
        }
        report(currentState(), appliedFormat(), rates)
    }

    /** 先找格式完全一样的原样直通，再找同采样率、同声道的普通混音器（位深挑最高的，16 bit 补成 24 / 32 bit 不丢信息） */
    @RequiresApi(34)
    private fun pick(all: List<AudioMixerAttributes>, cfg: AudioSink.AudioTrackConfig): AudioMixerAttributes? {
        fun sameRateCh(f: AudioFormat) = f.sampleRate == cfg.sampleRate && f.channelMask == cfg.channelConfig
        return all.firstOrNull { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT && sameRateCh(it.format) && it.format.encoding == cfg.encoding }
            ?: all.filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT && sameRateCh(it.format) }.maxByOrNull { bitsOf(it.format.encoding) }
    }

    private fun same(a: Any?, b: Any?): Boolean {
        if (Build.VERSION.SDK_INT < 34 || a !is AudioMixerAttributes || b !is AudioMixerAttributes) return a == b
        return a.mixerBehavior == b.mixerBehavior && a.format.sampleRate == b.format.sampleRate &&
            a.format.channelMask == b.format.channelMask && a.format.encoding == b.format.encoding
    }

    private fun currentState(): UsbExclusive.State {
        val a = applied
        if (Build.VERSION.SDK_INT < 34 || a !is AudioMixerAttributes) return UsbExclusive.State.WAITING
        return if (a.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) UsbExclusive.State.BIT_PERFECT else UsbExclusive.State.RATE_ONLY
    }

    private fun appliedFormat(): String {
        val a = applied
        if (Build.VERSION.SDK_INT < 34 || a !is AudioMixerAttributes) return ""
        return UsbExclusive.fmt(a.format.sampleRate, bitsOf(a.format.encoding))
    }

    private fun bitsOf(enc: Int) = when (enc) {
        AudioFormat.ENCODING_PCM_8BIT -> 8
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
        else -> 0
    }

    /** 交还声卡 */
    private fun release() {
        main.removeCallbacks(releaseLater)
        val m = am ?: return
        if (applied == null || Build.VERSION.SDK_INT < 34) { applied = null; return }
        val d = m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == appliedDevice }
        if (d != null) runCatching { m.clearPreferredMixerAttributes(media, d) }
        applied = null; appliedDevice = -1
    }
}
