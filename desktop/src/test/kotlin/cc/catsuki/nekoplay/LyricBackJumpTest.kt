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
 * 往回跳（拖进度条往回、点上面的句子）：新的当前句原来在歌词列上沿外面。
 * 它不能从上沿外面滑下来（那样上半截一路被边切着），要从落点下面滑上来，每一帧都整句露在落点或落点下面。
 * 设了 SHOT_DIR 时存拼图。
 */
class LyricBackJumpTest {
    private val frameNs = 16_666_667L
    private val w = 540; private val h = 900; private val dens = 1.5f
    private val lines = (0 until 30).map { LyricLine(it * 4000L, "M".repeat(3 + (it % 5) * 2), "m".repeat(4 + it % 3)) }

    private class Block(val top: Int, val bottom: Int, val ink: Float) { val mid get() = (top + bottom) / 2f }

    /** 从第 [from] 句跳到第 [to] 句，返回每帧当前句的上沿（从停稳那一帧往回认出来）和帧图 */
    private fun record(style: Int, anchor: Int, from: Int, to: Int): Pair<List<Int>, List<PixelMap>> {
        LyricPref.style = style; LyricPref.anchor = anchor; LyricPref.accentBar = false; LyricPref.align = 0
        UiPref.lyricBlur = true; UiPref.karaoke = false; Screen.wide = false
        if (style == 3) { LyricPref.gap = 30; LyricPref.scrollMs = 540; LyricPref.staggerMs = 50; LyricPref.activeScale = 1.04f } else { LyricPref.gap = 26; LyricPref.scrollMs = 520; LyricPref.staggerMs = 35; LyricPref.activeScale = 1.08f }
        val cur = mutableIntStateOf(from)
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides Dark) {
                Box(Modifier.fillMaxSize().background(Dark.page)) {
                    if (style == 3) AmllLyricsFlow(lines, cur.intValue, true, 0L) else LyricsFlow(lines, cur.intValue, true, 0L, null, 0)
                }
            }
        }
        try {
            var t = 0L
            repeat(60) { t += frameNs; scene.render(t) }
            cur.intValue = to
            val shots = (0 until 45).map { t += frameNs; scene.render(t).toComposeImageBitmap().toPixelMap() }
            val bg = Dark.page
            fun blocks(p: PixelMap): List<Block> {
                val out = ArrayList<Block>(); var top = -1; var ink = 0f
                for (y in 0 until h) {
                    var rowInk = 0f
                    for (x in 0 until w) { val q = p[x, y]; val d = abs(q.red - bg.red) + abs(q.green - bg.green) + abs(q.blue - bg.blue); if (d > rowInk) rowInk = d }
                    if (rowInk > .12f) { if (top < 0) top = y; ink = maxOf(ink, rowInk) } else if (top >= 0) { out += Block(top, y - 1, ink); top = -1; ink = 0f }
                }
                if (top >= 0) out += Block(top, h - 1, ink)
                return out
            }
            // 停稳后最亮的一块是当前句，往前一帧帧按位置认回去
            val last = blocks(shots.last())
            var y = last.maxBy { it.ink }.mid
            val tops = IntArray(shots.size) { Int.MIN_VALUE }
            for (f in shots.indices.reversed()) {
                val b = blocks(shots[f]).minByOrNull { abs(it.mid - y) }
                if (b == null || abs(b.mid - y) > 60f) break
                tops[f] = b.top; y = b.mid
            }
            return tops.toList() to shots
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

    private val cases = listOf(Triple(0, 0, 12 to 8), Triple(0, 0, 12 to 10), Triple(0, 1, 12 to 6), Triple(3, 0, 12 to 8))

    @Test fun backJumpNeverSlidesInFromAboveTheTop() {
        TestEnv.init()
        keepPrefs {
            for ((style, anchor, jump) in cases) {
                val (tops, _) = record(style, anchor, jump.first, jump.second)
                val final = tops.last()
                // 第 0 帧是跳转那一帧，从第 1 帧起，当前句都在落点或落点下面
                for (f in 1 until tops.size) {
                    if (tops[f] == Int.MIN_VALUE) continue
                    assertTrue(tops[f] >= final - 2, "样式 $style 停靠 $anchor 从 ${jump.first} 跳到 ${jump.second}：第 $f 帧当前句上沿在 ${tops[f]}，比落点 $final 高，是从上沿外面滑下来的（${tops.take(12)}）")
                }
            }
        }
    }

    @Test fun shots() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val out = File(dir).apply { mkdirs() }
        keepPrefs {
            val (_, shots) = record(0, 0, 12, 8)
            val picks = listOf(0, 1, 2, 3, 4, 6, 9, 14)
            val ch = 260; val gap = 4
            val strip = BufferedImage(w * picks.size + gap * (picks.size - 1), ch, BufferedImage.TYPE_INT_RGB)
            val g = strip.createGraphics(); g.color = java.awt.Color(0xFF, 0x40, 0x80); g.fillRect(0, 0, strip.width, ch); g.dispose()
            picks.forEachIndexed { i, f ->
                val pm = shots[f]
                for (y in 0 until ch) for (x in 0 until w) {
                    val q = pm[x, y]
                    strip.setRGB(i * (w + gap) + x, y, ((q.red * 255).toInt() shl 16) or ((q.green * 255).toInt() shl 8) or (q.blue * 255).toInt())
                }
            }
            ImageIO.write(strip, "png", File(out, "back-jump.png"))
        }
    }
}
