package cc.catsuki.nekoplay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.pow

/** 从画里取的代表色（OKLCH：亮度、彩度、色相） */
internal data class OutfitSeed(val l: Double, val c: Double, val h: Double)

/**
 * 装扮的色调（纯计算）：一个代表色按固定亮度铺成整套，大面积压低彩度，只有重点色留着颜色；
 * 画压到多淡字才看得清也在这里算，全部按 WCAG 正文 4.5:1
 */
internal object OutfitTone {
    const val READABLE = 4.5

    fun pal(s: OutfitSeed, dark: Boolean): Pal {
        val bc = minOf(s.c * .45, .030)
        fun at(l: Double, c: Double) = Color(ColorPick.fromLch(l, c, s.h))
        if (dark) {
            val ink = at(.96, .008); val page = at(.23, bc)
            // 按钮上是白字，重点色不能太亮；当文字用时又要压得住深色底，取两边都够的亮度
            val acc = at(.655, (s.c * 1.5).coerceIn(.07, .13))
            return Dark.copy(
                k = ink, p = acc, s = at(.80, minOf(bc, .025)), s2 = at(.86, minOf(bc, .02)),
                l1 = ink.copy(alpha = .12f), l2 = ink.copy(alpha = .20f), l3 = ink.copy(alpha = .28f),
                bar = at(.27, bc), pop = at(.35, bc), tagBg = ink, tagFg = page, lyBg = ink, lyFg = page, lyFg2 = page,
                ph = at(.33, bc), page = page, sheet = at(.30, bc),
            )
        }
        val ink = at(.25, bc); val acc = at(.47, (s.c * 1.5).coerceIn(.07, .14))
        return Light.copy(
            k = ink, p = acc, s = at(.43, bc), s2 = at(.38, bc),
            l1 = ink.copy(alpha = .12f), l2 = ink.copy(alpha = .20f), l3 = ink.copy(alpha = .30f),
            bar = at(.95, bc * .4), pop = at(.985, .006), tagBg = ink, lyBg = acc, lyFg2 = at(.38, bc),
            ph = at(.86, bc * .6), page = at(.93, bc * .5), sheet = at(.965, bc * .3),
        )
    }

    private val LIN = DoubleArray(256) { val v = it / 255.0; if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4) }
    private fun lum(r: Int, g: Int, b: Int) = .2126 * LIN[r] + .7152 * LIN[g] + .0722 * LIN[b]
    fun lum(argb: Int) = lum(argb shr 16 and 255, argb shr 8 and 255, argb and 255)
    fun contrast(a: Double, b: Double) = (maxOf(a, b) + .05) / (minOf(a, b) + .05)
    fun contrast(a: Color, b: Color) = contrast(lum(a.toArgb()), lum(b.toArgb()))

    /** 底色 [v]（0~1）压在 [under] 上的结果，和显卡叠图一样在 sRGB 里直接混 */
    fun mix(under: Int, over: Int, v: Double): Int {
        fun ch(s: Int) = ((under shr s and 255) * (1 - v) + (over shr s and 255) * v + .5).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** 每 [n]×[n] 一小块的平均色（按光的强弱平均，眼睛看到的就是这样），除不尽的边上不要 */
    fun blocks(px: IntArray, w: Int, h: Int, n: Int): IntArray {
        val bw = w / n; val bh = h / n
        return IntArray(bw * bh) { i ->
            val x0 = i % bw * n; val y0 = i / bw * n; var r = 0.0; var g = 0.0; var b = 0.0
            for (y in y0 until y0 + n) for (x in x0 until x0 + n) { val c = px[y * w + x]; r += LIN[c shr 16 and 255]; g += LIN[c shr 8 and 255]; b += LIN[c and 255] }
            fun ch(v: Double) = (v / (n * n)).let { m -> ((if (m <= .0031308) 12.92 * m else 1.055 * m.pow(1 / 2.4) - .055) * 255 + .5).toInt().coerceIn(0, 255) }
            (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
        }
    }

    /**
     * 每一行要压多厚的底色，次要文字放在这一行的任何地方都看得清。
     * 每行只看最碍事的那个点（深色模式最亮的、浅色模式最暗的），再往上下各放宽 [spread] 行、抹平，免得出现一道道横杠
     */
    fun need(px: IntArray, w: Int, h: Int, pal: Pal, spread: Int): FloatArray {
        val page = pal.page.toArgb(); val text = lum(pal.s.toArgb())
        val raw = FloatArray(h) { y ->
            var worst = px[y * w]; var wl = lum(worst)
            for (x in 1 until w) { val c = px[y * w + x]; val l = lum(c); if (if (pal.dark) l > wl else l < wl) { worst = c; wl = l } }
            var v = 0.0
            while (v < 1 && contrast(lum(mix(worst, page, v)), text) < READABLE + .1) v += .02
            v.coerceAtMost(1.0).toFloat()
        }
        fun window(y: Int) = (y - spread).coerceAtLeast(0)..(y + spread).coerceAtMost(h - 1)
        val wideOut = FloatArray(h) { y -> window(y).maxOf { raw[it] } }
        return FloatArray(h) { y -> window(y).let { r -> r.sumOf { wideOut[it].toDouble() } / r.count() }.toFloat() }
    }

    /** 折线：[pts] 是 (位置 0~1, 值)，位置从小到大 */
    fun curve(t: Float, vararg pts: Pair<Float, Float>): Float {
        if (t <= pts.first().first) return pts.first().second
        for (i in 1 until pts.size) {
            val (x1, y1) = pts[i]; val (x0, y0) = pts[i - 1]
            if (t <= x1) return y0 + (y1 - y0) * ((t - x0) / (x1 - x0))
        }
        return pts.last().second
    }
}
