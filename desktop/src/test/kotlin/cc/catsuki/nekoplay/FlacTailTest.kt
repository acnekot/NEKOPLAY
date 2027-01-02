package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 无损歌从中间那一帧开始放（#360）：找得准、请求少、文件头对 */
class FlacTailTest {
    private val rate = 44100

    /** 造一份只有帧头是真的 flac；[sizes] 是每一帧多大，数据是随机的，里面会碰巧出现像帧头的字节 */
    private class Fake(val bytes: ByteArray, val starts: List<Long>, val samples: List<Long>, val total: Long) {
        var reads = 0; var got = 0L
        val reader = FlacTail.Reader { from, len ->
            reads++
            if (from >= bytes.size) null
            else bytes.copyOfRange(from.toInt(), minOf(bytes.size.toLong(), from + len).toInt()).let { got += it.size; FlacTail.Part(it, bytes.size.toLong()) }
        }
    }

    private fun utf8(v: Long): ByteArray {
        if (v < 0x80) return byteArrayOf(v.toByte())
        var n = 1
        while (v >= 1L shl (6 * n + 6 - n)) n++
        val lead = (0xFF shl (7 - n) and 0xFF) or (v shr (6 * n)).toInt()
        return byteArrayOf((lead and 0xFF).toByte()) + ByteArray(n) { k -> (0x80 or (v shr (6 * (n - 1 - k)) and 0x3F).toInt()).toByte() }
    }

    private fun crc8(b: ByteArray): Byte {
        var c = 0
        for (x in b) { c = c xor (x.toInt() and 0xFF); repeat(8) { c = if (c and 0x80 != 0) (c shl 1 xor 7) and 0xFF else c shl 1 } }
        return c.toByte()
    }

    private fun fake(frames: Int, block: Int = 4096, picture: Int = 0, id3: Int = 0, variable: Boolean = false, size: (Int) -> Int): Fake {
        val rnd = Random(7)
        val out = ByteArrayOutputStream()
        if (id3 > 0) { out.write("ID3".toByteArray()); out.write(byteArrayOf(4, 0, 0, 0, 0, (id3 shr 7).toByte(), (id3 and 127).toByte())); out.write(ByteArray(id3)) }
        val lens = List(frames) { if (variable && it % 3 == 1) 1152 else block }
        val total = lens.sumOf { it.toLong() }
        val info = ByteArray(34)
        info[0] = (block shr 8).toByte(); info[1] = block.toByte(); info[2] = info[0]; info[3] = info[1]
        info[10] = (rate shr 12).toByte(); info[11] = (rate shr 4).toByte(); info[12] = (rate and 15 shl 4 or 2).toByte()
        info[13] = 0xF0.toByte(); for (k in 0..3) info[14 + k] = (total shr (24 - 8 * k)).toByte()
        for (k in 18 until 34) info[k] = 9
        out.write("fLaC".toByteArray())
        out.write(byteArrayOf(if (picture > 0) 0 else 0x80.toByte(), 0, 0, 34)); out.write(info)
        if (picture > 0) { out.write(byteArrayOf(0x86.toByte(), (picture shr 16).toByte(), (picture shr 8).toByte(), picture.toByte())); out.write(rnd.nextBytes(picture)) }
        val starts = ArrayList<Long>(); val samples = ArrayList<Long>(); var s = 0L
        for (i in 0 until frames) {
            starts += out.size().toLong(); samples += s
            val code = when (lens[i]) { 1152 -> 3; 4096 -> 12; else -> error("") }
            val head = byteArrayOf(0xFF.toByte(), (if (variable) 0xF9 else 0xF8).toByte(), (code shl 4 or 9).toByte(), 0x18) + utf8(if (variable) s else i.toLong())
            out.write(head); out.write(crc8(head).toInt()); out.write(rnd.nextBytes(size(i)))
            s += lens[i]
        }
        return Fake(out.toByteArray(), starts, samples, total)
    }

    private fun check(f: Fake, targets: List<Long>, maxReads: Int) = runBlocking {
        val h = assertNotNull(FlacTail.head(f.reader), "没认出文件头")
        assertEquals(f.starts[0], h.first); assertEquals(rate, h.rate); assertEquals(f.total, h.total)
        for (ms in targets) {
            f.reads = 0
            val got = assertNotNull(FlacTail.locate(h, ms, f.reader), "$ms 没找到")
            val want = minOf(ms * rate / 1000, f.total - 1)
            val k = f.samples.indexOfLast { it <= want }
            assertEquals(f.starts[k] to f.samples[k], got.offset to got.sample, "跳到 $ms 落错了帧")
            assertTrue(f.reads <= maxReads, "跳到 $ms 读了 ${f.reads} 次")
        }
    }

    @Test fun findsTheFrameInUnevenSongs() {
        val n = 2150 // 约 200 秒
        val ms = (0L..199_000L step 3_700L) + listOf(0L, 1L, 92L, 93L, 199_600L, 999_999L)
        check(fake(n) { 9000 }, ms, 4)
        check(fake(n) { if (it < 300) 1500 else if (it < 900) 12000 else if (it < 1500) 3000 else 11000 }, ms, 8)
        // 一半几乎静音，一半很满：按比例猜会差很远，也要收得拢
        check(fake(n) { if (it < n / 2) 8 else 14000 }, ms, 12)
        check(fake(n) { if (it < n / 2) 14000 else 8 }, ms, 12)
    }

    @Test fun skipsCoverAndId3AndReadsVariableBlocks() {
        check(fake(600, picture = 700_000) { 9000 }, listOf(5_000L, 30_000L, 50_000L), 6)
        check(fake(600, id3 = 3000) { 9000 }, listOf(5_000L, 30_000L), 6)
        check(fake(900, variable = true) { 5000 + it % 7 * 900 }, listOf(5_000L, 30_000L, 61_000L), 6)
    }

    /** 接在前面的文件头：总长是剩下的采样数，标记成最后一段，封面不带 */
    @Test fun prefixCarriesWhatIsLeft() = runBlocking {
        val f = fake(2150) { 9000 }
        val h = assertNotNull(FlacTail.head(f.reader))
        val spot = assertNotNull(FlacTail.locate(h, 130_000, f.reader))
        val p = spot.prefix
        assertEquals(42, p.size)
        assertContentEquals("fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 34), p.copyOf(8))
        val again = FlacTail.Head(p.copyOfRange(8, 42), 42, 0, 0, 0, 0)
        assertEquals(f.total - spot.sample, again.total); assertEquals(rate, again.rate); assertEquals(4096, again.block)
        assertTrue(spot.ms in 129_900L..130_000L, "从 ${spot.ms} 开始")
    }

    @Test fun givesUpOnOtherFilesAndBrokenServers() = runBlocking {
        assertNull(FlacTail.head { _, len -> FlacTail.Part(ByteArray(len), 1_000_000) })
        assertNull(FlacTail.head { _, _ -> null })
        val f = fake(600) { 9000 }
        val h = assertNotNull(FlacTail.head(f.reader))
        assertNull(FlacTail.locate(h, 30_000) { _, _ -> null })
        assertNull(FlacTail.locate(h, 30_000) { _, len -> FlacTail.Part(ByteArray(len), h.size) }, "读回来的内容不对时不硬放")
    }

    @Test fun flacAlwaysTakesTheTailWhenReadable() {
        for (cached in listOf(false, true)) for (exact in listOf(false, true)) {
            assertEquals(SeekExact.Step.TAIL, SeekExact.onSeek(exact, "flac", cached, readable = true), "本地和在线都一样")
            assertEquals(SeekExact.Step.TAIL, SeekExact.onSeek(exact, "FLAC", cached, readable = true))
        }
        // 读不了的退回原来的办法；别的格式不走这条
        assertEquals(SeekExact.Step.SEEK_THEN_SWAP, SeekExact.onSeek(exact = false, ext = "flac", cached = false, readable = false))
        assertEquals(SeekExact.Step.SEEK_THEN_SWAP, SeekExact.onSeek(exact = false, ext = "mp3", cached = false, readable = true))
        assertEquals(SeekExact.Step.SWAP, SeekExact.onSeek(exact = false, ext = "mp3", cached = true, readable = true))
        assertEquals(SeekExact.Step.SEEK, SeekExact.onSeek(exact = true, ext = "mp3", cached = true, readable = true))
    }
}
