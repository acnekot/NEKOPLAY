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
    /** macOS 菜单栏歌词已唱部分颜色，"#RRGGBB" / "#AARRGGBB"；空串 = 跟随菜单栏主文字色 */
    var sungColor by mutableStateOf("")
        private set
    /** macOS 菜单栏歌词未唱部分颜色；空串 = 跟随菜单栏次要文字色 */
    var unsungColor by mutableStateOf("")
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
        sungColor = normalizeHex(kv.getString("tb_lyric_sung", "") ?: "") ?: ""
        unsungColor = normalizeHex(kv.getString("tb_lyric_unsung", "") ?: "") ?: ""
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

    /** 设已唱颜色；传空串恢复默认，非法的值忽略 */
    fun updateSungColor(hex: String) {
        ensureLoaded()
        val v = if (hex.isBlank()) "" else normalizeHex(hex) ?: return
        sungColor = v
        kv.edit().putString("tb_lyric_sung", v).apply()
    }

    /** 设未唱颜色；传空串恢复默认，非法的值忽略 */
    fun updateUnsungColor(hex: String) {
        ensureLoaded()
        val v = if (hex.isBlank()) "" else normalizeHex(hex) ?: return
        unsungColor = v
        kv.edit().putString("tb_lyric_unsung", v).apply()
    }

    fun resetColors() {
        updateSungColor("")
        updateUnsungColor("")
    }

    /** "#abc" / "abc123" / "#80ABC123" → 大写 "#RRGGBB" 或 "#AARRGGBB"；不合法返回 null */
    fun normalizeHex(raw: String): String? {
        val s = raw.trim().removePrefix("#")
        if (s.isEmpty() || s.any { it !in "0123456789abcdefABCDEF" }) return null
        val full = when (s.length) {
            3 -> s.map { "$it$it" }.joinToString("")
            6, 8 -> s
            else -> return null
        }
        return "#" + full.uppercase()
    }

    /** "#RRGGBB" / "#AARRGGBB" → (r, g, b, a) 各 0..1；不合法返回 null */
    fun hexToRgba(hex: String): DoubleArray? {
        val n = normalizeHex(hex) ?: return null
        val v = n.removePrefix("#").toLong(16)
        val a = if (n.length == 9) (v ushr 24) and 0xFF else 0xFF
        return doubleArrayOf(
            ((v ushr 16) and 0xFF) / 255.0,
            ((v ushr 8) and 0xFF) / 255.0,
            (v and 0xFF) / 255.0,
            a / 255.0,
        )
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

    /** 菜单栏一帧：要显示的文字片段，以及片段里从开头起已唱到的字数（[karaoke] 为 false 时整行都算已唱） */
    data class BarFrame(val text: String, val lit: Int, val karaoke: Boolean)

    /**
     * 逐字时间轴上已唱到的字数（按 UTF-16 字符计，和 [LyricLine.text] 的下标对齐）。
     * 一个字唱过一半就算亮，菜单栏只能整字上色，这样亮起的时机和应用内扫光的中点对得上。
     */
    fun sungChars(words: List<Word>, posMs: Long): Int {
        var sung = 0f
        for (w in words) {
            val len = w.s.length
            if (len <= 0) continue
            val f = when {
                posMs <= w.t -> 0f
                w.d <= 0L || posMs >= w.t + w.d -> 1f
                else -> ((posMs - w.t).toFloat() / w.d.toFloat()).coerceIn(0f, 1f)
            }
            sung += len * f
            if (f < 1f) break
        }
        return (sung + 0.5f).toInt()
    }

    /**
     * 菜单栏歌词的显示片段。
     * - [sung] 为 null：没有逐字时间轴，退回整行（超长句按时间跑马灯或截断，同 [marqueeWindow]）
     * - 有逐字：超长句的可见窗口跟着唱到的位置走，让正在唱的字保持在中间附近；关闭滚动时从头截断加省略号
     */
    fun barFrame(
        text: String,
        maxUnits: Int,
        sung: Int?,
        elapsedMs: Long,
        lineDurationMs: Long,
        marquee: Boolean,
    ): BarFrame {
        if (sung == null) {
            val shown = marqueeWindow(text, maxUnits, elapsedMs, lineDurationMs, marquee)
            return BarFrame(shown, shown.length, false)
        }
        val s = sung.coerceIn(0, text.length)
        if (text.isEmpty() || maxUnits <= 4) return BarFrame(text, s, true)
        val widths = IntArray(text.length) { i -> if (text[i].code > 0x7F) 2 else 1 }
        val totalUnits = widths.sum()
        if (totalUnits <= maxUnits) return BarFrame(text, s, true)
        if (!marquee) {
            val cut = truncateUnits(text, widths, maxUnits)
            val kept = if (cut.endsWith('…')) cut.length - 1 else cut.length
            return BarFrame(cut, s.coerceAtMost(kept), true)
        }
        var focus = 0
        for (i in 0 until s) focus += widths[i]
        val target = (focus - maxUnits / 2).coerceIn(0, totalUnits - maxUnits)
        var acc = 0
        var start = 0
        while (start < text.length && acc < target) {
            acc += widths[start]
            start++
        }
        val sb = StringBuilder()
        var used = 0
        var i = start
        while (i < text.length && used + widths[i] <= maxUnits) {
            sb.append(text[i])
            used += widths[i]
            i++
        }
        return BarFrame(sb.toString(), (s - start).coerceIn(0, sb.length), true)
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
