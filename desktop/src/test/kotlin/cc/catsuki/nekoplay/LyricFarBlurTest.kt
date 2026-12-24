package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 高窗口里远处的歌词要一路模糊到底边。以前只模糊当前句前后几行，更远的行反而是清楚的。
 * 逐帧按行量字边的锐度：清楚的字边一两个像素就从底色跳到字色，模糊的要过好几个像素。
 */
@OptIn(ExperimentalComposeUiApi::class)
class LyricFarBlurTest {
    private val frameNs = 16_666_667L
    private val w = 480; private val h = 1300; private val dens = 1.5f
    private val lines = (0 until 80).map { LyricLine(it * 4000L, "HMHMHM".take(3 + it % 4), null) }

    /** 一帧的亮度（0–255），一次读出来再比，逐像素取色太慢 */
    private class Frame(val lum: ByteArray, private val w: Int) { operator fun get(x: Int, y: Int) = lum[y * w + x].toInt() and 255 }

    private class Case(val name: String, val style: Int, val wide: Boolean, val soft: Boolean = false)

    private val cases = listOf(Case("大字流动", 0, false), Case("大字流动宽屏", 0, true), Case("逐字浮光", 3, false), Case("逐字浮光宽屏", 3, true),
        Case("大字流动软件渲染", 0, true, soft = true), Case("逐字浮光软件渲染", 3, true, soft = true))

    /** 从第 20 句停稳后按 [jumps] 换句，返回 [frames] 帧；[wheel] 时先滚一下滚轮进入手动浏览 */
    private fun record(c: Case, blur: Boolean, jumps: Map<Int, Int>, frames: Int, wheel: Boolean = false): List<Frame> {
        LyricPref.style = c.style; LyricPref.anchor = 1; LyricPref.align = 0; LyricPref.accentBar = false
        LyricPref.size = 22; LyricPref.gap = 20; LyricPref.staggerMs = 35; LyricPref.scrollMs = 520; LyricPref.activeScale = 1.04f
        UiPref.lyricBlur = blur; UiPref.karaoke = false; Screen.wide = c.wide
        val cur = mutableIntStateOf(20)
        val scene = ImageComposeScene(w, h, Density(dens)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalSoftwareRendering provides c.soft) {
                Box(Modifier.fillMaxSize().background(Dark.page)) {
                    if (c.style == 3) AmllLyricsFlow(lines, cur.intValue, false, 0L) else LyricsFlow(lines, cur.intValue, false, 0L, null, 0)
                }
            }
        }
        try {
            var t = 0L
            fun frame(): Frame {
                t += frameNs
                val px = scene.render(t).use { img -> Bitmap.makeFromImage(img).use { it.readPixels()!! } }
                return Frame(ByteArray(w * h) { i -> (0..2).maxOf { px[i * 4 + it].toInt() and 255 }.toByte() }, w)
            }
            repeat(60) { frame() }
            if (wheel) scene.sendPointerEvent(PointerEventType.Scroll, Offset(100f, 600f), scrollDelta = Offset(0f, 1f), timeMillis = t / 1_000_000, type = PointerType.Mouse)
            return List(frames) { f -> jumps[f]?.let { cur.intValue = it }; frame() }
        } finally { scene.close() }
    }

    /** 每行字的上下沿（在关掉模糊的那一帧里找），太暗的渐隐行不算 */
    private fun rows(p: Frame): List<IntRange> {
        val bg = p[w - 1, h / 2]
        val out = ArrayList<IntRange>(); var top = -1
        for (y in 0..h) {
            val on = y < h && (0 until w).any { p[it, y] - bg > 10 }
            if (on && top < 0) top = y
            if (!on && top >= 0) { if (y - top > 6) out += top until y; top = -1 }
        }
        return out
    }

    /** 左右相邻像素的最大亮度差；模糊图层贴着行框裁剪，最左边那一道边不算 */
    private fun edge(p: Frame, ys: IntRange): Int = ys.maxOf { y -> (50 until w).maxOf { x -> abs(p[x, y] - p[x - 1, y]) } }

    /** [from] 以下每一行的锐度：字边最大的一步亮度差占整行明暗差的比例 */
    private fun sharpness(p: Frame, from: Int): List<Float> = rows(p).filter { it.first >= from }.map { ys ->
        val bg = p[w - 1, h / 2]
        edge(p, ys).toFloat() / ys.maxOf { y -> (0 until w).maxOf { x -> p[x, y] - bg } }
    }

    private inline fun <T> keepPrefs(block: () -> T): T {
        val keep = listOf(LyricPref.style, LyricPref.anchor, LyricPref.align, LyricPref.gap, LyricPref.scrollMs, LyricPref.staggerMs, LyricPref.size, LyricPref.idleBackMs)
        val scale = LyricPref.activeScale; val bar = LyricPref.accentBar
        val kara = UiPref.karaoke; val blur = UiPref.lyricBlur; val wide = Screen.wide
        try { return block() } finally {
            LyricPref.style = keep[0]; LyricPref.anchor = keep[1]; LyricPref.align = keep[2]; LyricPref.gap = keep[3]
            LyricPref.scrollMs = keep[4]; LyricPref.staggerMs = keep[5]; LyricPref.size = keep[6]; LyricPref.idleBackMs = keep[7]
            LyricPref.activeScale = scale; LyricPref.accentBar = bar
            UiPref.karaoke = kara; UiPref.lyricBlur = blur; Screen.wide = wide
        }
    }

    /** 停稳时、连着换句时、往后跳一大段时，每一帧里下半屏露出来的每一行都是模糊的，没有哪行在边上才变糊 */
    @Test fun everyFarRowStaysBlurredDownToTheEdge() {
        TestEnv.init()
        keepPrefs {
            for (c in cases) {
                val jumps = mapOf(2 to 21, 20 to 22, 45 to 46)
                val on = record(c, true, jumps, 70)
                assertTrue(rows(on[0]).size >= 12, "${c.name}：高窗口应该看得见十几行，实际 ${rows(on[0]).size}")
                for (f in on.indices) {
                    val r = sharpness(on[f], h * 2 / 5)
                    assertTrue(r.size >= 5, "${c.name} 第 $f 帧下半屏只有 ${r.size} 行")
                    assertTrue(r.all { it < BLURRED }, "${c.name} 第 $f 帧有远处的行没模糊：$r")
                }
            }
        }
    }

    /** 软件渲染时滚动途中也复用模糊结果，看起来要和逐帧实时模糊一样，换句、跳转后不留旧字 */
    @Test fun softwareCacheLooksLikeLiveBlurWhileScrolling() {
        TestEnv.init()
        keepPrefs {
            val jumps = mapOf(2 to 21, 20 to 22, 45 to 46)
            // 宽屏大字流动的错开按真实时间等待，两遍对不齐；逐字浮光按帧计时，可以逐帧比
            val live = record(Case("实时", 3, true), true, jumps, 70); val cached = record(Case("复用", 3, true, soft = true), true, jumps, 70)
            for (f in live.indices) {
                val worst = (h * 2 / 5 until h).maxOf { y -> (0 until w).maxOf { x -> abs(live[f][x, y] - cached[f][x, y]) } }
                assertTrue(worst <= 16, "第 $f 帧和实时模糊差了 $worst / 255")
            }
        }
    }

    @Test fun browsingKeepsEveryRowSharp() {
        TestEnv.init()
        keepPrefs {
            LyricPref.idleBackMs = 60_000
            for (c in cases) {
                val r = sharpness(record(c, true, emptyMap(), 30, wheel = true).last(), h * 2 / 5)
                assertTrue(r.isNotEmpty() && r.all { it > BLURRED + .1f }, "${c.name}：手动浏览时各行都不模糊，实际 $r")
            }
        }
    }

    /** 模糊图层只建在视口和上下余量里；停稳时预排的行全在余量内，不会滚到边上才开 */
    @Test fun blurRangeFollowsTheViewport() {
        val rows = LyricRows(200, 50)
        assertEquals(rows.tops.indices, lyricBlurRows(rows, 0f, 0f, 0), "还没量好高度时不筛")
        val r = lyricBlurRows(rows, -5000f, 1000f, 0) // 第 100 行在顶上，视口里是 100..119
        assertTrue(r.first in 90..98 && r.last in 122..130, "实际 $r")
        val tall = lyricBlurRows(rows, -5000f, 1000f, 300) // 歌词列上方还有 300 看得见
        assertEquals(r.first - 6, tall.first); assertEquals(r.last, tall.last)
        assertEquals(0, lyricBlurRows(rows, 0f, 1000f, 0).first)
        assertEquals(199, lyricBlurRows(rows, -9900f, 1000f, 0).last)
    }

    private companion object {
        /** 锐度低于这个值算模糊 */
        const val BLURRED = .5f
    }
}
