package cc.catsuki.nekoplay

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * 版本指纹：把一个版本的提交号变成一张 12×12 的彩色格子图。
 *
 * 种子只用提交号的前 7 位：本机这一版（BuildMeta）、GitHub 接口、发布订阅里都拿得到，而且和平台无关，
 * 所以同一版在每台设备上、装之前和装之后都是同一张；安装包的 SHA-256 每个平台都不一样，不合适。
 * 挑颜色的次序全部用整数算，各平台结果一致。
 *
 * 配色规则（六种墨色分地盘、23 个暗格、21 个亮格、暗部和亮部的色相偏移、OKLCH 收色）移植自 Dubias 的 shared/palette.ts，
 * 见 https://github.com/Ikaleio/Dubias ，MIT License，Copyright (c) 2026 xqy2006，许可全文在 docs/licenses/Dubias.txt。
 * 原项目的图由模型指纹投影得到，这里换成由提交号生成的随机场。
 */
object VersionPrint {
    const val SIZE = 12
    private const val CELLS = SIZE * SIZE
    private const val INKS = 6
    private const val DEEP = 23
    private const val LIGHT = 21

    /** 提交号里能当种子的部分；不是提交号（空、分支名）就是 null */
    fun key(commit: String?): String? = commit?.trim()?.lowercase()?.takeIf { c -> c.length in 7..40 && c.all { it in '0'..'9' || it in 'a'..'f' } }?.take(7)

    /** mulberry32：只有 32 位整数运算，JVM 和 iOS 上结果一样 */
    private class Rand(seed: Int) {
        private var a = seed
        private fun next(): Int {
            a += 0x6D2B79F5
            var t = a
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            return t xor (t ushr 14)
        }
        fun unit(): Int = next() ushr 8
        /** 四个均匀数相加，近似正态 */
        fun noise(): Int { var s = 0; repeat(4) { s += unit() ushr 12 }; return s - 2 * 4095 }
    }

    /** 一块平滑的随机场：相邻的格子数值接近，颜色才会连成片 */
    private fun field(r: Rand, n: Int): IntArray {
        val raw = IntArray(n * n) { r.noise() }
        return IntArray(n * n) { i ->
            val x = i % n; val y = i / n
            var s = 0
            for (dy in -1..1) for (dx in -1..1) {
                val v = raw[(y + dy).coerceIn(0, n - 1) * n + (x + dx).coerceIn(0, n - 1)]
                s += v * (2 - abs(dy)) * (2 - abs(dx))
            }
            s shr 4
        }
    }

    /** 每格的颜色（ARGB，行优先，外形之外是 0）；[commit] 认不出时返回 null */
    fun cells(commit: String?, shape: PrintShape = PrintShape.SQUARE): IntArray? {
        val seed = key(commit) ?: return null
        val r = Rand(seed.toInt(16) * 0x9E3779B1.toInt())
        r.unit()
        // 前面的墨色占的格子多一些；色相跳过 100–140 度那段发闷的橄榄色
        val hue = IntArray(INKS); val chroma = DoubleArray(INKS); val weight = IntArray(INKS)
        for (k in 0 until INKS) {
            val t = r.unit() % 320
            hue[k] = if (t < 100) t else t + 40
            chroma[k] = .10 + .11 * (r.unit() % 1000) / 1000.0
            weight[k] = r.unit() % 4001 - 2000 + 1500 - 600 * k
        }
        val n = shape.size
        val fields = Array(INKS) { field(r, n) }
        val shade = field(r, n)
        val level = IntArray(n * n)
        val filled = (0 until n * n).filter { shape.filled(it) }
        val deep = filled.size * DEEP / CELLS; val light = filled.size * LIGHT / CELLS
        filled.sortedWith(compareBy({ shade[it] }, { it })).forEachIndexed { rank, i ->
            level[i] = if (rank < deep) 0 else if (rank < filled.size - light) 1 else 2
        }
        return IntArray(n * n) { i ->
            when (shape.at(i)) {
                '.' -> return@IntArray 0
                'K' -> return@IntArray argb(.74, .17, 60.0)
                'L' -> return@IntArray argb(.62, .13, 55.0)
                'E' -> return@IntArray 0xFF18181C.toInt()
                'W' -> level[i] = 0
                'H' -> level[i] = 1
                // 翅膀已经是暗的，身体上不再放暗格，轮廓才清楚
                else -> if (n != SIZE) level[i] = level[i].coerceAtLeast(1)
            }
            var best = 0
            for (k in 1 until INKS) if (weight[k] + 2 * fields[k][i] > weight[best] + 2 * fields[best][i]) best = k
            tone(hue[best].toDouble(), chroma[best], level[i])
        }
    }

    // ---------- 颜色（移植自 Dubias） ----------

    private fun wrap(h: Double) = (h % 360 + 360) % 360

    /** 色相往 [target] 靠，最多 [amount] 度 */
    private fun towards(h: Double, target: Double, amount: Double): Double {
        val d = wrap(target - h + 180) - 180
        return h + sign(d) * min(abs(d), amount)
    }

    /** 橙黄附近是 1，到蓝紫降到 0 */
    private fun warmth(h: Double) = exp(-((wrap(h - 75 + 180) - 180) / 50).pow(2))

    /** 暖色的暗部偏红、其余偏蓝，免得发褐；亮部偏黄 */
    private fun tone(h: Double, c: Double, level: Int): Int = when (level) {
        0 -> argb(.40, min(c, .13), if (h > 15 && h < 100) wrap(h - 35) else towards(h, 265.0, 15.0))
        1 -> argb(.68 + .1 * warmth(h), c, h)
        else -> argb(.89, c * .45, towards(h, 90.0, 10.0))
    }

    private fun linear(l: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(h * kotlin.math.PI / 180); val b = c * sin(h * kotlin.math.PI / 180)
        val x = (l + .3963377774 * a + .2158037573 * b).pow(3)
        val y = (l - .1055613458 * a - .0638541728 * b).pow(3)
        val z = (l - .0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * x - 3.3077115913 * y + .2309699292 * z,
            -1.2684380046 * x + 2.6097574011 * y - .3413193965 * z,
            -.0041960863 * x - .7034186147 * y + 1.7076147010 * z,
        )
    }

    private fun inGamut(rgb: DoubleArray) = rgb.all { it >= -1e-4 && it <= 1 + 1e-4 }

    /** OKLCH → sRGB；超出色域时只降饱和度，亮度和色相不动 */
    private fun argb(l: Double, c: Double, h: Double): Int {
        var chroma = c
        if (!inGamut(linear(l, c, h))) {
            var low = 0.0; var high = c
            repeat(16) { val mid = (low + high) / 2; if (inGamut(linear(l, mid, h))) low = mid else high = mid }
            chroma = low
        }
        var out = 0xFF
        for (v in linear(l, chroma, h)) {
            val x = v.coerceIn(0.0, 1.0)
            val e = if (x <= .0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - .055
            out = (out shl 8) or (e * 255).roundToInt().coerceIn(0, 255)
        }
        return out
    }

    // ---------- 显现（移植自 Dubias 的 web/src/components/fingerprint-palette.tsx） ----------

    /** 每格再分成 4×4 个小点，刚好放下一块 Bayer 矩阵 */
    const val DOTS_PER_CELL = 4
    const val DOTS = SIZE * DOTS_PER_CELL
    private val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    /** 各段占的时长和灰阶数：黑白两色扫进来 → 4 阶 → 8 阶 → 上色（0 = 连续） */
    private val stageLength = floatArrayOf(.32f, .14f, .14f, .4f)
    private val stageLevels = intArrayOf(2, 4, 8, 0)

    private fun easeOut(v: Float) = 1f - (1f - v).pow(4)

    /** OKLab 明度：黑白阶段的深浅按人眼看到的来 */
    fun lightness(argb: Int): Float {
        fun ch(shift: Int): Double {
            val v = (argb shr shift and 255) / 255.0
            return if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
        }
        val r = ch(16); val g = ch(8); val b = ch(0)
        val l = cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b)
        val m = cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b)
        val s = cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b)
        return (.2104542553 * l + .7936177850 * m - .0040720468 * s).toFloat()
    }

    /** 每格的深浅，拉满到 0..1；空格子不算 */
    fun tones(cells: IntArray): FloatArray {
        val v = FloatArray(cells.size) { lightness(cells[it]) }
        val on = v.indices.filter { cells[it] != 0 }
        val low = on.minOf { v[it] }; val range = (on.maxOf { v[it] } - low).coerceAtLeast(1e-6f)
        return FloatArray(v.size) { if (cells[it] == 0) 0f else (v[it] - low) / range }
    }

    /** 进度 [t]（0..1）时的画面，每边 [size]×4 个点；[ink] / [paper] 是黑白阶段的两种颜色（不透明）；空格子透明 */
    fun frame(cells: IntArray, tones: FloatArray, ink: Int, paper: Int, t: Float, size: Int = SIZE): IntArray {
        val dots = size * DOTS_PER_CELL
        val paperLight = lightness(paper) > lightness(ink)
        val light = if (paperLight) paper else ink; val dark = if (paperLight) ink else paper
        var stage = 0; var local = t.coerceIn(0f, 1f)
        while (stage < stageLength.lastIndex && local > stageLength[stage]) { local -= stageLength[stage]; stage++ }
        local = min(1f, local / stageLength[stage])
        val levels = stageLevels[stage]
        // 一开始所有点都停在底色那一侧，扫完正好是真实的深浅
        val bias = if (stage == 0) (if (paperLight) 1f else -1f) * (1f - easeOut(local)) else 0f
        val color = if (levels == 0) easeOut(local) else 0f
        return IntArray(dots * dots) { i ->
            val x = i % dots; val y = i / dots
            val cell = y / 4 * size + x / 4
            if (cells[cell] == 0) return@IntArray 0
            val tone = tones[cell]
            val q = if (levels == 0) tone else {
                val n = kotlin.math.floor(tone * (levels - 1) + (bayer[y % 4 * 4 + x % 4] + .5f) / 16f + bias) / (levels - 1)
                n.coerceIn(0f, 1f)
            }
            var out = 0xFF
            for (shift in intArrayOf(16, 8, 0)) {
                val d = dark shr shift and 255; val l = light shr shift and 255
                val mono = d + (l - d) * q
                out = (out shl 8) or (mono + ((cells[cell] shr shift and 255) - mono) * color).roundToInt().coerceIn(0, 255)
            }
            out
        }
    }
}
