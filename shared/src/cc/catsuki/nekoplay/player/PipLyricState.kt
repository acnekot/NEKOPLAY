package cc.catsuki.nekoplay

/**
 * 画中画桌面歌词的一帧显示状态（#154）：纯计算逻辑，供 iOS 画中画渲染和单测共用。
 * [progress] 为当前句已唱比例（0..1）；逐字歌词平滑推进，逐句歌词整句高亮（1f）。
 */
data class PipLyricFrame(
    val main: String,
    val sub: String,
    val progress: Float,
    val karaoke: Boolean,
    val playing: Boolean,
    val buffering: Boolean,
    val hasLyrics: Boolean,
)

/** 画中画一帧的尺寸（像素）：[top] 是第一行文字框的上边，[subTop] 是第二行的 */
data class PipLyricLayout(val width: Int, val height: Int, val main: Float, val sub: Float, val top: Float, val mainH: Float, val subTop: Float, val subH: Float)

object PipLyricState {
    /** 画布宽度；窗口多宽由系统定，只能决定宽高比 */
    const val WIDTH = 900
    private const val PAD_Y = 14f
    private const val GAP = 4f
    /** 再扁系统的关闭、播放按钮就挤不下了 */
    private const val MIN_H = 112

    /**
     * 高度跟着字号和行数走：窗口宽度归系统管，画布越扁，窗口占的面积越小（#359）。
     * [size] 是设置里的桌面歌词字号（18–60），手机和平板默认 22，对应画布上 46 像素的字。
     */
    fun layout(size: Int, twoLines: Boolean): PipLyricLayout {
        val main = size.coerceIn(18, 60) * 2.1f
        val sub = main * .65f
        val mainH = main * 1.25f
        val subH = sub * 1.25f
        val body = if (twoLines) mainH + GAP + subH else mainH
        // 视频画面的宽高要用偶数
        val h = (kotlin.math.ceil((body + PAD_Y * 2) / 2f).toInt() * 2).coerceAtLeast(MIN_H)
        val top = (h - body) / 2f
        return PipLyricLayout(WIDTH, h, main, sub, top, mainH, top + mainH + GAP, subH)
    }

    /** 和应用内歌词、AirPlay 设备微调（#145）共用同一时间轴 */
    fun syncPosMs(trackId: String?, enginePosMs: Long): Long =
        (enginePosMs + if (trackId != null) LyricOffset.of(trackId) else 0L).coerceAtLeast(0L)

    /** 计算给定歌曲、歌词、播放时刻下的画中画双行内容和逐字高亮比例 */
    fun compute(
        track: Track?,
        lyrics: List<LyricLine>,
        posMs: Long,
        playing: Boolean,
        buffering: Boolean,
        lineMode: Int,
        karaoke: Boolean,
    ): PipLyricFrame {
        if (track == null || lyrics.isEmpty()) {
            return PipLyricFrame(
                main = tr("暂无歌词"),
                sub = "",
                progress = 0f,
                karaoke = false,
                playing = playing,
                buffering = buffering,
                hasLyrics = false,
            )
        }
        val idx = Lrc.indexAt(lyrics, posMs)
        if (idx < 0) {
            val first = lyrics.firstOrNull { it.text.isNotEmpty() }?.text.orEmpty()
            return PipLyricFrame(
                main = track.title.ifEmpty { "♪" },
                sub = if (lineMode == 0) "" else first,
                progress = 0f,
                karaoke = false,
                playing = playing,
                buffering = buffering,
                hasLyrics = true,
            )
        }
        val cur = lyrics[idx]
        val main = cur.text.ifEmpty { "♪" }
        val nextText = lyrics.drop(idx + 1).firstOrNull { it.text.isNotEmpty() }?.text.orEmpty()
        val sub = when (lineMode) {
            0 -> ""
            1 -> cur.tr?.takeIf { it.isNotBlank() } ?: nextText
            else -> nextText
        }
        val words = cur.words
        val useKaraoke = karaoke && !words.isNullOrEmpty()
        val progress = if (useKaraoke) wordProgress(words!!, posMs) else 1f
        return PipLyricFrame(
            main = main,
            sub = sub,
            progress = progress,
            karaoke = useKaraoke,
            playing = playing,
            buffering = buffering,
            hasLyrics = true,
        )
    }

    /** 逐字时间轴进度（按字符数加权，字内线性插值，范围 0..1） */
    fun wordProgress(words: List<Word>, posMs: Long): Float {
        val total = words.sumOf { it.s.length }.coerceAtLeast(1)
        var sung = 0f
        for (w in words) {
            val len = w.s.length.toFloat()
            if (len <= 0f) continue
            when {
                posMs <= w.t -> break
                w.d <= 0L || posMs >= w.t + w.d -> sung += len
                else -> {
                    sung += len * ((posMs - w.t).toFloat() / w.d.toFloat()).coerceIn(0f, 1f)
                    break
                }
            }
        }
        return (sung / total.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 长句水平滚动偏移：文字宽于可见区时，把当前唱到的位置（textWidth * progress）保持在视野中间附近，
     * 避免长句前后被裁切导致看不到正在唱的部分。
     */
    fun scrollOffset(textWidth: Float, maxWidth: Float, progress: Float): Float {
        if (textWidth <= maxWidth || maxWidth <= 0f) return 0f
        val maxShift = textWidth - maxWidth
        val focus = textWidth * progress.coerceIn(0f, 1f)
        return (focus - maxWidth * 0.5f).coerceIn(0f, maxShift)
    }
}
