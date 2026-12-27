package cc.catsuki.nekoplay

import kotlin.math.abs

/**
 * 拖进度条时吸附到标记点。按屏幕距离算，歌再长手感也一样：离标记 [near] 以内吸上去，
 * 拖出 [away] 才松开；松开比吸上远一点，手指停在边上时不会来回跳、一直震。
 */
internal class ScrubSnap(private val near: Float, private val away: Float) {
    /** 正吸着的标记（0..1），没吸着是 null */
    var held: Float? = null
        private set

    /** 手指在 [x]（像素），进度条宽 [width]：返回该用的位置（0..1）；刚吸上一个标记时调一次 [onCatch] */
    fun move(x: Float, width: Float, targets: List<Float>, onCatch: () -> Unit): Float {
        val raw = (x / width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        fun dist(t: Float) = abs(t * width - x)
        held?.let { if (it in targets && dist(it) <= away) return it }
        val hit = targets.minByOrNull(::dist)?.takeIf { dist(it) <= near }
        if (hit != null && hit != held) onCatch()
        held = hit
        return hit ?: raw
    }

    fun release() { held = null }
}
