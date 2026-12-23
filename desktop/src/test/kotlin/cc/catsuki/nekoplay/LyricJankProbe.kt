package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.math.abs

/** 临时：手机尺寸下换句前后每帧的渲染耗时和当前句位置（只在设了 SHOT_DIR 时跑） */
class LyricJankProbe {
    private val frameNs = 16_666_667L

    @kotlin.test.Test fun probe() {
        val dir = System.getenv("SHOT_DIR") ?: return
        TestEnv.init()
        val w = 1220; val h = 2000; val dens = 2.875f
        val csv = StringBuilder("case,frame,ms,y\n")
        val keep = listOf(LyricPref.style, LyricPref.anchor, LyricPref.gap, LyricPref.scrollMs, LyricPref.staggerMs)
        val keepScale = LyricPref.activeScale; val keepK = UiPref.karaoke; val keepB = UiPref.lyricBlur
        try {
            for ((name, style, karaoke) in listOf(Triple("flow", 0, false), Triple("flow-k", 0, true), Triple("amll", 3, false), Triple("amll-k", 3, true))) for (anchor in listOf(0, 1)) {
                LyricPref.style = style; LyricPref.anchor = anchor; UiPref.karaoke = karaoke; UiPref.lyricBlur = true; Screen.wide = false
                if (style == 3) { LyricPref.gap = 30; LyricPref.scrollMs = 540; LyricPref.staggerMs = 50; LyricPref.activeScale = 1.04f } else { LyricPref.gap = 26; LyricPref.scrollMs = 520; LyricPref.staggerMs = 35; LyricPref.activeScale = 1.08f }
                // 长短句混着来，有的折成两行，带译文
                val lines = (0 until 40).map { i ->
                    val text = if (i % 3 == 0) "M".repeat(30) else "M".repeat(4 + i % 7)
                    LyricLine(i * 4000L, text, "m".repeat(6 + i % 5), if (karaoke) text.mapIndexed { k, c -> Word(i * 4000L + k * 100L, 100L, c.toString()) } else null)
                }
                val cur = mutableIntStateOf(10)
                val scene = ImageComposeScene(w, h, Density(dens)) {
                    CompositionLocalProvider(LocalPal provides Dark) {
                        Box(Modifier.fillMaxSize().background(Dark.page)) {
                            if (style == 3) AmllLyricsFlow(lines, cur.intValue, true, 0L) else LyricsFlow(lines, cur.intValue, true, 0L, null, 0)
                        }
                    }
                }
                try {
                    var t = 0L
                    repeat(60) { scene.render(t); t += frameNs }
                    val bg = Dark.page
                    for (step in 11..14) {
                        cur.intValue = step
                        for (f in 0 until 30) {
                            t += frameNs
                            val t0 = System.nanoTime()
                            val img = scene.render(t)
                            val ms = (System.nanoTime() - t0) / 1e6
                            // 最亮那一块的上沿
                            val pm = img.toComposeImageBitmap().toPixelMap()
                            var best = -1; var bestInk = 0f
                            for (y in 0 until h step 2) {
                                var rowInk = 0f
                                for (x in 0 until w / 2 step 3) { val q = pm[x, y]; val d = abs(q.red - bg.red) + abs(q.green - bg.green) + abs(q.blue - bg.blue); if (d > rowInk) rowInk = d }
                                if (rowInk > bestInk + .05f) { bestInk = rowInk; best = y }
                            }
                            csv.append("$name-a$anchor,${(step - 11) * 30 + f},${"%.1f".format(ms)},$best\n")
                        }
                    }
                } finally { scene.close() }
            }
        } finally {
            LyricPref.style = keep[0]; LyricPref.anchor = keep[1]; LyricPref.gap = keep[2]; LyricPref.scrollMs = keep[3]; LyricPref.staggerMs = keep[4]
            LyricPref.activeScale = keepScale; UiPref.karaoke = keepK; UiPref.lyricBlur = keepB
        }
        File(dir).apply { mkdirs() }.resolve("jank.csv").writeText(csv.toString())
    }
}
