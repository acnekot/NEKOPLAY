package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test

/** 临时：帧耗时对比 + 截图 */
class LyricBlurProbe {
    private val words = listOf("街灯一盏一盏亮起来", "雨停在你走过的转角", "我把伞留在了门口", "等风把云吹散", "就能看见你说的那片海", "海风吹过旧码头",
        "船笛声慢慢走远", "你说夏天还会回来", "我在原地数着浪花", "一遍一遍", "直到天色变蓝", "街灯一盏一盏熄灭")

    @Test fun bench() {
        val out = System.getenv("BENCH_OUT") ?: return
        TestEnv.init()
        val lines = (0 until 400).map { LyricLine(it * 2000L, words[it % 12], if (it % 3 == 1) "translation line $it" else null) }
        class C(val n: String, val style: Int, val wide: Boolean, val soft: Boolean, val w: Int, val h: Int, val d: Float, val size: Int, val gap: Int)
        val cs = listOf(
            C("phone-classic", 0, false, false, 1080, 2000, 2.75f, 24, 26), C("phone-amll", 3, false, false, 1080, 2000, 2.75f, 24, 30),
            C("wide-classic-gpuPath", 0, true, false, 1300, 2000, 1.5f, 16, 12), C("wide-amll-gpuPath", 3, true, false, 1300, 2000, 1.5f, 16, 12),
            C("wide-classic-soft", 0, true, true, 1300, 2000, 1.5f, 16, 12), C("wide-amll-soft", 3, true, true, 1300, 2000, 1.5f, 16, 12),
            C("norm-classic-soft", 0, true, true, 1000, 1200, 1.5f, 24, 26), C("norm-amll-soft", 3, true, true, 1000, 1200, 1.5f, 24, 30),
        )
        val sb = StringBuilder()
        val pick = System.getenv("CASE")
        for (round in 0..1) for (c in cs) {
            if (c.n != pick) continue
            LyricPref.style = c.style; LyricPref.anchor = 1; LyricPref.align = 0; LyricPref.accentBar = true; LyricPref.size = c.size; LyricPref.gap = c.gap
            LyricPref.staggerMs = 35; LyricPref.scrollMs = 520; LyricPref.activeScale = 1.06f
            UiPref.lyricBlur = true; UiPref.karaoke = false; UiPref.lowMem = false; Screen.wide = c.wide
            val cur = mutableIntStateOf(30)
            val s = ImageComposeScene(c.w, c.h, Density(c.d)) {
                CompositionLocalProvider(LocalPal provides Dark, LocalSoftwareRendering provides c.soft) {
                    Box(Modifier.fillMaxSize().background(Dark.page)) {
                        if (c.style == 3) AmllLyricsFlow(lines, cur.intValue, true, 0L) else LyricsFlow(lines, cur.intValue, true, 0L, null, 0)
                    }
                }
            }
            val move = ArrayList<Double>(); val rest = ArrayList<Double>()
            try {
                var t = 0L
                fun f(): Double { t += 16_666_667L; val a = System.nanoTime(); s.render(t).close(); return (System.nanoTime() - a) / 1e6 }
                repeat(15) { f() }
                repeat(4) { k ->
                    cur.intValue = 31 + k
                    repeat(55) { val ms = f(); if (k >= 1) { if (it < 25) move += ms else if (it >= 50) rest += ms } }
                }
            } finally { s.close() }
            fun List<Double>.q(p: Double) = sorted()[(size * p).toInt().coerceAtMost(size - 1)]
            sb.append("BENCH %-22s move med %.2f p95 %.2f | rest med %.2f\n".format(c.n, move.q(.5), move.q(.95), rest.q(.5)))
        }
        File(out).writeText(sb.toString())
    }
}
