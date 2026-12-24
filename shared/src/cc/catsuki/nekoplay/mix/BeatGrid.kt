package cc.catsuki.nekoplay.mix

/** 一首歌的拍子：每 [beatMs] 一拍，[firstMs] 上正好有一拍。只有真的测出节拍的歌才有 */
internal class BeatGrid(val beatMs: Float, val firstMs: Float) {
    /** [posMs] 离它前面最近的一拍过去了多久（0..beatMs） */
    fun since(posMs: Float): Float { val r = (posMs - firstMs) % beatMs; return if (r < 0f) r + beatMs else r }

    companion object {
        /** 没测出节拍（bpm 是 0）返回 null */
        fun of(bpm: Float, firstMs: Float): BeatGrid? = if (bpm > 0f) BeatGrid(60_000f / bpm, firstMs) else null
        fun of(a: TrackAnalysis): BeatGrid? = of(a.bpm, a.downbeatMs.toFloat())
    }
}
