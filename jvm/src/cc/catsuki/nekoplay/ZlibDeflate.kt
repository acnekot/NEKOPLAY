package cc.catsuki.nekoplay

/**
 * zlib 的 deflate（4–9 级，窗口 32K，memLevel 8），压出来的字节和打包机上的 JDK 一模一样。
 * 增量更新要把解开的内容压回去，和发布的安装包一个字节都不能差；手机系统带的 zlib 为了快改过查找方式，
 * 同样的内容会压出不同的字节，所以不能用 java.util.zip.Deflater，照 zlib 的 deflate_slow 和 trees.c 改写一份
 * （Copyright (C) 1995-2024 Jean-loup Gailly and Mark Adler，许可全文在 docs/licenses/zlib.txt）。
 * 输出是不带头尾的裸 deflate 数据。
 */
internal class ZlibDeflate(level: Int, private val sink: (ByteArray, Int) -> Unit) {
    private val good: Int
    private val maxLazy: Int
    private val nice: Int
    private val maxChain: Int

    init {
        require(level in LEVELS) { "不支持的压缩级别 $level" }
        val c = CONFIG[level - LEVELS.first]
        good = c[0]; maxLazy = c[1]; nice = c[2]; maxChain = c[3]
    }

    // ---------- 查找重复内容（deflate.c） ----------

    private val win = ByteArray(2 * W + MAX_MATCH + 2)
    private val prev = IntArray(W)
    private val head = IntArray(HASH)
    private var lookahead = 0
    private var at = 0
    private var blockStart = 0
    private var insH = 0
    private var matchStart = 0
    private var matchLen = MIN_MATCH - 1
    private var prevLen = MIN_MATCH - 1
    private var pending = false

    private var src = ByteArray(0)
    private var srcAt = 0
    private var srcEnd = 0

    fun write(b: ByteArray, off: Int, len: Int) {
        src = b; srcAt = off; srcEnd = off + len
        run(false)
    }

    fun finish() { srcAt = srcEnd; run(true); drain() }

    private fun hash(b: Byte) { insH = ((insH shl 5) xor (b.toInt() and 0xff)) and (HASH - 1) }

    /** 把 [pos] 开始的三个字节记进表里，返回上一次出现的位置（0 = 没有） */
    private fun insert(pos: Int): Int {
        hash(win[pos + 2])
        val h = head[insH]
        prev[pos and (W - 1)] = h; head[insH] = pos
        return h
    }

    private fun fill() {
        do {
            if (at >= W + MAX_DIST) {
                win.copyInto(win, 0, W, 2 * W)
                matchStart -= W; at -= W; blockStart -= W
                for (i in head.indices) head[i] = (head[i] - W).coerceAtLeast(0)
                for (i in prev.indices) prev[i] = (prev[i] - W).coerceAtLeast(0)
            }
            val n = minOf(2 * W - lookahead - at, srcEnd - srcAt)
            if (n == 0) return
            src.copyInto(win, at + lookahead, srcAt, srcAt + n)
            srcAt += n; lookahead += n
            if (lookahead >= MIN_MATCH) { insH = win[at].toInt() and 0xff; hash(win[at + 1]) }
        } while (lookahead < MIN_LOOKAHEAD && srcAt < srcEnd)
    }

    private fun run(last: Boolean) {
        while (true) {
            if (lookahead < MIN_LOOKAHEAD) {
                fill()
                if (lookahead < MIN_LOOKAHEAD && !last) return
                if (lookahead == 0) break
            }
            val h = if (lookahead >= MIN_MATCH) insert(at) else 0
            prevLen = matchLen
            val prevMatch = matchStart
            matchLen = MIN_MATCH - 1
            if (h != 0 && prevLen < maxLazy && at - h <= MAX_DIST) {
                matchLen = longest(h)
                if (matchLen == MIN_MATCH && at - matchStart > TOO_FAR) matchLen = MIN_MATCH - 1
            }
            if (prevLen >= MIN_MATCH && matchLen <= prevLen) {
                val maxInsert = at + lookahead - MIN_MATCH
                val full = tally(at - 1 - prevMatch, prevLen - MIN_MATCH)
                lookahead -= prevLen - 1
                prevLen -= 2
                do { if (++at <= maxInsert) insert(at) } while (--prevLen != 0)
                pending = false; matchLen = MIN_MATCH - 1; at++
                if (full) flush(false)
            } else {
                if (pending && tally(0, win[at - 1].toInt() and 0xff)) flush(false)
                pending = true; at++; lookahead--
            }
        }
        if (pending) { tally(0, win[at - 1].toInt() and 0xff); pending = false }
        flush(true)
    }

    private fun longest(first: Int): Int {
        val w = win
        val scan = at
        var cur = first
        var chain = if (prevLen >= good) maxChain shr 2 else maxChain
        var best = prevLen
        val enough = minOf(nice, lookahead)
        val limit = if (at > MAX_DIST) at - MAX_DIST else 0
        var end1 = w[scan + best - 1]; var end = w[scan + best]
        do {
            if (w[cur + best] == end && w[cur + best - 1] == end1 && w[cur] == w[scan] && w[cur + 1] == w[scan + 1]) {
                var n = 2
                while (n < MAX_MATCH && w[scan + n] == w[cur + n]) n++
                if (n > best) {
                    matchStart = cur; best = n
                    if (n >= enough) break
                    end1 = w[scan + best - 1]; end = w[scan + best]
                }
            }
            cur = prev[cur and (W - 1)]
        } while (cur > limit && --chain != 0)
        return minOf(best, lookahead)
    }

    // ---------- 哈夫曼编码（trees.c） ----------

    /** 一棵树：freq 用完后 code / len 才有意义；[extra] 从 [base] 号起每个符号另带的位数 */
    private class Tree(val size: Int, val stat: IntArray?, val extra: IntArray, val base: Int, val maxLen: Int) {
        val freq = IntArray(HEAP); val dad = IntArray(HEAP); val len = IntArray(HEAP); val code = IntArray(size)
        var max = 0
    }

    private val lit = Tree(L_CODES, STATIC_LEN, EXTRA_LEN, 257, 15)
    private val dist = Tree(D_CODES, IntArray(D_CODES) { 5 }, EXTRA_DIST, 0, 15)
    private val bl = Tree(BL_CODES, null, EXTRA_BL, 0, 7)
    private val symDist = IntArray(LIT_BUF); private val symLen = IntArray(LIT_BUF)
    private var syms = 0
    private var optLen = 0L; private var staticLen = 0L
    private val heap = IntArray(HEAP); private var heapLen = 0; private var heapMax = 0
    private val depth = IntArray(HEAP)

    init { reset() }

    private fun reset() {
        lit.freq.fill(0); dist.freq.fill(0); bl.freq.fill(0)
        lit.freq[END] = 1
        optLen = 0; staticLen = 0; syms = 0
    }

    /** 记一个符号；[d] 是 0 表示字面量。返回 true 表示这一块满了 */
    private fun tally(d: Int, lc: Int): Boolean {
        symDist[syms] = d; symLen[syms++] = lc
        if (d == 0) lit.freq[lc]++ else { lit.freq[LEN_CODE[lc] + 257]++; dist.freq[distCode(d - 1)]++ }
        return syms == LIT_BUF - 1
    }

    private fun flush(last: Boolean) {
        val stored = at - blockStart
        build(lit); build(dist)
        val blMax = buildBl()
        val fixed = (staticLen + 10) shr 3
        val opt = minOf((optLen + 10) shr 3, fixed)
        val end = if (last) 1 else 0
        when {
            stored + 4 <= opt && blockStart >= 0 -> {
                bits(end, 3); align()
                bits(stored, 16); bits(stored.inv() and 0xffff, 16)
                for (i in blockStart until at) bits(win[i].toInt() and 0xff, 8)
            }
            fixed == opt -> { bits(2 + end, 3); body(STATIC_CODE, STATIC_LEN, STATIC_DCODE, dist.stat!!) }
            else -> {
                bits(4 + end, 3)
                bits(lit.max + 1 - 257, 5); bits(dist.max, 5); bits(blMax + 1 - 4, 4)
                for (i in 0..blMax) bits(bl.len[BL_ORDER[i]], 3)
                walk(lit, true); walk(dist, true)
                body(lit.code, lit.len, dist.code, dist.len)
            }
        }
        reset()
        blockStart = at
        if (last) align()
    }

    private fun body(lc: IntArray, ll: IntArray, dc: IntArray, dl: IntArray) {
        for (i in 0 until syms) {
            val d = symDist[i]; val n = symLen[i]
            if (d == 0) { bits(lc[n], ll[n]); continue }
            val c = LEN_CODE[n]
            bits(lc[c + 257], ll[c + 257])
            if (EXTRA_LEN[c] != 0) bits(n - BASE_LEN[c], EXTRA_LEN[c])
            val k = distCode(d - 1)
            bits(dc[k], dl[k])
            if (EXTRA_DIST[k] != 0) bits(d - 1 - BASE_DIST[k], EXTRA_DIST[k])
        }
        bits(lc[END], ll[END])
    }

    private fun smaller(f: IntArray, n: Int, m: Int) = f[n] < f[m] || (f[n] == f[m] && depth[n] <= depth[m])

    private fun down(f: IntArray, start: Int) {
        var k = start
        val v = heap[k]
        var j = k shl 1
        while (j <= heapLen) {
            if (j < heapLen && smaller(f, heap[j + 1], heap[j])) j++
            if (smaller(f, v, heap[j])) break
            heap[k] = heap[j]; k = j; j = j shl 1
        }
        heap[k] = v
    }

    private fun build(t: Tree) {
        val f = t.freq
        var max = -1
        heapLen = 0; heapMax = HEAP
        for (n in 0 until t.size) if (f[n] != 0) { heap[++heapLen] = n; max = n; depth[n] = 0 } else t.len[n] = 0
        while (heapLen < 2) {
            val n = if (max < 2) ++max else 0
            heap[++heapLen] = n
            f[n] = 1; depth[n] = 0; optLen--
            if (t.stat != null) staticLen -= t.stat[n]
        }
        t.max = max
        for (n in heapLen / 2 downTo 1) down(f, n)
        var node = t.size
        do {
            val n = heap[1]
            heap[1] = heap[heapLen--]
            down(f, 1)
            val m = heap[1]
            heap[--heapMax] = n; heap[--heapMax] = m
            f[node] = f[n] + f[m]
            depth[node] = maxOf(depth[n], depth[m]) + 1
            t.dad[n] = node; t.dad[m] = node
            heap[1] = node++
            down(f, 1)
        } while (heapLen >= 2)
        heap[--heapMax] = heap[1]
        lengths(t)
        codes(t.len, t.code, max)
    }

    private val blCount = IntArray(16)

    private fun lengths(t: Tree) {
        blCount.fill(0)
        t.len[heap[heapMax]] = 0
        var overflow = 0
        for (h in heapMax + 1 until HEAP) {
            val n = heap[h]
            var b = t.len[t.dad[n]] + 1
            if (b > t.maxLen) { b = t.maxLen; overflow++ }
            t.len[n] = b
            if (n > t.max) continue
            blCount[b]++
            val x = if (n >= t.base) t.extra[n - t.base] else 0
            optLen += t.freq[n].toLong() * (b + x)
            if (t.stat != null) staticLen += t.freq[n].toLong() * (t.stat[n] + x)
        }
        if (overflow == 0) return
        do {
            var b = t.maxLen - 1
            while (blCount[b] == 0) b--
            blCount[b]--; blCount[b + 1] += 2; blCount[t.maxLen]--
            overflow -= 2
        } while (overflow > 0)
        var h = HEAP
        for (b in t.maxLen downTo 1) {
            var n = blCount[b]
            while (n != 0) {
                val m = heap[--h]
                if (m > t.max) continue
                if (t.len[m] != b) { optLen += (b - t.len[m]).toLong() * t.freq[m]; t.len[m] = b }
                n--
            }
        }
    }

    private fun buildBl(): Int {
        walk(lit, false); walk(dist, false)
        build(bl)
        var max = BL_CODES - 1
        while (max >= 3 && bl.len[BL_ORDER[max]] == 0) max--
        optLen += 3L * (max + 1) + 14
        return max
    }

    /** 码长表本身再压一遍：[send] 是 false 时只数每种码出现几次（scan_tree），true 时写出去（send_tree） */
    private fun walk(t: Tree, send: Boolean) {
        val put = { c: Int, extra: Int, n: Int -> if (send) { bits(bl.code[c], bl.len[c]); if (n > 0) bits(extra, n) } else bl.freq[c]++ }
        var last = -1
        var count = 0
        var next = t.len[0]
        var most = if (next == 0) 138 else 7
        var least = if (next == 0) 3 else 4
        for (n in 0..t.max) {
            val cur = next
            next = if (n == t.max) -1 else t.len[n + 1]
            if (++count < most && cur == next) continue
            when {
                count < least -> repeat(count) { put(cur, 0, 0) }
                cur != 0 -> { if (cur != last) { put(cur, 0, 0); count-- }; put(16, count - 3, 2) }
                count <= 10 -> put(17, count - 3, 3)
                else -> put(18, count - 11, 7)
            }
            count = 0; last = cur
            most = if (next == 0) 138 else if (cur == next) 6 else 7
            least = if (next == 0 || cur == next) 3 else 4
        }
    }

    // ---------- 按位输出 ----------

    private val out = ByteArray(16 * 1024)
    private var outLen = 0
    private var bitBuf = 0L
    private var bitCount = 0

    private fun bits(v: Int, n: Int) {
        bitBuf = bitBuf or (v.toLong() shl bitCount)
        bitCount += n
        while (bitCount >= 8) { put(bitBuf.toByte()); bitBuf = bitBuf ushr 8; bitCount -= 8 }
    }

    private fun align() { if (bitCount > 0) { put(bitBuf.toByte()); bitBuf = 0; bitCount = 0 } }
    private fun put(b: Byte) { if (outLen == out.size) drain(); out[outLen++] = b }
    private fun drain() { if (outLen > 0) sink(out, outLen); outLen = 0 }

    companion object {
        val LEVELS = 4..9
        /** 每一级：good_length、max_lazy、nice_length、max_chain */
        private val CONFIG = arrayOf(
            intArrayOf(4, 4, 16, 16), intArrayOf(8, 16, 32, 32), intArrayOf(8, 16, 128, 128),
            intArrayOf(8, 32, 128, 256), intArrayOf(32, 128, 258, 1024), intArrayOf(32, 258, 258, 4096),
        )
        private const val W = 32 * 1024
        private const val HASH = 32 * 1024
        private const val MIN_MATCH = 3
        private const val MAX_MATCH = 258
        private const val MIN_LOOKAHEAD = MAX_MATCH + MIN_MATCH + 1
        private const val MAX_DIST = W - MIN_LOOKAHEAD
        private const val TOO_FAR = 4096
        private const val LIT_BUF = 16 * 1024
        private const val L_CODES = 286
        private const val D_CODES = 30
        private const val BL_CODES = 19
        private const val HEAP = 2 * L_CODES + 1
        private const val END = 256

        private val EXTRA_LEN = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
        private val EXTRA_DIST = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
        private val EXTRA_BL = IntArray(BL_CODES).also { it[16] = 2; it[17] = 3; it[18] = 7 }
        private val BL_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

        private val BASE_LEN = IntArray(29)
        private val LEN_CODE = IntArray(256)
        private val BASE_DIST = IntArray(D_CODES)
        private val DIST_CODE = IntArray(512)

        init {
            var n = 0
            for (c in 0 until 28) { BASE_LEN[c] = n; repeat(1 shl EXTRA_LEN[c]) { LEN_CODE[n++] = c } }
            LEN_CODE[255] = 28
            var d = 0
            for (c in 0 until 16) { BASE_DIST[c] = d; repeat(1 shl EXTRA_DIST[c]) { DIST_CODE[d++] = c } }
            d = d shr 7
            for (c in 16 until D_CODES) { BASE_DIST[c] = d shl 7; repeat(1 shl (EXTRA_DIST[c] - 7)) { DIST_CODE[256 + d++] = c } }
        }

        private fun distCode(d: Int) = if (d < 256) DIST_CODE[d] else DIST_CODE[256 + (d ushr 7)]

        private val STATIC_LEN = IntArray(L_CODES + 2) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 }
        private val STATIC_CODE = IntArray(L_CODES + 2).also { codes(STATIC_LEN, it, L_CODES + 1) }
        private val STATIC_DCODE = IntArray(D_CODES).also { codes(IntArray(D_CODES) { 5 }, it, D_CODES - 1) }

        private fun codes(len: IntArray, code: IntArray, max: Int) {
            val count = IntArray(16)
            for (n in 0..max) if (len[n] != 0) count[len[n]]++
            val next = IntArray(16)
            var c = 0
            for (b in 1..15) { c = (c + count[b - 1]) shl 1; next[b] = c }
            for (n in 0..max) if (len[n] != 0) code[n] = Integer.reverse(next[len[n]]++) ushr (32 - len[n])
        }
    }
}
