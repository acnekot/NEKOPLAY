package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 点一句歌词跳过去：按下、松手、当前句一下跳 3 句（远处的行开着模糊）。逐帧量第 4–8 句的字宽和字高：
 * 放大缩小是一帧一点点变的，哪一帧突然窄了 / 矮了一截就是被裁了。设了 SHOT_DIR 时存数据和拼图。
 */
class LyricTapClipTest {
    private val frameNs = 16_666_667L
    private val w = 540; private val h = 720; private val dens = 1.5f

    /** 第 i 句是 n 个带三层波浪符的 M（n = 8 / 6 / 4 / 2 轮流）：跳走的第 4 句最长，右边被切最明显 */
    private fun count(i: Int) = 8 - (i % 4) * 2
    private val lines = (0 until 30).map { LyricLine(it * 4000L, "M\u0303\u0303\u0303".repeat(count(it)), null) }

    private class Block(val top: Int, val bottom: Int, val left: Int, val right: Int, val ink: Float) {
        val mid get() = (top + bottom) / 2f
        val height get() = bottom - top + 1
        val width get() = right - left + 1
    }

    /** 每帧第 4–8 句的字宽、字高（贴着上下边或在顶部渐隐带里的记 -1） */
    class Run(val size: List<List<Pair<Int, Int>>>, val shots: List<PixelMap>)

    private fun record(style: Int, anchor: Int, tap: Boolean, blur: Boolean = true): Run {
        LyricPref.style = style; LyricPref.anchor = anchor; LyricPref.accentBar = false; LyricPref.align = 0
        UiPref.lyricBlur = blur; UiPref.karaoke = false; Screen.wide = false
        when (style) {
            3 -> { LyricPref.gap = 30; LyricPref.scrollMs = 540; LyricPref.staggerMs = 50; LyricPref.activeScale = 1.04f }
            else -> { LyricPref.gap = 26; LyricPref.scrollMs = 520; LyricPref.staggerMs = 35; LyricPref.activeScale = 1.08f }
        }
        val cur = mutableIntStateOf(4)
        val pal = Dark
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides pal) {
                Box(Modifier.fillMaxSize().background(pal.page)) {
                    if (style == 3) AmllLyricsFlow(lines, cur.intValue, false, 0L) else LyricsFlow(lines, cur.intValue, false, 0L, null, 0)
                }
            }
        }
        try {
            var t = 0L
            fun frame(): PixelMap { t += frameNs; return scene.render(t).toComposeImageBitmap().toPixelMap() }
            repeat(60) { frame() }
            val bg = pal.page
            fun ink(p: PixelMap, x: Int, y: Int): Float { val q = p[x, y]; return abs(q.red - bg.red) + abs(q.green - bg.green) + abs(q.blue - bg.blue) }
            // 一行字和它头上的符号之间可能隔几像素空白，隔得近的并成一块
            fun blocks(p: PixelMap): List<Block> {
                val out = ArrayList<Block>()
                var top = -1; var last = -1; var l0 = w; var r0 = -1; var mx = 0f
                for (y in 0 until h) {
                    var l1 = -1; var r1 = -1; var rowInk = 0f
                    for (x in 0 until w) { val d = ink(p, x, y); if (d > .12f) { if (l1 < 0) l1 = x; r1 = x }; if (d > rowInk) rowInk = d }
                    if (r1 >= 0) {
                        if (top >= 0 && y - last > 8) { out += Block(top, last, l0, r0, mx); top = -1; l0 = w; r0 = -1; mx = 0f }
                        if (top < 0) top = y
                        last = y; l0 = minOf(l0, l1); r0 = maxOf(r0, r1); mx = maxOf(mx, rowInk)
                    }
                }
                if (top >= 0) out += Block(top, last, l0, r0, mx)
                return out
            }
            val pre = frame()
            val b0 = blocks(pre)
            val kCur = b0.indices.maxBy { b0[it].ink }
            val ids = (4..8).toList()
            val ys = ids.map { b0.getOrNull(kCur + it - 4)?.mid ?: Float.NaN }.toMutableList()
            val shots = ArrayList<PixelMap>()
            shots += pre
            if (tap) {
                val target = b0[kCur + 3]
                val at = Offset(target.left + 12f, target.mid)
                scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = t / 1_000_000, type = PointerType.Touch)
                repeat(4) { shots += frame() }
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = t / 1_000_000, type = PointerType.Touch)
            }
            cur.intValue = 7
            repeat(40) { shots += frame() }
            val edge = (12 * dens).toInt()
            val size = shots.map { pm ->
                val bs = blocks(pm)
                ids.indices.map { k ->
                    val y = ys[k]
                    val b = if (y.isNaN()) null else bs.minByOrNull { abs(it.mid - y) }?.takeIf { abs(it.mid - y) < 30f }
                    if (b == null) -1 to -1 else {
                        ys[k] = b.mid
                        if (b.top <= edge || b.bottom >= h - 3) -1 to -1 else b.width to b.height
                    }
                }
            }
            return Run(size, shots)
        } finally { scene.close() }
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

    /** 点一句跳过去：按下、松手、换句的每一帧里，每一行的字宽字高都是一点点变的，没有哪一帧突然被切掉一截 */
    @Test fun tappedJumpKeepsEveryRowWhole() {
        TestEnv.init()
        keepPrefs {
            for ((style, anchor) in listOf(0 to 1, 0 to 0, 3 to 1)) {
                val r = record(style, anchor, tap = true)
                for (f in 1 until r.size.size) for (k in 0 until 5) {
                    val (w0, h0) = r.size[f - 1][k]; val (w1, h1) = r.size[f][k]
                    if (w0 < 0 || w1 < 0) continue
                    // 去掉模糊时字边的虚影会收回几像素，比这个多才算被切
                    assertTrue(w0 - w1 <= maxOf(w0 * .04f, 10f), "样式 $style 停靠 $anchor：第 $f 帧第 ${k + 4} 句一下窄了一截（$w0 → $w1），右边被切掉了")
                    assertTrue(h0 - h1 <= maxOf(h0 * .06f, 10f), "样式 $style 停靠 $anchor：第 $f 帧第 ${k + 4} 句一下矮了一截（$h0 → $h1），上下被切掉了")
                }
            }
        }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        keepPrefs {
            val csv = StringBuilder("style,anchor,frame,l4,l5,l6,l7,l8 (宽x高)\n")
            for ((style, anchor, blur) in listOf(Triple(0, 1, true), Triple(0, 1, false), Triple(0, 0, true), Triple(3, 1, true))) {
                val r = record(style, anchor, tap = true, blur = blur)
                csv.append("# blur=$blur\n")
                r.size.forEachIndexed { f, row -> csv.append("$style,$anchor,$f,${row.joinToString(",") { (a, b) -> if (a < 0) "" else "${a}x$b" }}\n") }
                if (style == 0 && anchor == 1) {
                    val tag = if (blur) "" else "-noblur"
                    // 按下前一帧、按住、松手后几帧，只截上面 420px
                    val picks = listOf(0, 3, 5, 7, 9, 12, 18)
                    val ch = 420; val gap = 4
                    val strip = BufferedImage(w * picks.size + gap * (picks.size - 1), ch, BufferedImage.TYPE_INT_RGB)
                    val g = strip.createGraphics(); g.color = java.awt.Color(0xFF, 0x40, 0x80); g.fillRect(0, 0, strip.width, ch); g.dispose()
                    picks.forEachIndexed { i, f ->
                        val pm = r.shots[f]
                        for (y in 0 until ch) for (x in 0 until w) {
                            val q = pm[x, y]
                            strip.setRGB(i * (w + gap) + x, y, ((q.red * 255).toInt() shl 16) or ((q.green * 255).toInt() shl 8) or (q.blue * 255).toInt())
                        }
                    }
                    ImageIO.write(strip, "png", File(out, "tap-jump$tag.png"))
                }
            }
            File(out, "tap-clip.csv").writeText(csv.toString())
        }
    }
}
