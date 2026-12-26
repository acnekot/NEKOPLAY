package cc.catsuki.nekoplay

/** 桌面歌词的扫光什么时候要重画：句子唱完、还没开口、关了逐字高亮时画面不变，不用跟着每一帧走 */
internal class DeskSweep {
    private var text = ""
    private var px = 0f

    /** 主句 [t] 排好版了，几行字加起来宽 [width] 像素 */
    fun laid(t: String, width: Float) { text = t; px = width }

    fun rest(lines: List<LyricLine>, at: Long, karaoke: Boolean): Long {
        val cur = lines.getOrNull(Lrc.indexAt(lines, at).coerceAtLeast(0))
        // 刚换句、新句还没排版：先按每帧都画算
        return restMs(lines, at, karaoke, if (cur != null && cur.text.ifEmpty { "♪" } == text) px else Float.MAX_VALUE)
    }

    companion object {
        const val NEVER = Long.MAX_VALUE / 2

        /** 没有逐字时间的一句，从头扫到尾用多久 */
        fun lineMs(lines: List<LyricLine>, i: Int): Long = ((lines.getOrNull(i + 1)?.t ?: (lines[i].t + 5000)) - lines[i].t).coerceAtLeast(300)

        /** 歌词时间 [at] 之后多少毫秒画面才会变；0 = 正在扫光。整句匀速扫的按 [px]（字宽）算走一个像素要多久 */
        fun restMs(lines: List<LyricLine>, at: Long, karaoke: Boolean, px: Float): Long {
            if (lines.isEmpty()) return NEVER
            val i = Lrc.indexAt(lines, at).coerceAtLeast(0)
            val cur = lines[i]
            val toNext = lines.getOrNull(i + 1)?.let { it.t - at } ?: NEVER
            if (!karaoke) return toNext
            val ws = cur.words
            val start = if (ws == null) cur.t else ws.minOfOrNull { it.t } ?: return toNext
            val end = if (ws == null) cur.t + lineMs(lines, i) else ws.maxOf { it.t + it.d.coerceAtLeast(1) }
            return when {
                at < start -> minOf(start - at, toNext)
                at >= end -> toNext
                ws != null -> 0L
                else -> minOf((lineMs(lines, i) / px.coerceAtLeast(1f)).toLong(), toNext)
            }.coerceAtLeast(0L)
        }
    }
}
