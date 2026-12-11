package cc.catsuki.nekoplay

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** #94 电脑版扫本地歌时读总时长 */
class LocalDurationTest {
    private fun tmp(ext: String, bytes: ByteArray): File =
        File.createTempFile("nk-dur", ".$ext").apply { deleteOnExit(); writeBytes(bytes) }

    private fun near(expectMs: Long, got: Long, tol: Long = 60) =
        assertTrue(abs(expectMs - got) <= tol, "expected ~$expectMs ms, got $got ms")

    /** MPEG-2 Layer III 22.05kHz 32kbps 单声道（#94 截图里的那种），无填充位：每帧 104 字节、576 个采样 */
    private fun mpeg2Frame(body: ByteArray = ByteArray(0)): ByteArray {
        val f = ByteArray(104)
        f[0] = 0xFF.toByte(); f[1] = 0xF3.toByte() // MPEG-2, Layer III, 无 CRC
        f[2] = 0x40.toByte()                         // 码率 32k（索引 4），22050Hz（索引 0），无填充
        f[3] = 0xC4.toByte()                         // 单声道
        body.copyInto(f, 4)
        return f
    }

    private fun id3(size: Int): ByteArray {
        val h = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0,
            (size shr 21 and 0x7F).toByte(), (size shr 14 and 0x7F).toByte(), (size shr 7 and 0x7F).toByte(), (size and 0x7F).toByte())
        return h + ByteArray(size) { 0xFF.toByte() } // 标签里放 0xFF，确认会被跳过
    }

    @Test fun cbrMp3WithoutXingEstimatesFromSize() {
        val out = ByteArrayOutputStream()
        out.write(id3(3000))
        repeat(2000) { out.write(mpeg2Frame()) }
        out.write("TAG".toByteArray() + ByteArray(125))
        // 固定码率按「音频字节 × 8 ÷ 码率」估：2000 帧 × 104 字节 × 8 ÷ 32kbps = 52000ms（真实编码器会补填充位，约 52.2 秒）
        near(2000L * 104 * 8 / 32, LocalDuration.probe(tmp("mp3", out.toByteArray())), 5)
    }

    @Test fun xingFrameCountWins() {
        val xing = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .put("Xing".toByteArray()).putInt(1).putInt(10_000).array()
        // 单声道 MPEG-2 的 side info 是 9 字节，Xing 紧跟其后
        val first = mpeg2Frame(ByteArray(9) + xing)
        val out = ByteArrayOutputStream()
        out.write(first)
        repeat(50) { out.write(mpeg2Frame()) } // 文件很短，但 Xing 里写的是 10000 帧
        near(10_000L * 576 * 1000 / 22050, LocalDuration.probe(tmp("mp3", out.toByteArray())), 1)
    }

    @Test fun mpeg1StereoCbr() {
        // MPEG-1 Layer III 44.1kHz 128kbps 立体声：每帧 417 字节（无填充），1152 个采样
        val f = ByteArray(417).apply { this[0] = 0xFF.toByte(); this[1] = 0xFB.toByte(); this[2] = 0x90.toByte(); this[3] = 0x00 }
        val out = ByteArrayOutputStream()
        repeat(1000) { out.write(f) }
        near(1000L * 1152 * 1000 / 44100, LocalDuration.probe(tmp("mp3", out.toByteArray())), 300)
    }

    @Test fun flacStreamInfo() {
        val b = ByteBuffer.allocate(4 + 4 + 34).order(ByteOrder.BIG_ENDIAN)
        b.put("fLaC".toByteArray())
        b.put(0x80.toByte()); b.put(0); b.put(0); b.put(34) // 最后一个块，STREAMINFO，长度 34
        b.put(ByteArray(10))
        val rate = 48000; val total = 48000L * 183 + 24000 // 183.5 秒
        // 采样率 20 位 | 声道-1 3 位 | 位深-1 5 位 | 总采样数 36 位
        val packed = (rate.toLong() shl 44) or (1L shl 41) or (23L shl 36) or total
        b.putLong(packed)
        b.put(ByteArray(16))
        assertEquals(183_500L, LocalDuration.probe(tmp("flac", b.array())))
    }

    @Test fun wavDataChunk() {
        val data = 44100 * 2 * 2 * 3 // 3 秒 16bit 立体声
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44100).putInt(44100 * 4).putShort(4).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        assertEquals(3000L, LocalDuration.probe(tmp("wav", b.array())))
    }

    @Test fun unknownOrBrokenFilesGiveZero() {
        assertEquals(0L, LocalDuration.probe(tmp("mp3", ByteArray(5000))))
        assertEquals(0L, LocalDuration.probe(tmp("flac", "nope".toByteArray())))
        assertEquals(0L, LocalDuration.probe(tmp("m4a", ByteArray(100))))
        assertEquals(0L, LocalDuration.probe(File("/does/not/exist.mp3")))
    }
}
