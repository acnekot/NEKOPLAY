package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONObject
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 频谱仪表 1.2：分段、刻度的计算；三种样式在浅色 / 深色 / 换了强调色的主题下都能画出来（设了 NEKO_SHOTS 时存图） */
class MeterSpectrumTest {
    @Test fun bandsCoverTheAudibleRange() {
        for (bpo in listOf(3, 6, 12)) {
            val b = spectrumBands(bpo)
            assertEquals(20f, b.first().first, 0.01f)
            assertEquals(20000f, b.last().second, 0.01f)
            assertTrue(b.zipWithNext().all { (x, y) -> x.second == y.first }, "相邻两根柱子首尾相接")
            assertEquals(30 * bpo / 3, b.size, "20Hz–20kHz 是 10 个倍频程")
        }
        assertEquals(3, spectrumBandsPerOctave("auto", 280f), "手机仪表带 30 根")
        assertEquals(6, spectrumBandsPerOctave("auto", 700f))
        assertEquals(12, spectrumBandsPerOctave("auto", 2000f))
        assertEquals(8, spectrumBandsPerOctave("8", 280f), "插件写死的优先")
        assertEquals(listOf("100", "1k", "10k"), spectrumAxisHz(200f).map { axisLabel(it) })
    }

    /** 像音乐的测试信号：底鼓 + 贝斯 + 三和弦（带泛音）+ 粉红噪声 + 镲片，左右略有差别 */
    private class MusicSig {
        private var n = 0L
        private val rnd = java.util.Random(7)
        private val pk = FloatArray(7)
        private var hp = 0f
        fun gen(buf: FloatArray, frames: Int, sr: Int) {
            for (i in 0 until frames) {
                val t = (n + i).toDouble() / sr
                val tb = t % 0.5; val th = (t + 0.125) % 0.25
                val kick = sin(2 * PI * 52 * tb + 7 * exp(-tb * 28)) * exp(-tb * 8) * 0.55
                val bass = sin(2 * PI * 82.4 * t) * 0.16
                var chord = 0.0
                for (f in doubleArrayOf(220.0, 277.18, 329.63, 440.0)) for (k in 1..7) chord += sin(2 * PI * f * k * t) * 0.05 / k
                val w = rnd.nextFloat() * 2 - 1
                pk[0] = .99886f * pk[0] + w * .0555179f; pk[1] = .99332f * pk[1] + w * .0750759f; pk[2] = .969f * pk[2] + w * .153852f
                pk[3] = .8665f * pk[3] + w * .3104856f; pk[4] = .55f * pk[4] + w * .5329522f; pk[5] = -.7616f * pk[5] - w * .016898f
                val pink = (pk[0] + pk[1] + pk[2] + pk[3] + pk[4] + pk[5] + pk[6] + w * .5362f) * 0.012f
                pk[6] = w * .115926f
                val hat = (w - hp) * exp(-th * 45).toFloat() * 0.09f; hp = w
                val m = kick + bass + chord + pink + hat
                buf[i * 2] = m.toFloat(); buf[i * 2 + 1] = (m * 0.92 + sin(2 * PI * 330.2 * t) * 0.02).toFloat()
            }
            n += frames
        }
    }

    private fun spec(id: String, type: String, title: String, opts: String = "{}", colors: String = "{}") = MeterSpec(id, type, title, JSONObject(opts), JSONObject(colors))

    @Test fun spectrumStylesRender() {
        TestEnv.init()
        val dir = System.getenv("NEKO_SHOTS")?.let { File(it).apply { mkdirs() } }
        val sig = MusicSig()
        MeterEngine.testSource = { b, f, sr -> sig.gen(b, f, sr) }
        // 外观主题换强调色时频谱跟着换：拿 Spotify 那套深色配色演示
        val spotify = Dark.copy(p = Color(0xFF1ED760), k = Color.White, s = Color(0xFFB3B3B3), page = Color(0xFF121212), sheet = Color(0xFF242424),
            l1 = Color(0x1FFFFFFF), l2 = Color(0x33FFFFFF))
        val themes = listOf("浅色" to Light, "深色" to Dark, "深色·绿色强调" to spotify)
        val styles = listOf("bars" to "A 柱状", "curve" to "B 曲线", "mirror" to "C 倒影")
        try {
            for ((style, styleName) in styles) for ((ti, th) in themes.withIndex()) {
                val (themeName, pal) = th
                val sp = spec("spec", "spectrum", "Spectrum", """{ "range": [-84, -6], "slope": 4.5, "release": 36, "hold": true, "style": "$style" }""")
                val specs = listOf(sp, spec("stereo", "stereometer", "Stereo"), spec("scope", "oscilloscope", "Scope", """{ "window": 18 }"""),
                    spec("lufs", "loudness", "Loudness", """{ "target": -14, "big": "S" }""")).associateBy { it.id }
                val preset = MeterPreset("_shot", "mix_$style", "Mix", listOf(BarItem.One("spec", 4f), BarItem.Stack(listOf("stereo", "scope"), 1.2f), BarItem.One("lufs", 1.6f)),
                    listOf("spec", "stereo", "scope"))
                val dens = 1.5f
                val s = ImageComposeScene((1240 * dens).toInt(), (470 * dens).toInt(), Density(dens)) {
                    CompositionLocalProvider(LocalPal provides pal) {
                        Column(Modifier.fillMaxSize().background(pal.page).padding(20.dp)) {
                            T("$styleName · $themeName", 15, pal.k, 700)
                            Spacer(Modifier.height(10.dp))
                            T(tr("电脑：桌面仪表条"), 11, pal.s, 600)
                            MeterBarView(preset, specs, Modifier.fillMaxWidth().height(140.dp))
                            Spacer(Modifier.height(14.dp))
                            Row {
                                Column(Modifier.width(400.dp)) {
                                    T(tr("手机：播放页仪表带"), 11, pal.s, 600)
                                    Spacer(Modifier.height(6.dp))
                                    MeterStrip(preset, specs, Modifier.fillMaxWidth())
                                }
                                Spacer(Modifier.width(24.dp))
                                Column(Modifier.width(400.dp)) {
                                    T(tr("手机：全屏仪表页"), 11, pal.s, 600)
                                    Spacer(Modifier.height(6.dp))
                                    MeterCell(sp, Modifier.fillMaxWidth().height(200.dp).meterTile(14.dp))
                                }
                            }
                        }
                    }
                }
                try {
                    var t = 0L
                    while (t <= 2_600) { s.render(t * 1_000_000); Thread.sleep(16); t += 16 }
                    val img = s.render(t * 1_000_000)
                    dir?.let { File(it, "spectrum-$style-$ti.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
        } finally { MeterEngine.testSource = null }
    }
}
