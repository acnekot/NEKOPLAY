package cc.catsuki.nekoplay

/** 边读边解一段裸 LZMA 数据（没有文件头）；安卓系统不带 LZMA，增量包用它比 deflate 小四分之一左右 */
internal class LzmaReader(private val src: ByteArray, private var pos: Int, private val end: Int, props: Int, dictSize: Int, private val size: Long) {
    private val lc = props % 9
    private val lpMask = (1 shl (props / 9 % 5)) - 1
    private val pbMask = (1 shl (props / 45)) - 1
    private val dict: ByteArray

    init {
        if (props >= 9 * 5 * 5 || dictSize !in 1..MAX_DICT || size < 0) throw PatchError("增量包的压缩参数不对")
        dict = ByteArray(minOf(size, dictSize.toLong()).toInt().coerceAtLeast(1))
    }

    private var dictAt = 0
    private var done = 0L

    private val literal = probs(0x300 shl (lc + props / 9 % 5))
    private val isMatch = probs(12 shl 4)
    private val isRep = probs(12); private val isRepG0 = probs(12); private val isRepG1 = probs(12); private val isRepG2 = probs(12)
    private val isRep0Long = probs(12 shl 4)
    private val slot = Array(4) { probs(64) }
    private val special = probs(128)
    private val align = probs(16)
    private val matchLen = Len(); private val repLen = Len()

    private var range = -1
    private var code = 0
    private var state = 0
    private var rep0 = 0; private var rep1 = 0; private var rep2 = 0; private var rep3 = 0
    private var copyLeft = 0

    init {
        if (size > 0) { if (next() != 0) throw PatchError("增量包坏了"); repeat(4) { code = (code shl 8) or next() } }
    }

    private fun probs(n: Int) = ShortArray(n) { 1024 }
    private fun next(): Int { if (pos >= end) throw PatchError("增量包不完整"); return src[pos++].toInt() and 0xff }

    private fun bit(p: ShortArray, i: Int): Int {
        val v = p[i].toInt()
        val bound = (range ushr 11) * v
        val b = if (code + Int.MIN_VALUE < bound + Int.MIN_VALUE) {
            range = bound; p[i] = (v + ((2048 - v) shr 5)).toShort(); 0
        } else {
            range -= bound; code -= bound; p[i] = (v - (v shr 5)).toShort(); 1
        }
        if (range ushr 24 == 0) { range = range shl 8; code = (code shl 8) or next() }
        return b
    }

    private fun direct(n: Int): Int {
        var r = 0
        repeat(n) {
            range = range ushr 1
            val b = if (code + Int.MIN_VALUE < range + Int.MIN_VALUE) 0 else { code -= range; 1 }
            if (range ushr 24 == 0) { range = range shl 8; code = (code shl 8) or next() }
            r = (r shl 1) or b
        }
        return r
    }

    private fun tree(p: ShortArray, off: Int, n: Int): Int { var m = 1; repeat(n) { m = (m shl 1) or bit(p, off + m) }; return m - (1 shl n) }
    private fun reverse(p: ShortArray, off: Int, n: Int): Int { var m = 1; var r = 0; for (i in 0 until n) { val b = bit(p, off + m); m = (m shl 1) or b; r = r or (b shl i) }; return r }

    private inner class Len {
        val choice = probs(2); val low = probs(16 shl 3); val mid = probs(16 shl 3); val high = probs(256)
        fun read(ps: Int): Int = when {
            bit(choice, 0) == 0 -> 2 + tree(low, ps shl 3, 3)
            bit(choice, 1) == 0 -> 10 + tree(mid, ps shl 3, 3)
            else -> 18 + tree(high, 0, 8)
        }
    }

    private fun back(d: Int): Int { var i = dictAt - d - 1; if (i < 0) i += dict.size; return dict[i].toInt() and 0xff }
    private fun emit(b: Byte) { dict[dictAt++] = b; if (dictAt == dict.size) dictAt = 0; done++ }

    /** 正好读 [len] 个字节 */
    fun read(out: ByteArray, off: Int, len: Int) {
        if (len > size - done) throw PatchError("增量包不完整")
        var o = off
        val stop = off + len
        while (o < stop) {
            if (copyLeft > 0) {
                val b = back(rep0).toByte()
                emit(b); out[o++] = b; copyLeft--
                continue
            }
            val ps = done.toInt() and pbMask
            if (bit(isMatch, (state shl 4) + ps) == 0) {
                val b = literalByte().toByte()
                emit(b); out[o++] = b
                state = if (state < 4) 0 else if (state < 10) state - 3 else state - 6
            } else {
                match(ps)
            }
        }
    }

    private fun literalByte(): Int {
        val last = if (done == 0L) 0 else back(0)
        val off = 0x300 * (((done.toInt() and lpMask) shl lc) + (last ushr (8 - lc)))
        var m = 1
        if (state >= 7) {
            var match = back(rep0)
            while (m < 0x100) {
                val mb = match ushr 7 and 1
                match = match shl 1
                val b = bit(literal, off + ((1 + mb) shl 8) + m)
                m = (m shl 1) or b
                if (mb != b) break
            }
        }
        while (m < 0x100) m = (m shl 1) or bit(literal, off + m)
        return m
    }

    private fun match(ps: Int) {
        if (bit(isRep, state) == 0) {
            rep3 = rep2; rep2 = rep1; rep1 = rep0
            copyLeft = matchLen.read(ps)
            state = if (state < 7) 7 else 10
            rep0 = distance(copyLeft)
        } else {
            if (bit(isRepG0, state) == 0) {
                if (bit(isRep0Long, (state shl 4) + ps) == 0) { state = if (state < 7) 9 else 11; copyLeft = 1; check(); return }
            } else {
                val d = if (bit(isRepG1, state) == 0) rep1 else { val x = if (bit(isRepG2, state) == 0) rep2 else rep3.also { rep3 = rep2 }; rep2 = rep1; x }
                rep1 = rep0; rep0 = d
            }
            copyLeft = repLen.read(ps)
            state = if (state < 7) 8 else 11
        }
        check()
    }

    private fun check() { if (rep0 < 0 || rep0 >= done || rep0 >= dict.size) throw PatchError("增量包坏了") }

    private fun distance(len: Int): Int {
        val s = tree(slot[minOf(len - 2, 3)], 0, 6)
        if (s < 4) return s
        val n = (s shr 1) - 1
        val base = (2 or (s and 1)) shl n
        return if (s < 14) base + reverse(special, base - s, n) else base + (direct(n - 4) shl 4) + reverse(align, 0, 4)
    }

    companion object { const val MAX_DICT = 16 * 1024 * 1024 }
}
