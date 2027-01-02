package cc.catsuki.nekoplay

/**
 * 无损歌（flac）从中间开始放（#360，目前只有 iOS 用）。
 *
 * iOS 的播放器跳 flac 是估的，声音和歌词会错开，要求精确计时也没用。flac 的每一帧自己写着是第几个采样，
 * 所以这里读几小段（在线的就是几次小的分段请求）找到目标时间所在的那一帧，交给播放器一份「文件头 + 从那一帧到结尾」，
 * 它从头放，第 0 秒就是那一帧的时间，不用再估。
 */
object FlacTail {
    /** 一次分段请求读到的内容；[size] 是整个文件多大 */
    class Part(val bytes: ByteArray, val size: Long)

    /** 分段读：从哪个字节开始、读多少。服务器不支持分段或读失败时返回 null */
    fun interface Reader { suspend fun read(from: Long, len: Int): Part? }

    /** 文件头里用得上的：[first] 是第一帧在哪，[b1] [b2] [b3] 是第一帧开头几个字节里整首都不变的位，用来排除碰巧像帧头的数据 */
    class Head(val info: ByteArray, val first: Long, val size: Long, val b1: Int, val b2: Int, val b3: Int) {
        private fun u(i: Int) = info[i].toInt() and 0xFF
        val block get() = u(0) shl 8 or u(1)
        val rate get() = u(10) shl 12 or (u(11) shl 4) or (u(12) shr 4)
        val total get() = (u(13) and 15).toLong() shl 32 or (u(14).toLong() shl 24) or (u(15).toLong() shl 16) or (u(16).toLong() shl 8) or u(17).toLong()
        private val maxFrame get() = u(7) shl 16 or (u(8) shl 8) or u(9)
        /** 一次读多少才保证里面至少有一整帧和下一帧的开头 */
        val window get() = maxOf(WINDOW, minOf(maxFrame * 2 + 64, WINDOW * 8))
    }

    /** 从第 [offset] 个字节开始的那一帧，是整首的第 [sample] 个采样 */
    class Spot(val offset: Long, val sample: Long, val head: Head) {
        val ms get() = sample * 1000 / head.rate
        /** 接在前面的文件头：只留必需的一段，总长改成剩下的，封面和校验值不带 */
        val prefix: ByteArray get() {
            val i = head.info.copyOf()
            val left = head.total - sample
            i[13] = (i[13].toInt() and 0xF0 or (left ushr 32 and 15).toInt()).toByte()
            for (k in 0..3) i[14 + k] = (left ushr (24 - 8 * k) and 0xFF).toByte()
            for (k in 18 until 34) i[k] = 0
            return byteArrayOf(0x66, 0x4C, 0x61, 0x43, 0x80.toByte(), 0, 0, 34) + i
        }
    }

    private const val WINDOW = 65536
    private const val TRIES = 16
    private const val PAD = 16
    private val BLOCKS = intArrayOf(0, 192, 576, 1152, 2304, 4608, 0, 0, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768)

    /** 读文件头。前面有 ID3、中间夹着大封面都跳过去；不是 flac、没写总长的返回 null */
    suspend fun head(r: Reader): Head? {
        var p = r.read(0, WINDOW) ?: return null
        var at = 0L // p 从文件的哪里开始
        suspend fun need(from: Long, n: Int): Int? {
            if (from < at || from + n > at + p.bytes.size) { p = r.read(from, WINDOW) ?: return null; at = from }
            return (from - at).toInt().takeIf { it + n <= p.bytes.size }
        }
        fun u(i: Int) = p.bytes[i].toInt() and 0xFF
        var pos = 0L
        var i = need(0, 10) ?: return null
        if (u(i) == 'I'.code && u(i + 1) == 'D'.code && u(i + 2) == '3'.code) pos = 10L + (u(i + 6) shl 21 or (u(i + 7) shl 14) or (u(i + 8) shl 7) or u(i + 9))
        i = need(pos, 4) ?: return null
        if (u(i) != 0x66 || u(i + 1) != 0x4C || u(i + 2) != 0x61 || u(i + 3) != 0x43) return null
        pos += 4
        var info: ByteArray? = null
        repeat(64) {
            i = need(pos, 4) ?: return null
            val last = u(i) and 0x80 != 0; val type = u(i) and 0x7F; val n = u(i + 1) shl 16 or (u(i + 2) shl 8) or u(i + 3)
            if (type == 0) { val k = need(pos + 4, 34) ?: return null; info = p.bytes.copyOfRange(k, k + 34) }
            pos += 4 + n
            if (last) {
                i = need(pos, 4) ?: return null
                if (u(i) != 0xFF || u(i + 1) and 0xFE != 0xF8) return null
                return Head(info ?: return null, pos, p.size, u(i + 1), u(i + 2) and 15, u(i + 3) and 15).takeIf { it.rate > 0 && it.total > 0 }
            }
        }
        return null
    }

    /** [i] 处是一帧的开头时，返回它的第一个采样和采样数；不是返回 null */
    internal fun frame(d: ByteArray, i: Int, h: Head): Pair<Long, Int>? {
        fun u(k: Int) = d[k].toInt() and 0xFF
        if (i + 16 > d.size || u(i) != 0xFF || u(i + 1) != h.b1 || u(i + 2) and 15 != h.b2 || u(i + 3) and 15 != h.b3 || u(i + 3) shr 4 > 10) return null
        val code = u(i + 2) shr 4
        if (code == 0) return null
        // 帧号（或采样号）按 UTF-8 的写法存
        var j = i + 4
        val lead = u(j)
        val ones = (lead xor 0xFF).countLeadingZeroBits() - 24 // 开头有几个 1
        if (ones == 1 || ones == 8) return null
        val more = maxOf(0, ones - 1)
        var n = if (more == 0) lead.toLong() else (lead and (0x3F shr more)).toLong()
        repeat(more) { j++; if (u(j) and 0xC0 != 0x80) return null; n = n shl 6 or (u(j) and 0x3F).toLong() }
        j++
        val block = when (code) { 6 -> u(j++) + 1; 7 -> { j += 2; (u(j - 2) shl 8 or u(j - 1)) + 1 }; else -> BLOCKS[code] }
        when (h.b2) { 12 -> j++; 13, 14 -> j += 2 }
        if (j >= d.size) return null
        var crc = 0
        for (k in i until j) { crc = crc xor u(k); repeat(8) { crc = if (crc and 0x80 != 0) crc shl 1 xor 7 and 0xFF else crc shl 1 } }
        if (crc != u(j)) return null
        return (if (h.b1 and 1 == 1) n else n * h.block) to block
    }

    /** 找到 [ms] 所在的那一帧：猜一个位置，读一小段看是第几个采样，再按那一段的疏密接着猜，通常两三次就到 */
    suspend fun locate(h: Head, ms: Long, r: Reader): Spot? {
        val want = (ms.coerceAtLeast(0) * h.rate / 1000).coerceAtMost(h.total - 1)
        if (want < h.block) return Spot(h.first, 0, h)
        var lo = h.first; var loS = 0L; var hi = h.size; var hiS = h.total
        val w = h.window
        var rate = 0.0 // 刚读到的那一段，每个采样占多少字节
        var from = lo; var fromS = loS // 那一段离目标近的一头
        var side = 0 // 连着几次都偏在同一边，正数是都猜早了
        repeat(TRIES) {
            val near = from + (want - fromS) * rate
            val guess = when {
                side > 2 || side < -2 -> (lo + hi) / 2.0 // 码率变得太猛，改成对半分，保证收得拢
                rate > 0 && near > lo && near < hi -> near
                else -> lo + (hi - lo) * ((want - loS).toDouble() / (hiS - loS).coerceAtLeast(1))
            }
            val at = (guess.toLong() - w / 2).coerceIn(lo, maxOf(lo, hi - w))
            // 多读一点，正好卡在末尾的帧头也认得出；读到文件结尾时补零
            val raw = r.read(at, minOf(w + PAD.toLong(), h.size - at).toInt())?.bytes ?: return null
            val d = if (at + raw.size >= h.size) raw + ByteArray(PAD) else raw
            var first: Pair<Long, Long>? = null; var last: Pair<Long, Long>? = null
            var i = 0
            while (i + 16 <= d.size) {
                val x = frame(d, i, h)
                if (x == null || x.first < loS || x.first >= hiS) { i++; continue }
                if (want >= x.first && want < x.first + x.second) return Spot(at + i, x.first, h)
                if (first == null) first = at + i to x.first
                last = at + i to x.first
                i += 8 // 最短的帧（静音）也有十来个字节
            }
            val a = first ?: return null; val b = last ?: return null
            if (b.second > a.second) rate = (b.first - a.first).toDouble() / (b.second - a.second)
            if (want < a.second) {
                hi = a.first; hiS = a.second; from = hi; fromS = hiS; side = minOf(side, 0) - 1
            } else {
                lo = b.first; loS = b.second; from = lo; fromS = loS; side = maxOf(side, 0) + 1
            }
        }
        return null
    }
}
