package cc.catsuki.nekoplay

import java.io.File
import java.io.RandomAccessFile

/**
 * 扫本地歌时读总时长（毫秒，读不出来 = 0），不解码，只看文件头（#94）。
 * 支持 MP3（Xing / Info / VBRI 头，没有就按固定码率估）、FLAC（STREAMINFO）、WAV（fmt + data）。
 * 其余格式返回 0，播放时由 mpv 读到的时长补上（Engine.fillDuration）。
 */
internal object LocalDuration {
    fun probe(f: File): Long = runCatching {
        RandomAccessFile(f, "r").use { raf ->
            when (f.extension.lowercase()) {
                "mp3" -> mp3(raf)
                "flac" -> flac(raf)
                "wav" -> wav(raf)
                else -> 0L
            }
        }
    }.getOrDefault(0L).coerceAtLeast(0L)

    private fun RandomAccessFile.bytes(at: Long, n: Int): ByteArray {
        if (at < 0 || at >= length()) return ByteArray(0)
        seek(at)
        val b = ByteArray(minOf(n.toLong(), length() - at).toInt())
        readFully(b)
        return b
    }
    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.be32(i: Int) = (u(i).toLong() shl 24) or (u(i + 1).toLong() shl 16) or (u(i + 2).toLong() shl 8) or u(i + 3).toLong()
    private fun ByteArray.le32(i: Int) = (u(i + 3).toLong() shl 24) or (u(i + 2).toLong() shl 16) or (u(i + 1).toLong() shl 8) or u(i).toLong()
    private fun ByteArray.tag(i: Int, s: String) = i >= 0 && i + s.length <= size && s.indices.all { this[i + it] == s[it].code.toByte() }

    /** 跳过开头的 ID3v2 标签（可能有好几个，封面大的有几 MB） */
    private fun skipId3(raf: RandomAccessFile): Long {
        var at = 0L
        while (true) {
            val h = raf.bytes(at, 10)
            if (h.size < 10 || !h.tag(0, "ID3")) return at
            val size = (h.u(6) and 0x7F shl 21) or (h.u(7) and 0x7F shl 14) or (h.u(8) and 0x7F shl 7) or (h.u(9) and 0x7F)
            at += 10 + size + if (h.u(5) and 0x10 != 0) 10 else 0
        }
    }

    private val BR_V1 = arrayOf(
        intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448),  // Layer I
        intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384),     // Layer II
        intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),      // Layer III
    )
    private val BR_V2 = arrayOf(
        intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256),     // Layer I
        intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),          // Layer II / III
    )

    /** MPEG 音频帧头 */
    internal class Frame(val v1: Boolean, val layer: Int, val kbps: Int, val rate: Int, val mono: Boolean, val samples: Int, val len: Int)

    internal fun frame(b: ByteArray, i: Int): Frame? {
        if (i + 4 > b.size || b.u(i) != 0xFF || b.u(i + 1) and 0xE0 != 0xE0) return null
        val ver = b.u(i + 1) shr 3 and 3          // 0 = 2.5，1 = 保留，2 = MPEG-2，3 = MPEG-1
        val layer = 4 - (b.u(i + 1) shr 1 and 3)  // 1..3，4 = 保留
        val bri = b.u(i + 2) shr 4
        val sri = b.u(i + 2) shr 2 and 3
        if (ver == 1 || layer == 4 || bri == 0 || bri == 15 || sri == 3) return null
        val v1 = ver == 3
        val kbps = if (v1) BR_V1[layer - 1][bri] else BR_V2[if (layer == 1) 0 else 1][bri]
        val rate = intArrayOf(44100, 48000, 32000)[sri] / when (ver) { 3 -> 1; 2 -> 2; else -> 4 }
        val pad = b.u(i + 2) shr 1 and 1
        val samples = when { layer == 1 -> 384; layer == 2 || v1 -> 1152; else -> 576 }
        val len = if (layer == 1) (12 * kbps * 1000 / rate + pad) * 4 else samples / 8 * kbps * 1000 / rate + pad
        return Frame(v1, layer, kbps, rate, b.u(i + 3) shr 6 == 3, samples, len)
    }

    private fun mp3(raf: RandomAccessFile): Long {
        val start = skipId3(raf)
        val b = raf.bytes(start, 64 * 1024)
        // 找第一个帧头；要求紧跟着的下一帧也对得上，避免把封面 / 垃圾数据里的 0xFFE 当成帧
        var i = 0
        var fr: Frame? = null
        while (i + 4 <= b.size) {
            val f = frame(b, i)
            if (f != null && f.len > 4) {
                val n = i + f.len
                if (n + 4 > b.size || frame(b, n)?.let { it.rate == f.rate && it.layer == f.layer } == true) { fr = f; break }
            }
            i++
        }
        val f = fr ?: return 0L
        val side = if (f.v1) (if (f.mono) 17 else 32) else (if (f.mono) 9 else 17)
        val x = i + 4 + side
        if (b.tag(x, "Xing") || b.tag(x, "Info")) {
            if (x + 12 <= b.size && b.be32(x + 4) and 1L != 0L) {
                val frames = b.be32(x + 8)
                if (frames > 0) return frames * f.samples * 1000 / f.rate
            }
        }
        val v = i + 4 + 32
        if (b.tag(v, "VBRI") && v + 18 <= b.size) {
            val frames = b.be32(v + 14)
            if (frames > 0) return frames * f.samples * 1000 / f.rate
        }
        // 固定码率：音频数据长度 ÷ 码率（去掉末尾的 ID3v1）
        var end = raf.length()
        if (end >= 128 && raf.bytes(end - 128, 3).tag(0, "TAG")) end -= 128
        val audio = end - (start + i)
        return if (audio > 0) audio * 8 / f.kbps else 0L
    }

    private fun flac(raf: RandomAccessFile): Long {
        val start = skipId3(raf)
        val b = raf.bytes(start, 4 + 4 + 34)
        if (b.size < 42 || !b.tag(0, "fLaC") || b.u(4) and 0x7F != 0) return 0L
        val d = 8 // STREAMINFO 数据开头
        val rate = (b.u(d + 10) shl 12) or (b.u(d + 11) shl 4) or (b.u(d + 12) shr 4)
        val total = ((b.u(d + 13) and 0x0F).toLong() shl 32) or b.be32(d + 14)
        return if (rate > 0 && total > 0) total * 1000 / rate else 0L
    }

    private fun wav(raf: RandomAccessFile): Long {
        val h = raf.bytes(0, 12)
        if (h.size < 12 || !h.tag(0, "RIFF") || !h.tag(8, "WAVE")) return 0L
        var at = 12L
        var byteRate = 0L
        val len = raf.length()
        while (at + 8 <= len) {
            val c = raf.bytes(at, 8)
            val size = c.le32(4)
            if (c.tag(0, "fmt ")) byteRate = raf.bytes(at + 8, 16).let { if (it.size >= 12) it.le32(8) else 0L }
            else if (c.tag(0, "data")) {
                val data = minOf(size, len - at - 8)
                return if (byteRate > 0) data * 1000 / byteRate else 0L
            }
            at += 8 + size + (size and 1)
        }
        return 0L
    }
}
