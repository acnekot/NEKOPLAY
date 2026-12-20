package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * 歌词换行滚动：逐帧跟踪「新的当前句」和它下面第三句在屏幕上的位置。
 * 设了 SHOT_DIR 时把轨迹（CSV）和换句后几帧的拼图存下来，做改动前后对比用。
 */
class LyricScrollMotionTest {
    private val frameNs = 16_666_667L
    private val w = 540; private val h = 720; private val dens = 1.5f

    private class Run(val style: Int, val frames: List<PixelMap>, val ys: List<Pair<Float, Float>>)

    private fun setStyle(style: Int) {
        LyricPref.style = style; LyricPref.anchor = 1; LyricPref.accentBar = false
        when (style) {
            1 -> { LyricPref.align = 0; LyricPref.gap = 28; LyricPref.scrollMs = 580; LyricPref.staggerMs = 0; LyricPref.activeScale = 1.06f }
            3 -> { LyricPref.align = 0; LyricPref.gap = 30; LyricPref.scrollMs = 540; LyricPref.staggerMs = 50; LyricPref.activeScale = 1.04f }
            else -> { LyricPref.align = 0; LyricPref.gap = 26; LyricPref.scrollMs = 520; LyricPref.staggerMs = 35; LyricPref.activeScale = 1.08f }
        }
    }

    /** 每句是不同个数的 M，宽度不同，按宽度认出是哪一句 */
    private val lines = (0 until 30).map { LyricLine(it * 4000L, "M".repeat(1 + (it % 6) * 2), null) }

    /** 从第 4 句换到第 5 句（[fastNext] 时 100ms 后再换到第 6 句，模拟快歌连着换句），录 [count] 帧 */
    private fun record(style: Int, pal: Pal, fastNext: Boolean, count: Int, keepFrames: Set<Int>, realTime: Boolean = true): Run {
        setStyle(style)
        val cur = mutableIntStateOf(4)
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides pal) {
                Box(Modifier.fillMaxSize().background(pal.page)) {
                    if (style == 3) AmllLyricsFlow(lines, cur.intValue, false, 0L) else LyricsFlow(lines, cur.intValue, false, 0L, null, 0)
                }
            }
        }
        try {
            var t = 0L
            repeat(40) { scene.render(t); t += frameNs; if (realTime) Thread.sleep(4) }
            val first = scene.render(t).toComposeImageBitmap().toPixelMap()
            val bg = pal.page
            fun ink(p: PixelMap, x: Int, y: Int): Boolean { val c = p[x, y]; return abs(c.red - bg.red) + abs(c.green - bg.green) + abs(c.blue - bg.blue) > .12f }
            /** 每一块连续有字的行：上沿、下沿、最右边的字 */
            fun blocks(p: PixelMap): List<Triple<Int, Int, Int>> {
                val out = ArrayList<Triple<Int, Int, Int>>(); var top = -1; var right = 0
                for (y in 0 until h) {
                    var r = -1
                    for (x in w - 1 downTo 0) if (ink(p, x, y)) { r = x; break }
                    if (r >= 0) { if (top < 0) top = y; right = maxOf(right, r) }
                    else if (top >= 0) { out += Triple(top, y - 1, right); top = -1; right = 0 }
                }
                if (top >= 0) out += Triple(top, h - 1, right)
                return out
            }
            val b0 = blocks(first)
            val maxR = b0.maxOf { it.third }
            val k = b0.indexOfFirst { it.third >= maxR - 6 }
            var a = (b0[k].first + b0[k].second) / 2f
            var b = b0.getOrNull(k + 3)?.let { (it.first + it.second) / 2f } ?: Float.NaN
            val ys = ArrayList<Pair<Float, Float>>(); val frames = ArrayList<PixelMap>()
            // 先只渲染、按真实时间 16.7ms 一帧走（旧代码的错开等待用的是真实时间），录完再逐帧找位置
            val shots = ArrayList<org.jetbrains.skia.Image>()
            cur.intValue = 5
            val t0 = System.nanoTime()
            for (f in 0 until count) {
                if (fastNext && f == 6) cur.intValue = 6
                t += frameNs
                if (realTime) { val wake = t0 + (f + 1) * frameNs; while (System.nanoTime() < wake) Thread.sleep(1) }
                shots += scene.render(t)
            }
            for ((f, shot) in shots.withIndex()) {
                val pm = shot.toComposeImageBitmap().toPixelMap()
                val bs = blocks(pm)
                fun near(y: Float) = if (y.isNaN() || bs.isEmpty()) Float.NaN else bs.minBy { abs((it.first + it.second) / 2f - y) }.let { (it.first + it.second) / 2f }
                a = near(a); b = near(b)
                ys += a / dens to b / dens
                if (f in keepFrames) frames += pm
            }
            return Run(style, frames, ys)
        } finally { scene.close() }
    }

    /** 换句后下一帧就开始往上挪；快歌连着换句时当前句一路往上走，中途不停帧、不往回退（三种样式都看） */
    @kotlin.test.Test fun scrollStartsAtOnceAndNeverStalls() {
        TestEnv.init()
        val keep = listOf(LyricPref.style, LyricPref.anchor, LyricPref.align, LyricPref.gap, LyricPref.scrollMs, LyricPref.staggerMs)
        val keepScale = LyricPref.activeScale; val keepBar = LyricPref.accentBar
        try {
            for (style in listOf(0, 1, 3)) {
                val one = record(style, Dark, false, 40, emptySet(), realTime = false).ys.map { it.first }
                val y0 = one.first()
                assertTrue(one[1] < y0 - .3f, "样式 $style：换句后第二帧当前句还没动（${one.take(4)}）")
                assertTrue(abs(one.last() - one[one.size - 2]) < .5f, "样式 $style：40 帧后还没停稳（${one.takeLast(3)}）")
                val fast = record(style, Dark, true, 50, emptySet(), realTime = false).ys.map { it.first }
                val end = fast.last(); val total = fast.first() - end
                for (f in 1 until fast.size) {
                    if (fast[f - 1] - end < total * .1f) break
                    assertTrue(fast[f] < fast[f - 1] - .2f, "样式 $style：连着换句时第 $f 帧停住或往回退了（${fast.subList((f - 3).coerceAtLeast(0), (f + 2).coerceAtMost(fast.size))}）")
                }
            }
        } finally {
            LyricPref.style = keep[0]; LyricPref.anchor = keep[1]; LyricPref.align = keep[2]; LyricPref.gap = keep[3]
            LyricPref.scrollMs = keep[4]; LyricPref.staggerMs = keep[5]; LyricPref.activeScale = keepScale; LyricPref.accentBar = keepBar
        }
    }

    @kotlin.test.Test fun motionShots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        val keep = listOf(LyricPref.style, LyricPref.anchor, LyricPref.align, LyricPref.gap, LyricPref.scrollMs, LyricPref.staggerMs)
        val keepScale = LyricPref.activeScale; val keepBar = LyricPref.accentBar
        try {
            val csv = StringBuilder("style,scenario,frame,ms,cur_dp,below_dp\n")
            for (style in listOf(0, 1, 3)) for (fast in listOf(false, true)) {
                val r = record(style, Dark, fast, 60, emptySet())
                r.ys.forEachIndexed { i, (a, b) -> csv.append("$style,${if (fast) "fast" else "single"},$i,${"%.1f".format((i + 1) * 16.667)},${"%.2f".format(a)},${"%.2f".format(b)}\n") }
            }
            File(out, "trajectory.csv").writeText(csv.toString())
            // 换句后第 0、3、6、9、12、18、27 帧（约 17 / 67 / 117 / 167 / 217 / 317 / 467ms）拼成一条
            val picks = listOf(0, 3, 6, 9, 12, 18, 27)
            for (style in listOf(0, 1, 3)) for ((name, pal) in listOf("dark" to Dark, "light" to Light)) {
                val r = record(style, pal, false, 30, picks.toSet())
                val sw = w / 2; val sh = h / 2
                val strip = BufferedImage(sw * picks.size + 6 * (picks.size - 1), sh, BufferedImage.TYPE_INT_RGB)
                val g = strip.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.color = java.awt.Color(0x80, 0x80, 0x80); g.fillRect(0, 0, strip.width, strip.height)
                r.frames.forEachIndexed { i, pm ->
                    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                    for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, pm[x, y].let { c -> (255 shl 24) or ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt() })
                    g.drawImage(img, i * (sw + 6), 0, sw, sh, null)
                }
                g.dispose()
                ImageIO.write(strip, "png", File(out, "frames-style$style-$name.png"))
            }
        } finally {
            LyricPref.style = keep[0]; LyricPref.anchor = keep[1]; LyricPref.align = keep[2]; LyricPref.gap = keep[3]
            LyricPref.scrollMs = keep[4]; LyricPref.staggerMs = keep[5]; LyricPref.activeScale = keepScale; LyricPref.accentBar = keepBar
        }
    }
}
