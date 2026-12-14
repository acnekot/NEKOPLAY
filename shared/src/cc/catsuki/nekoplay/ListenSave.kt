package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 边听边存：播放在线曲目时自动保存为本地下载文件。
 * 支持分别开关免费歌曲与 VIP 曲库歌曲，以及「仅存常听歌曲」省空间模式。
 */
object ListenSave {
    private val kv by lazy { Plat.prefs("ui") }
    private var loaded = false

    var freeOn by mutableStateOf(false)
        private set
    var vipOn by mutableStateOf(false)
        private set
    var frequentOnly by mutableStateOf(false)
        private set

    const val FREQUENT_MIN_PLAYS = 3

    val anyOn: Boolean
        get() {
            ensureLoaded()
            return freeOn || vipOn
        }

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        freeOn = kv.getBoolean("ls_free", false)
        vipOn = kv.getBoolean("ls_vip", false)
        frequentOnly = kv.getBoolean("ls_freq", false)
    }

    fun setFree(on: Boolean) {
        ensureLoaded()
        freeOn = on
        kv.edit().putBoolean("ls_free", on).apply()
    }

    fun setVip(on: Boolean) {
        ensureLoaded()
        vipOn = on
        kv.edit().putBoolean("ls_vip", on).apply()
    }

    fun updateFrequentOnly(on: Boolean) {
        ensureLoaded()
        frequentOnly = on
        kv.edit().putBoolean("ls_freq", on).apply()
    }

    /** 纯规则判定（供运行时与单测共用） */
    fun shouldSave(
        track: Track,
        restricted: Boolean,
        isVipQuality: Boolean,
        playCount: Int,
        alreadyDownloaded: Boolean,
    ): Boolean {
        ensureLoaded()
        if (track.local || track.src != null || restricted || alreadyDownloaded) return false
        val tierAllowed = if (isVipQuality) vipOn else freeOn
        if (!tierAllowed) return false
        if (frequentOnly && playCount < FREQUENT_MIN_PLAYS) return false
        return true
    }

    fun onTrackPlayed(track: Track, restricted: Boolean, quality: Int) {
        if (!Features.on("dl")) return
        val plays = Stats.songs.value[track.id]?.plays ?: 0
        val isVipQuality = quality >= 2
        if (shouldSave(track, restricted, isVipQuality, plays, Downloads.has(track.id))) {
            Downloads.download(track, quality)
        }
    }
}
