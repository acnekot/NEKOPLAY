package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * 任务栏 / 菜单栏歌词配置与取词逻辑（macOS 顶部菜单栏 + Windows 任务栏共用）。
 * 独立于 DeskLyric，与桌面悬浮歌词互不互斥。
 */
object TaskbarLyric {
    private val kv by lazy { Plat.prefs("ui") }
    private var loaded = false

    const val MIN_WIDTH = 160
    const val MAX_WIDTH = 480

    var on by mutableStateOf(false)
        private set
    var hoverControls by mutableStateOf(true)
        private set
    var fallbackTitle by mutableStateOf(true)
        private set
    var showTr by mutableStateOf(false)
        private set
    var maxWidth by mutableIntStateOf(240)
        private set
    var marquee by mutableStateOf(true)
        private set
    /** Windows 任务栏水平微调偏移（像素） */
    var winOffsetX by mutableIntStateOf(0)
        private set

    enum class HoverBtn { PREV, TOGGLE, NEXT, LIKE }

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        on = kv.getBoolean("tb_lyric_on", false)
        hoverControls = kv.getBoolean("tb_lyric_hover", true)
        fallbackTitle = kv.getBoolean("tb_lyric_fallback", true)
        showTr = kv.getBoolean("tb_lyric_tr", false)
        maxWidth = kv.getInt("tb_lyric_w", 240).coerceIn(MIN_WIDTH, MAX_WIDTH)
        marquee = kv.getBoolean("tb_lyric_marquee", true)
        winOffsetX = kv.getInt("tb_lyric_wx", 0)
    }

    fun updateOn(v: Boolean) {
        ensureLoaded()
        on = v
        kv.edit().putBoolean("tb_lyric_on", v).apply()
    }

    fun updateHoverControls(v: Boolean) {
        ensureLoaded()
        hoverControls = v
        kv.edit().putBoolean("tb_lyric_hover", v).apply()
    }

    fun updateFallbackTitle(v: Boolean) {
        ensureLoaded()
        fallbackTitle = v
        kv.edit().putBoolean("tb_lyric_fallback", v).apply()
    }

    fun updateShowTr(v: Boolean) {
        ensureLoaded()
        showTr = v
        kv.edit().putBoolean("tb_lyric_tr", v).apply()
    }

    fun updateMaxWidth(v: Int) {
        ensureLoaded()
        val clamped = v.coerceIn(MIN_WIDTH, MAX_WIDTH)
        maxWidth = clamped
        kv.edit().putInt("tb_lyric_w", clamped).apply()
    }

    fun updateMarquee(v: Boolean) {
        ensureLoaded()
        marquee = v
        kv.edit().putBoolean("tb_lyric_marquee", v).apply()
    }

    fun updateWinOffsetX(v: Int) {
        ensureLoaded()
        winOffsetX = v
        kv.edit().putInt("tb_lyric_wx", v).apply()
    }

    fun formatTrackFallback(t: Track): String =
        if (t.artist.isNotBlank()) "${t.title} - ${t.artist}" else t.title

    /**
     * 计算当前应显示的主行与副行（译文）：
     * - 前奏（未到首句时间戳）或无歌词时，若开启 fallbackTitle 则返回「歌名 - 歌手」
     */
    fun pickDisplay(
        track: Track?,
        lines: List<LyricLine>,
        posMs: Long,
        preferTr: Boolean = showTr,
        useFallback: Boolean = fallbackTitle,
    ): Pair<String, String> {
        if (track == null) return "" to ""
        val fb = if (useFallback) formatTrackFallback(track) else ""
        if (lines.isEmpty() || posMs < lines.first().t) return fb to ""
        val idx = Lrc.indexAt(lines, posMs)
        if (idx < 0) return fb to ""
        val cur = lines.getOrNull(idx) ?: return fb to ""
        if (cur.text.isBlank()) return fb to ""
        val trText = cur.tr
        return if (preferTr && !trText.isNullOrBlank()) {
            trText to cur.text
        } else {
            cur.text to trText.orEmpty()
        }
    }

    /**
     * 超长句跑马灯切片：头尾各留 15% 停留时间，中间按句内进度平滑右移。
     * 按显示宽度估算（CJK 字符按 2 单位，ASCII 按 1 单位），避免中文被截成半宽。
     */
    fun marqueeWindow(
        text: String,
        maxUnits: Int,
        elapsedMs: Long,
        lineDurationMs: Long,
        enabled: Boolean,
    ): String {
        if (text.isEmpty() || maxUnits <= 4) return text
        val widths = IntArray(text.length) { i -> if (text[i].code > 0x7F) 2 else 1 }
        val totalUnits = widths.sum()
        if (totalUnits <= maxUnits) return text
        if (!enabled) return truncateUnits(text, widths, maxUnits)

        val dur = lineDurationMs.coerceAtLeast(2500L).toFloat()
        val raw = (elapsedMs.coerceAtLeast(0L) / dur).coerceIn(0f, 1f)
        val frac = ((raw - 0.15f) / 0.70f).coerceIn(0f, 1f)
        val maxShift = totalUnits - maxUnits
        val targetStartUnits = (maxShift * frac).roundToInt()

        var acc = 0
        var startIdx = 0
        while (startIdx < text.length && acc < targetStartUnits) {
            acc += widths[startIdx]
            startIdx++
        }
        val sb = StringBuilder()
        var used = 0
        var i = startIdx
        while (i < text.length && used + widths[i] <= maxUnits) {
            sb.append(text[i])
            used += widths[i]
            i++
        }
        return sb.toString()
    }

    private fun truncateUnits(text: String, widths: IntArray, maxUnits: Int): String {
        val sb = StringBuilder()
        var used = 0
        val limit = (maxUnits - 1).coerceAtLeast(1)
        for (i in text.indices) {
            if (used + widths[i] > limit) {
                sb.append('…')
                break
            }
            sb.append(text[i])
            used += widths[i]
        }
        return sb.toString()
    }

    /** 悬停播控按钮动作分发 */
    fun runAction(btn: HoverBtn) {
        when (btn) {
            HoverBtn.PREV -> Ctl.prev()
            HoverBtn.TOGGLE -> Ctl.toggle()
            HoverBtn.NEXT -> Ctl.next()
            HoverBtn.LIKE -> Now.state.value.current?.let { Store.toggleLike(it) {} }
        }
    }
}
