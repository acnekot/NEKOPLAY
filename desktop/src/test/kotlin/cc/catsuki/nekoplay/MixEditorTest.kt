package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.mix.MixAnalysis
import cc.catsuki.nekoplay.mix.MixDsp
import cc.catsuki.nekoplay.mix.MixLines
import cc.catsuki.nekoplay.mix.MixPair
import cc.catsuki.nekoplay.mix.MixPlanner
import cc.catsuki.nekoplay.mix.MixPreset
import cc.catsuki.nekoplay.mix.MixStyle
import cc.catsuki.nekoplay.ui.screens.MixEditorPage
import cc.catsuki.nekoplay.ui.screens.MixWave
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** 过渡编辑页：两首合成的歌分析完后能画出波形和过渡块；设了 SHOT_DIR 时存图 */
class MixEditorTest {
    private val sr = MixDsp.SR

    /** 底鼓每拍 + 和弦，前后各几秒渐强 / 渐弱，像真歌的开头结尾 */
    private fun song(bpm: Double, seconds: Int, chord: List<Int>): FloatArray {
        val n = sr * seconds
        val out = FloatArray(n)
        val beat = 60.0 / bpm
        var k = 0
        while (true) {
            val s0 = (k * beat * sr).toInt(); if (s0 >= n) break
            for (i in 0 until (0.25 * sr).toInt()) {
                val s = s0 + i; if (s >= n) break
                val t = i.toDouble() / sr
                out[s] += ((if (k % 4 == 0) 1.0 else 0.6) * sin(2 * PI * (50 + 90 * exp(-t * 30)) * t) * exp(-t * 12)).toFloat()
            }
            k++
        }
        for (s in 0 until n) {
            val t = s.toDouble() / sr
            var v = 0.0
            for (m in chord) { val f = 440.0 * 2.0.pow((m - 69) / 12.0); v += sin(2 * PI * f * t) + 0.3 * sin(6 * PI * f * t) }
            val env = min(1.0, min(t / 4, (seconds - t) / 6))
            out[s] = (out[s] * env + 0.08 * v * env).toFloat()
        }
        return out
    }

    @Test fun renders() {
        TestEnv.init()
        MixPlanner.load()
        val t1 = Track("mix-ed-1", "Midnight Drive", "Neon Cats", "", 60_000, null)
        val t2 = Track("mix-ed-2", "Sunrise Loop", "Paw Collective", "", 60_000, null)
        val a1 = MixDsp.analyze(song(124.0, 60, listOf(60, 64, 67)))
        val a2 = MixDsp.analyze(song(126.0, 60, listOf(57, 60, 64)))
        MixAnalysis.remember(t1.id, a1); MixAnalysis.remember(t2.id, a2)
        assertTrue(a1.bpm in 122f..126f && a2.bpm in 124f..128f, "bpm ${a1.bpm} / ${a2.bpm}")
        val keep = Engine.state.value
        Engine.state.value = PlayState(queue = listOf(t1, t2), index = 0, playing = false)
        val nav = Nav()
        val scene = ImageComposeScene(412 * 2, 1280 * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Dark.page)) { MixEditorPage(Page.Mix(0)) }
            }
        }
        try {
            var img = scene.render(0)
            repeat(20) { img = scene.render((it + 1) * 50_000_000L) }
            System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("mix-editor.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally { scene.close(); Engine.state.value = keep; MixPlanner.draft = null }
    }

    /** 手动拉过音量和低音曲线的过渡：编辑页显示「手动拉过的曲线」，波形上画出可拖的点；设了 SHOT_DIR 时存图 */
    @Test fun rendersCurves() {
        TestEnv.init()
        MixPlanner.load()
        val t1 = Track("mix-cv-1", "Midnight Drive", "Neon Cats", "", 60_000, null)
        val t2 = Track("mix-cv-2", "Sunrise Loop", "Paw Collective", "", 60_000, null)
        val a1 = MixDsp.analyze(song(124.0, 60, listOf(60, 64, 67)))
        val a2 = MixDsp.analyze(song(126.0, 60, listOf(57, 60, 64)))
        MixAnalysis.remember(t1.id, a1); MixAnalysis.remember(t2.id, a2)
        var st = MixStyle.of(MixPreset.RISE, 16)
        val mid = MixLines.line(st, MixLines.OUT_VOL).pts.size / 2
        st = MixLines.move(st, MixLines.OUT_VOL, mid, 0.6f, 0.9f)
        st = MixLines.move(st, MixLines.IN_BASS, 0, 0f, 0.5f)
        val pair = MixPair(st)
        MixPlanner.savePair(t1.id, t2.id, pair)
        val plan = MixPlanner.compute(a1, a2, t1.durationMs, pair, MixPlanner.style)
        val keep = Engine.state.value
        Engine.state.value = PlayState(queue = listOf(t1, t2), index = 0, playing = false)
        val nav = Nav()
        val scene = ImageComposeScene(412 * 2, 1700 * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Column(Modifier.fillMaxSize().background(Dark.page)) {
                    MixWave(a1, a2, plan, { null }, card = Dark.l1, grid = Dark.l1, modifier = Modifier.fillMaxWidth().height(320.dp),
                        edit = MixLines.VOL + MixLines.BASS, onDrag = { _, _ -> }, onDragEnd = {})
                    Box(Modifier.weight(1f)) { MixEditorPage(Page.Mix(0)) }
                }
            }
        }
        try {
            var img = scene.render(0)
            repeat(20) { img = scene.render((it + 1) * 50_000_000L) }
            System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("mix-curves.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally { scene.close(); Engine.state.value = keep; MixPlanner.draft = null; MixPlanner.savePair(t1.id, t2.id, null) }
    }

    /** MIX 首页：三首歌两段过渡，第一段单独设置过；设了 SHOT_DIR 时存图 */
    @Test fun rendersSet() {
        TestEnv.init()
        MixPlanner.load()
        val ts = listOf(Track("mix-set-1", "Midnight Drive", "Neon Cats", "", 60_000, null),
            Track("mix-set-2", "Sunrise Loop", "Paw Collective", "", 60_000, null),
            Track("mix-set-3", "Afterglow", "Whisker Unit", "", 60_000, null))
        MixAnalysis.remember(ts[0].id, MixDsp.analyze(song(124.0, 60, listOf(60, 64, 67))))
        MixAnalysis.remember(ts[1].id, MixDsp.analyze(song(126.0, 60, listOf(57, 60, 64))))
        MixAnalysis.remember(ts[2].id, MixDsp.analyze(song(140.0, 60, listOf(62, 66, 69))))
        MixPlanner.savePair(ts[0].id, ts[1].id, cc.catsuki.nekoplay.mix.MixPair(cc.catsuki.nekoplay.mix.MixStyle.of(cc.catsuki.nekoplay.mix.MixPreset.SWAP, 16)))
        val keep = Engine.state.value
        Engine.state.value = PlayState(queue = ts, index = 0, playing = false)
        val nav = Nav()
        val scene = ImageComposeScene(412 * 2, 1100 * 2, Density(2f)) {
            CompositionLocalProvider(LocalPal provides Dark, LocalNav provides nav) {
                Box(Modifier.fillMaxSize().background(Dark.page)) { cc.catsuki.nekoplay.ui.screens.MixSetPage() }
            }
        }
        try {
            var img = scene.render(0)
            repeat(20) { img = scene.render((it + 1) * 50_000_000L) }
            System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("mix-set.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally { scene.close(); Engine.state.value = keep; MixPlanner.savePair(ts[0].id, ts[1].id, null) }
    }
}
