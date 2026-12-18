package cc.catsuki.nekoplay

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 「均衡」取色算法：在 OKLab / OKLCH 感知色彩空间里取色和配色（纯计算，不碰界面）。
 *
 * 和莫奈（HSL 色相分桶）的区别：
 * - 取种子：把封面像素在 OKLab 里聚成几类，按「占画面多少 × 颜色鲜不鲜」打分，挑能代表整张封面的颜色；
 *   黑白、灰调封面就给接近中性的灰，不会硬拉成很艳的颜色；接近纯黑纯白的边框、留白不参与。
 * - 生成配色：每个角色用固定的感知亮度 L，只按种子的色相和彩度上色，黄色、青色和蓝色的背景看起来一样亮；
 *   超出屏幕色域时只降彩度、不改色相。
 */
object ColorPick {
    // ---------- sRGB ↔ OKLab ----------
    private fun lin(c: Int): Double { val v = c / 255.0; return if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4) }
    private fun gam(v: Double): Double = if (v <= .0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - .055

    /** ARGB → OKLab（L 0~1，a/b 约 -0.4~0.4） */
    fun lab(argb: Int): DoubleArray {
        val r = lin(argb shr 16 and 255); val g = lin(argb shr 8 and 255); val b = lin(argb and 255)
        val l = cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b)
        val m = cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b)
        val s = cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b)
        return doubleArrayOf(
            .2104542553 * l + .7936177850 * m - .0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + .4505937099 * s,
            .0259040371 * l + .7827717662 * m - .8086757660 * s,
        )
    }

    /** OKLab → 线性 sRGB（可能超出 0~1，用来判断是否在色域内） */
    private fun linRgb(lt: Double, a: Double, b: Double): DoubleArray {
        val l = (lt + .3963377774 * a + .2158037573 * b).let { it * it * it }
        val m = (lt - .1055613458 * a - .0638541728 * b).let { it * it * it }
        val s = (lt - .0894841775 * a - 1.2914855480 * b).let { it * it * it }
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + .2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - .3413193965 * s,
            -.0041960863 * l - .7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun deg(rad: Double) = (rad * 180 / PI).let { if (it < 0) it + 360 else it }

    /** ARGB → (L, chroma, h°) */
    fun lch(argb: Int): Triple<Double, Double, Double> {
        val (lt, a, b) = lab(argb).let { Triple(it[0], it[1], it[2]) }
        val h = deg(atan2(b, a))
        return Triple(lt, sqrt(a * a + b * b), h)
    }

    /** (L, chroma, h°) → ARGB；超出 sRGB 色域时保持 L 和色相，二分降低彩度 */
    fun fromLch(lt: Double, chroma: Double, h: Double): Int {
        val hr = h * PI / 180
        fun inGamut(c: Double) = linRgb(lt, c * cos(hr), c * sin(hr)).all { it in -1e-4..1.0001 }
        var c = chroma.coerceAtLeast(0.0)
        if (!inGamut(c)) {
            var lo = 0.0; var hi = c
            repeat(18) { val mid = (lo + hi) / 2; if (inGamut(mid)) lo = mid else hi = mid }
            c = lo
        }
        val rgb = linRgb(lt, c * cos(hr), c * sin(hr))
        fun ch(v: Double) = (gam(v.coerceIn(0.0, 1.0)) * 255 + .5).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(rgb[0]) shl 16) or (ch(rgb[1]) shl 8) or ch(rgb[2])
    }

    /** 用种子的色相和彩度，按指定感知亮度出一个颜色；彩度 = 种子彩度 × [scale]，限制在 [minC]~[maxC] */
    fun tone(seed: Int, lt: Double, scale: Double, minC: Double = 0.0, maxC: Double = .37): Int {
        val (_, c, h) = lch(seed)
        return fromLch(lt, (c * scale).coerceIn(minC, maxC), h)
    }

    // ---------- 取种子色 ----------
    /** 从缩略图像素里挑一个代表色：OKLab 里 k-means 聚类，再按面积和彩度打分 */
    fun seed(px: IntArray): Int? {
        val pts = ArrayList<DoubleArray>(px.size)
        for (c in px) {
            if ((c ushr 24) < 128) continue
            pts += lab(c)
        }
        if (pts.isEmpty()) return null
        val k = minOf(6, pts.size)
        // 初始中心：按亮度排序后等距取样，结果稳定可复现
        val sorted = pts.sortedBy { it[0] }
        val cen = Array(k) { sorted[(it * 2 + 1) * sorted.size / (2 * k)].copyOf() }
        val owner = IntArray(pts.size)
        repeat(10) {
            val sum = Array(k) { DoubleArray(3) }; val n = IntArray(k)
            for ((i, p) in pts.withIndex()) {
                var best = 0; var bd = Double.MAX_VALUE
                for (j in 0 until k) {
                    val d = (p[0] - cen[j][0]).let { it * it } + (p[1] - cen[j][1]).let { it * it } + (p[2] - cen[j][2]).let { it * it }
                    if (d < bd) { bd = d; best = j }
                }
                owner[i] = best; n[best]++
                sum[best][0] += p[0]; sum[best][1] += p[1]; sum[best][2] += p[2]
            }
            for (j in 0 until k) if (n[j] > 0) for (d in 0..2) cen[j][d] = sum[j][d] / n[j]
        }
        val count = IntArray(k).also { cnt -> owner.forEach { cnt[it]++ } }
        var best = -1; var bestScore = -1.0
        for (j in 0 until k) {
            if (count[j] == 0) continue
            val share = count[j].toDouble() / pts.size
            val (lt, a, b) = Triple(cen[j][0], cen[j][1], cen[j][2])
            val chroma = sqrt(a * a + b * b)
            // 接近纯黑 / 纯白的块（边框、留白）权重压低，但不完全排除，整张黑白封面照样能取到
            val light = (1 - (abs(lt - .6) - .28).coerceAtLeast(0.0) * 2.5).coerceIn(.15, 1.0)
            // 彩度加分有上限：鲜艳的小点缀赢不过占大半画面的主色
            val vivid = .35 + (chroma / .1).coerceAtMost(1.3)
            val score = share.pow(.8) * vivid * light
            if (score > bestScore) { bestScore = score; best = j }
        }
        if (best < 0) return null
        val c = cen[best]
        return fromLch(c[0], sqrt(c[1] * c[1] + c[2] * c[2]), deg(atan2(c[2], c[1])))
    }
}
