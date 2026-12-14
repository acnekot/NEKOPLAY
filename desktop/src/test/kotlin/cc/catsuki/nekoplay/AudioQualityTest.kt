package cc.catsuki.nekoplay

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 统一音质分档：按实际参数归到 标准 / 较高 / 极高 / 无损 / Hi-Res，界面不显示文件格式 */
class AudioQualityTest {
    private fun tmp(ext: String, bytes: ByteArray): File =
        File.createTempFile("nk-q", ".$ext").apply { deleteOnExit(); writeBytes(bytes) }

    @Test fun lossyByBitrate() {
        assertEquals(AudioQuality.STANDARD, AudioQuality.tier("mp3", kbps = 128))
        assertEquals(AudioQuality.HIGHER, AudioQuality.tier("mp3", kbps = 192))
        assertEquals(AudioQuality.EXHIGH, AudioQuality.tier("mp3", kbps = 320))
        assertEquals(AudioQuality.EXHIGH, AudioQuality.tier("aac", kbps = 256))
        assertEquals(AudioQuality.HIGHER, AudioQuality.tier("opus", kbps = 160))
        // 有损编码最多到极高，插件说是无损也不算
        assertEquals(AudioQuality.EXHIGH, AudioQuality.tier("mp3", level = "lossless"))
        assertNull(AudioQuality.tier("mp3"))
    }

    @Test fun losslessBySampleRateAndDepth() {
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.tier("flac", 44100, 16))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.tier("flac", 48000, 16))
        assertEquals(AudioQuality.HIRES, AudioQuality.tier("flac", 44100, 24))
        assertEquals(AudioQuality.HIRES, AudioQuality.tier("flac", 96000, 24))
        assertEquals(AudioQuality.HIRES, AudioQuality.tier("alac", 96000, 0))
        assertEquals(AudioQuality.HIRES, AudioQuality.tier("dsf"))
        // 参数还没读到：先按插件 / 缓存给的档位
        assertEquals(AudioQuality.HIRES, AudioQuality.tier("flac", level = "hires"))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.tier("flac"))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.tier("", level = "lossless"))
    }

    @Test fun decoderInfoWinsOverPluginLevel() {
        val st = PlayState(format = "flac", level = "hires")
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.current(st, AudioInfo("flac", 44100, 16, 2, 900)))
        assertEquals(AudioQuality.HIRES, AudioQuality.current(st, null))
        val mp3 = PlayState(format = "mp3", kbps = 320, level = "exhigh")
        assertEquals(AudioQuality.EXHIGH, AudioQuality.current(mp3, AudioInfo("mp3", 44100, 0, 2, 0)))
    }

    @Test fun playerLineHasNoFileFormat() {
        TestEnv.init()
        val keep = I18n.code
        I18n.set(I18n.ZH_CN)
        try { checkLines() } finally { I18n.set(keep) }
    }

    private fun checkLines() {
        val line = AudioQuality.playerLine(PlayState(format = "flac", cached = true), AudioInfo("flac", 44100, 16, 2, 900), 3)
        assertEquals("无损 · 44.1kHz/16bit · 已缓存", line)
        val lossy = AudioQuality.playerLine(PlayState(format = "mp3", kbps = 320), null, 3)
        assertEquals("极高 · 320kbps", lossy)
        for (l in listOf(line, lossy) + SourceApi.LEVEL_LABELS) {
            assertFalse(Regex("(?i)\\b(mp3|flac|aac|m4a|ogg|wav)\\b").containsMatchIn(l), l)
        }
        assertEquals("标准", AudioQuality.playerLine(PlayState(), null, 0))
    }

    private fun flac(rate: Int, bits: Int): ByteArray {
        val b = ByteBuffer.allocate(4 + 4 + 34).order(ByteOrder.BIG_ENDIAN)
        b.put("fLaC".toByteArray())
        b.put(0x80.toByte()); b.put(0); b.put(0); b.put(34)
        b.put(ByteArray(10))
        b.putLong((rate.toLong() shl 44) or (1L shl 41) or ((bits - 1).toLong() shl 36) or 1000L)
        b.put(ByteArray(16))
        return b.array()
    }

    private fun wav(rate: Int, bits: Int): ByteArray {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 2 * bits / 8).putShort((2 * bits / 8).toShort()).putShort(bits.toShort())
        b.put("data".toByteArray()).putInt(0)
        return b.array()
    }

    @Test fun probesLocalFileHeaders() {
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.probeFile(tmp("flac", flac(44100, 16)), 0))
        assertEquals(AudioQuality.HIRES, AudioQuality.probeFile(tmp("flac", flac(96000, 24)), 0))
        // 前面带 ID3 标签的 FLAC
        val id3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0, 0, 0, 20) + ByteArray(20)
        assertEquals(AudioQuality.HIRES, AudioQuality.probeFile(tmp("flac", id3 + flac(48000, 24)), 0))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.probeFile(tmp("wav", wav(44100, 16)), 0))
        assertEquals(AudioQuality.HIRES, AudioQuality.probeFile(tmp("wav", wav(192000, 24)), 0))
        // MP3 按「文件大小 ÷ 时长」估码率：40000 字节 / 1 秒 = 320kbps
        assertEquals(AudioQuality.EXHIGH, AudioQuality.probeFile(tmp("mp3", ByteArray(40_000)), 1000))
        assertEquals(AudioQuality.STANDARD, AudioQuality.probeFile(tmp("mp3", ByteArray(16_000)), 1000))
        assertNull(AudioQuality.probeFile(tmp("mp3", ByteArray(16_000)), 0))
        assertTrue(AudioQuality.isLossless("FLAC"))
    }
}
