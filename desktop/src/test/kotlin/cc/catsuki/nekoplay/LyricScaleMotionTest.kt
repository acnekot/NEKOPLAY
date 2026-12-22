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
import java.io.File
import kotlin.math.abs

/**
 * 换句时当前句放大、上一句缩小：逐帧量两句的字宽（放大倍数）和亮度。
 * 设了 SHOT_DIR 时把每种情况的逐帧数据存成 CSV。
 */
class LyricScaleMotionTest {
    private val frameNs = 16_666_667L
    private val w = 540; private val h = 720; private val dens = 1.5f

    /** 一帧里两句的宽度和亮度 */
    class Sample(val wOld: Int, val aOld: Float, val wNew: Int, val aNew: Float)

    class Case(val name: String, val style: Int, val karaoke: Boolean, val blur: Boolean, val bar: Boolean, val wide: Boolean = false, val fast: Boolean = false)

    private fun lines(words: Boolean) = (0 until 30).map { i ->
        val text = "M".repeat(1 + (i % 6) * 2)
        LyricLine(i * 4000L, text, null, if (words) text.mapIndexed { k, ch -> Word(i * 4000L + k * 200L, 200L, ch.toString()) } else null)
    }

    private fun setup(c: Case) {
        LyricPref.style = c.style; LyricPref.anchor = 1; LyricPref.accentBar = c.bar
        UiPref.karaoke = c.karaoke; UiPref.lyricBlur = c.blur; Screen.wide = c.wide
        when (c.style) {
            1 -> { LyricPref.align = 0; LyricPref.gap = 28; LyricPref.scrollMs = 580; LyricPref.staggerMs = 0; LyricPref.activeScale = 1.06f }
            3 -> { LyricPref.align = 0; LyricPref.gap = 30; LyricPref.scrollMs = 540; LyricPref.staggerMs = 50; LyricPref.activeScale = 1.04f }
            else -> { LyricPref.align = 0; LyricPref.gap = 26; LyricPref.scrollMs = 520; LyricPref.staggerMs = 35; LyricPref.activeScale = 1.08f }
        }
    }

    private inline fun <T> keepPrefs(block: () -> T): T {
        val keep = listOf(LyricPref.style, LyricPref.anchor, LyricPref.align, LyricPref.gap, LyricPref.scrollMs, LyricPref.staggerMs)
        val keepScale = LyricPref.activeScale; val keepBar = LyricPref.accentBar
        val keepK = UiPref.karaoke; val keepB = UiPref.lyricBlur; val keepWide = Screen.wide
        try { return block() } finally {
            LyricPref.style = keep[0]; LyricPref.anchor = keep[1]; LyricPref.align = keep[2]; LyricPref.gap = keep[3]
            LyricPref.scrollMs = keep[4]; LyricPref.staggerMs = keep[5]; LyricPref.activeScale = keepScale; LyricPref.accentBar = keepBar
            UiPref.karaoke = keepK; UiPref.lyricBlur = keepB; Screen.wide = keepWide
        }
    }

    /** 从第 4 句换到第 5 句，录 [count] 帧；返回换句前一帧 + 之后每一帧 */
    fun record(c: Case, count: Int = 45): List<Sample> {
        setup(c)
        val l = lines(c.karaoke)
        val cur = mutableIntStateOf(4)
        val pal = Dark
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides pal) {
                Box(Modifier.fillMaxSize().background(pal.page)) {
                    if (c.style == 3) AmllLyricsFlow(l, cur.intValue, false, 0L) else LyricsFlow(l, cur.intValue, false, 0L, null, 0)
                }
            }
        }
        try {
            var t = 0L
            repeat(60) { scene.render(t); t += frameNs }
            val bg = pal.page
            fun diff(p: PixelMap, x: Int, y: Int): Float { val q = p[x, y]; return abs(q.red - bg.red) + abs(q.green - bg.green) + abs(q.blue - bg.blue) }

            /** 每块连续有字的行：上沿、下沿、最左、最右、最亮 */
            class Block(val top: Int, val bottom: Int, val left: Int, val right: Int, val ink: Float) { val mid get() = (top + bottom) / 2f; val width get() = right - left }
            fun blocks(p: PixelMap): List<Block> {
                val out = ArrayList<Block>(); var top = -1; var l0 = w; var r0 = -1; var ink = 0f
                for (y in 0 until h) {
                    var l1 = -1; var r1 = -1; var rowInk = 0f
                    for (x in 0 until w) { val d = diff(p, x, y); if (d > .12f) { if (l1 < 0) l1 = x; r1 = x }; if (d > rowInk) rowInk = d }
                    if (r1 >= 0) { if (top < 0) top = y; l0 = minOf(l0, l1); r0 = maxOf(r0, r1); ink = maxOf(ink, rowInk) }
                    else if (top >= 0) { out += Block(top, y - 1, l0, r0, ink); top = -1; l0 = w; r0 = -1; ink = 0f }
                }
                if (top >= 0) out += Block(top, h - 1, l0, r0, ink)
                return out
            }
            val shots = ArrayList<PixelMap>()
            shots += scene.render(t).toComposeImageBitmap().toPixelMap()
            cur.intValue = 5
            for (f in 0 until count) {
                if (c.fast && f == 6) cur.intValue = 6
                t += frameNs
                shots += scene.render(t).toComposeImageBitmap().toPixelMap()
            }
            // 第 5 句（11 个 M）最宽；它上面一块是第 4 句
            val b0 = blocks(shots[0])
            val k = b0.indices.maxBy { b0[it].width }
            var yNew = b0[k].mid
            var yOld = b0.getOrNull(k - 1)?.mid ?: Float.NaN
            return shots.map { pm ->
                val bs = blocks(pm)
                fun near(y: Float) = bs.minByOrNull { abs(it.mid - y) }
                val bn = near(yNew); val bo = near(yOld)
                if (bn != null) yNew = bn.mid
                if (bo != null) yOld = bo.mid
                Sample(bo?.width ?: -1, bo?.ink ?: 0f, bn?.width ?: -1, bn?.ink ?: 0f)
            }
        } finally { scene.close() }
    }

    private val cases = listOf(
        Case("flow", 0, karaoke = false, blur = false, bar = false),
        Case("flow-karaoke", 0, karaoke = true, blur = true, bar = false),
        Case("flow-bar", 0, karaoke = false, blur = true, bar = true),
        Case("flow-fast", 0, karaoke = false, blur = true, bar = false, fast = true),
        Case("glide", 1, karaoke = false, blur = true, bar = false),
        Case("glide-karaoke", 1, karaoke = true, blur = true, bar = false),
        Case("amll", 3, karaoke = false, blur = true, bar = false),
        Case("amll-karaoke", 3, karaoke = true, blur = true, bar = false),
        Case("wide", 0, karaoke = false, blur = true, bar = false, wide = true),
        Case("wide-karaoke", 0, karaoke = true, blur = true, bar = false, wide = true),
    )

    @kotlin.test.Test fun scaleTrace() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        keepPrefs {
            val csv = StringBuilder("case,frame,w_old,a_old,w_new,a_new\n")
            for (c in cases) {
                val r = runCatching { record(c) }.getOrElse { e -> csv.append("${c.name},error,${e::class.simpleName}: ${e.message}\n"); emptyList() }
                r.forEachIndexed { i, s -> csv.append("${c.name},$i,${s.wOld},${"%.3f".format(s.aOld)},${s.wNew},${"%.3f".format(s.aNew)}\n") }
            }
            File(out, "scale-trace.csv").writeText(csv.toString())
        }
    }
}
