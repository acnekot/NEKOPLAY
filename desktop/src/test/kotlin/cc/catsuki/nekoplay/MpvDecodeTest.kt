package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.mix.MixDsp
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 本机装了 libmpv 和 ffmpeg 时才跑：真解码一段 128 BPM 的鼓点，测出来的速度要对 */
class MpvDecodeTest {
    @Test fun decodesAndAnalyzes() {
        assumeTrue(MpvLib.lib != null, "no libmpv")
        val ff = listOf("/usr/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/homebrew/bin/ffmpeg").firstOrNull { File(it).exists() }
        assumeTrue(ff != null, "no ffmpeg")
        val dir = File(System.getProperty("java.io.tmpdir"), "mpvdecode").apply { mkdirs() }
        val f = File(dir, "beat.flac")
        // 128 BPM：每 0.46875 秒一记 60Hz 衰减正弦，叠一个 A3 长音
        val expr = "0.8*sin(2*PI*60*mod(t,0.46875))*exp(-10*mod(t,0.46875))+0.1*sin(2*PI*220*t)"
        val p = ProcessBuilder(ff, "-loglevel", "error", "-y", "-f", "lavfi", "-i", "aevalsrc=exprs='$expr':s=44100:d=30", "-ac", "2", f.absolutePath)
            .redirectErrorStream(true).start()
        assertTrue(p.waitFor() == 0, p.inputStream.bufferedReader().readText())
        val pcm = MpvDecode.decode(f.toURI().toString(), MixDsp.SR, 60_000)
        assertNotNull(pcm)
        assertTrue(abs(pcm.size - 30 * MixDsp.SR) < MixDsp.SR / 10, "frames ${pcm.size}")
        val a = MixDsp.analyze(pcm)
        assertTrue(abs(a.bpm - 128f) < 0.6f, "bpm ${a.bpm}")
    }
}
