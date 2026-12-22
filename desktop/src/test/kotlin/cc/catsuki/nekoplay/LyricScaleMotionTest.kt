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
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 换句时当前句放大、上一句缩小，以及滚出顶部的那句：逐帧量字宽（放大倍数）和歌词列上沿的亮度。
 * 设了 SHOT_DIR 时存逐帧数据（CSV）和换句前后的拼图，做改动前后对比用。
 */
class LyricScaleMotionTest {
    private val frameNs = 16_666_667L
    private val w = 540; private val h = 720; private val dens = 1.5f

    /** 一帧里两句的宽度和亮度，以及歌词列最上面一行像素的亮度 */
    class Sample(val wOld: Int, val aOld: Float, val wNew: Int, val aNew: Float, val edge: Float)

    class Case(val name: String, val style: Int, val anchor: Int = 1, val tr: Boolean = false, val fast: Boolean = false, val karaoke: Boolean = false)

    private fun lines(tr: Boolean, words: Boolean) = (0 until 30).map { i ->
        val text = "M".repeat(1 + (i % 6) * 2)
        LyricLine(
            i * 4000L, text, if (tr) "m".repeat(2 + (i % 4) * 3) else null,
            if (words) text.mapIndexed { k, ch -> Word(i * 4000L + k * 200L, 200L, ch.toString()) } else null,
        )
    }

    private fun setup(c: Case) {
        LyricPref.style = c.style; LyricPref.anchor = c.anchor; LyricPref.accentBar = false
        UiPref.karaoke = c.karaoke; UiPref.lyricBlur = false; Screen.wide = false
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

    private class Block(val top: Int, val bottom: Int, val left: Int, val right: Int, val ink: Float) {
        val mid get() = (top + bottom) / 2f
        val width get() = right - left
    }

    /** 从第 4 句换到第 5 句（[Case.fast] 时 100ms 后再换到第 6 句），返回换句前一帧 + 之后 [count] 帧 */
    private fun record(c: Case, count: Int = 45): Pair<List<Sample>, List<PixelMap>> {
        setup(c)
        val l = lines(c.tr, c.karaoke)
        val cur = mutableIntStateOf(4)
        val pal = Dark
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides pal) {
                Box(Modifier.fillMaxSize().background(pal.page)) {
                    if (c.style == 3) AmllLyricsFlow(l, cur.intValue, c.tr, 0L) else LyricsFlow(l, cur.intValue, c.tr, 0L, null, 0)
                }
            }
        }
        try {
            var t = 0L
            repeat(60) { scene.render(t); t += frameNs }
            val bg = pal.page
            fun diff(p: PixelMap, x: Int, y: Int): Float { val q = p[x, y]; return abs(q.red - bg.red) + abs(q.green - bg.green) + abs(q.blue - bg.blue) }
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
            fun edge(p: PixelMap) = (0 until w).maxOf { x -> diff(p, x, 0) }
            val shots = ArrayList<PixelMap>()
            shots += scene.render(t).toComposeImageBitmap().toPixelMap()
            cur.intValue = 5
            for (f in 0 until count) {
                if (c.fast && f == 6) cur.intValue = 6
                t += frameNs
                shots += scene.render(t).toComposeImageBitmap().toPixelMap()
            }
            // 第 5 句（11 个 M）最宽；它上面最近的一块大字是第 4 句（带译文时中间隔着第 4 句的译文）
            val b0 = blocks(shots[0])
            val k = b0.indices.maxBy { b0[it].width }
            val kOld = (k - 1 downTo 0).firstOrNull { b0[it].bottom - b0[it].top > (b0[k].bottom - b0[k].top) * .6f } ?: (k - 1)
            var yNew = b0[k].mid
            var yOld = b0.getOrNull(kOld)?.mid ?: Float.NaN
            val samples = shots.map { pm ->
                val bs = blocks(pm)
                fun near(y: Float) = bs.minByOrNull { abs(it.mid - y) }
                val bn = near(yNew); val bo = near(yOld)
                if (bn != null) yNew = bn.mid
                if (bo != null) yOld = bo.mid
                Sample(bo?.width ?: -1, bo?.ink ?: 0f, bn?.width ?: -1, bn?.ink ?: 0f, edge(pm))
            }
            return samples to shots
        } finally { scene.close() }
    }

    /** 新的当前句逐帧放大、上一句逐帧缩小：一路同向，没有哪一帧一下跳一大截（三种样式都看） */
    @Test fun activeScaleGrowsSmoothly() {
        TestEnv.init()
        keepPrefs {
            for (c in listOf(Case("flow", 0), Case("glide", 1), Case("amll", 3), Case("flow-top-tr", 0, anchor = 0, tr = true))) {
                val s = record(c).first
                val grow = s.map { it.wNew }
                val total = grow.last() - grow.first()
                assertTrue(total > 8, "${c.name}：新的当前句没放大（$grow）")
                for (f in 1 until grow.size) {
                    val step = grow[f] - grow[f - 1]
                    assertTrue(step >= -1, "${c.name}：第 $f 帧新句先缩回去了（${grow.subList(maxOf(0, f - 3), minOf(grow.size, f + 2))}）")
                    assertTrue(step <= total * .35f + 1, "${c.name}：第 $f 帧新句一下放大了 $step（总共 $total），像闪了一下")
                }
            }
        }
    }

    /** 顶部停靠 / 第二行停靠：换句时滚出顶部的那句在上沿淡出，歌词列最上面一行像素始终几乎没有字；停稳的当前句不受影响 */
    @Test fun outgoingLineFadesAtTopEdge() {
        TestEnv.init()
        keepPrefs {
            for (c in listOf(Case("top", 0, anchor = 0, tr = true), Case("second", 0, anchor = 1, tr = true), Case("top-glide", 1, anchor = 0, tr = true))) {
                val s = record(c, 40).first
                val worst = s.maxOf { it.edge }
                assertTrue(worst < .2f, "${c.name}：滚出顶部的歌词在上沿被一刀切开，上沿亮度 $worst（${s.map { "%.2f".format(it.edge) }}）")
                assertTrue(s.first().aNew > 0f && s.last().aNew > 1.8f, "${c.name}：停稳的当前句变暗了（${"%.2f".format(s.last().aNew)}）")
            }
        }
    }

    /** 逐字歌词：刚换上的当前句还没唱的字慢慢暗下去，不会一换句整句先暗一大截再亮起来 */
    @Test fun karaokeLineDoesNotFlashDark() {
        TestEnv.init()
        keepPrefs {
            for (c in listOf(Case("karaoke", 0, karaoke = true), Case("karaoke-glide", 1, karaoke = true))) {
                val a = record(c, 40).first.map { it.aNew }
                for (f in 1 until a.size) {
                    assertTrue(a[f] > a[f - 1] - a[0] * .2f, "${c.name}：第 $f 帧当前句一下暗了（${a.subList(maxOf(0, f - 2), minOf(a.size, f + 3)).map { "%.2f".format(it) }}）")
                }
            }
        }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        keepPrefs {
            val csv = StringBuilder("case,frame,w_old,a_old,w_new,a_new,edge\n")
            val cases = listOf(Case("flow", 0), Case("glide", 1), Case("amll", 3), Case("top-tr", 0, anchor = 0, tr = true), Case("second-tr", 0, anchor = 1, tr = true), Case("flow-fast", 0, fast = true), Case("karaoke", 0, karaoke = true))
            for (c in cases) {
                val (s, shots) = record(c, 30)
                s.forEachIndexed { i, x -> csv.append("${c.name},$i,${x.wOld},${"%.3f".format(x.aOld)},${x.wNew},${"%.3f".format(x.aNew)},${"%.3f".format(x.edge)}\n") }
                if (c.name == "top-tr" || c.name == "second-tr") {
                    // 换句前一帧和之后 1–9 帧，只截歌词列上面 200px
                    val picks = (0..9).toList()
                    val ch = 200; val gap = 4
                    val strip = BufferedImage(w * picks.size + gap * (picks.size - 1), ch, BufferedImage.TYPE_INT_RGB)
                    val g = strip.createGraphics(); g.color = java.awt.Color(0xFF, 0x40, 0x80); g.fillRect(0, 0, strip.width, ch); g.dispose()
                    picks.forEachIndexed { i, f ->
                        val pm = shots[f]
                        for (y in 0 until ch) for (x in 0 until w) {
                            val q = pm[x, y]
                            strip.setRGB(i * (w + gap) + x, y, ((q.red * 255).toInt() shl 16) or ((q.green * 255).toInt() shl 8) or (q.blue * 255).toInt())
                        }
                    }
                    ImageIO.write(strip, "png", File(out, "top-edge-${c.name}.png"))
                }
            }
            File(out, "scale-trace.csv").writeText(csv.toString())
        }
    }
}
