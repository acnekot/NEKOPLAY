package cc.catsuki.nekoplay

import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.DataFormatException
import java.util.zip.Inflater

internal class PatchError(msg: String) : IOException(msg)

/**
 * 增量更新：本机装着的安装包 + 增量包 → 发布的完整安装包，一个字节都不差，所以签名照样有效，不用在本机重新签。
 *
 * 安装包里的文件是压缩过的，改一行代码压缩后就面目全非，直接比省不了多少。所以先把有变化的文件解开再比（bsdiff），
 * 拼的时候解开旧的、套上差别、再压回去。压缩要和打包时一模一样，见 [ZlibDeflate]。增量包由 .github/scripts/patch.py 生成，格式也写在那里。
 *
 * 这里不管拼出来对不对，由调用的地方核对 SHA-256；坏的增量包只会抛异常或者拼错，不会写到 [apply] 给的两个文件以外。
 */
internal object UpdatePatch {
    private val MAGIC = "NKPATCH1".toByteArray()
    private const val HEAD = 8 + 16 + 64
    private const val SECTION = 8 + 8 + 1 + 4
    private const val CHUNK = 64 * 1024
    private const val MAX_META = 32 * 1024 * 1024
    /** 拼完还要给系统留一点空间 */
    private const val SPARE = 32L * 1024 * 1024

    /** 旧包里要解开的一段：前面隔着多少原样的字节、压缩后多长、解开多长 */
    private class Packed(val gap: Long, val size: Long, val raw: Long)
    /** 新包里要压回去的一段 */
    private class Repack(val gap: Long, val level: Int, val raw: Long)

    /**
     * @param baseSha [base] 的 SHA-256，要和增量包里写的对上
     * @param work 放解开后的旧包，用完就删
     * @param alive 隔一小段调一次，要取消时在里面抛异常
     */
    fun apply(base: File, baseSha: String, patch: File, out: File, work: File, alive: () -> Unit = {}, free: (File) -> Long = { it.usableSpace }) {
        val p = patch.readBytes()
        if (p.size < HEAD + 3 * SECTION || !p.copyOf(8).contentEquals(MAGIC)) throw PatchError("不是增量包")
        val oldSize = long(p, 8); val newSize = long(p, 16)
        if (base.length() != oldSize || Sha.hex(p.copyOfRange(24, 56)) != baseSha) throw PatchError("增量包和本机的版本对不上")
        var at = HEAD + 3 * SECTION
        val parts = (0 until 3).map { i ->
            val h = HEAD + i * SECTION
            val raw = long(p, h); val size = long(p, h + 8)
            if (size < 0 || size > p.size - at) throw PatchError("增量包不完整")
            if (i == 0 && raw > MAX_META) throw PatchError("增量包坏了")
            LzmaReader(p, at, at + size.toInt(), p[h + 16].toInt() and 0xff, int(p, h + 17), raw).also { at += size.toInt() } to raw
        }
        val meta = Meta(ByteArray(parts[0].second.toInt()).also { parts[0].first.read(it, 0, it.size) })
        val packed = List(meta.count()) { Packed(meta.num(), meta.num(), meta.num()) }
        val repack = List(meta.count()) { Repack(meta.num(), meta.num().toInt(), meta.num()) }
        val need = packed.sumOf { it.raw } + oldSize + newSize + SPARE
        val dir = out.absoluteFile.parentFile
        if (need < 0 || free(dir) < need) throw PatchError("空间不够拼装")
        try {
            unpack(base, packed, work, alive)
            RandomAccessFile(work, "r").use { old ->
                BufferedOutputStream(out.outputStream(), CHUNK).use { o -> join(old, meta, parts[1].first, parts[2].first, Builder(repack, newSize) { b, n -> o.write(b, 0, n) }, alive) }
            }
        } finally {
            work.delete()
        }
    }

    /** 旧包原样抄一遍，要解开的那几段换成解开后的 */
    private fun unpack(base: File, packed: List<Packed>, work: File, alive: () -> Unit) {
        val buf = ByteArray(CHUNK); val raw = ByteArray(CHUNK)
        base.inputStream().use { inp ->
            BufferedOutputStream(work.outputStream(), CHUNK).use { out ->
                fun feed(size: Long, each: (Int) -> Unit) {
                    var left = size
                    while (left > 0) {
                        alive()
                        val n = inp.read(buf, 0, minOf(left, CHUNK.toLong()).toInt())
                        if (n < 0) throw PatchError("增量包和本机的版本对不上")
                        each(n); left -= n
                    }
                }
                for (s in packed) {
                    feed(s.gap) { out.write(buf, 0, it) }
                    val z = Inflater(true)
                    try {
                        var got = 0L
                        feed(s.size) { n ->
                            z.setInput(buf, 0, n)
                            while (true) {
                                val k = z.inflate(raw)
                                if (k == 0) break
                                got += k
                                if (got > s.raw) throw PatchError("增量包和本机的版本对不上")
                                out.write(raw, 0, k)
                            }
                        }
                        if (got != s.raw) throw PatchError("增量包和本机的版本对不上")
                    } catch (e: DataFormatException) {
                        throw PatchError("增量包和本机的版本对不上")
                    } finally { z.end() }
                }
                while (true) { val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n) }
            }
        }
    }

    /** bsdiff 的拼法：一段「旧内容 + 差值」，一段全新的内容，再在旧内容里跳到下一处 */
    private fun join(old: RandomAccessFile, meta: Meta, diff: LzmaReader, extra: LzmaReader, out: Builder, alive: () -> Unit) {
        val oldLen = old.length()
        val a = ByteArray(CHUNK); val b = ByteArray(CHUNK)
        var pos = 0L
        repeat(meta.count()) {
            var add = meta.num(); var fresh = meta.num(); val seek = meta.signed()
            alive()
            while (add > 0) {
                val n = minOf(add, CHUNK.toLong()).toInt()
                diff.read(a, 0, n)
                if (pos < 0 || pos + n > oldLen) throw PatchError("增量包坏了")
                old.seek(pos); old.readFully(b, 0, n)
                for (i in 0 until n) a[i] = (a[i] + b[i]).toByte()
                out.write(a, n)
                pos += n; add -= n
            }
            while (fresh > 0) {
                val n = minOf(fresh, CHUNK.toLong()).toInt()
                extra.read(a, 0, n); out.write(a, n); fresh -= n
            }
            pos += seek
        }
        out.end()
    }

    /** 收到的是解开后的新包，该压的段压回去再写 */
    private class Builder(private val list: List<Repack>, private val size: Long, private val sink: (ByteArray, Int) -> Unit) {
        private var i = 0
        private var gap = list.firstOrNull()?.gap ?: Long.MAX_VALUE
        private var left = 0L
        private var z: ZlibDeflate? = null
        private var total = 0L

        private fun put(b: ByteArray, n: Int) {
            total += n
            if (total > size) throw PatchError("增量包坏了")
            sink(b, n)
        }

        fun write(b: ByteArray, n: Int) {
            var at = 0
            while (at < n) {
                val cur = z
                if (cur == null) {
                    val k = minOf(gap, (n - at).toLong()).toInt()
                    if (k > 0) { put(if (at == 0) b else b.copyOfRange(at, at + k), k); at += k; gap -= k }
                    if (gap == 0L) begin()
                } else {
                    val k = minOf(left, (n - at).toLong()).toInt()
                    cur.write(b, at, k); at += k; left -= k
                    if (left == 0L) { cur.finish(); z = null; i++; gap = list.getOrNull(i)?.gap ?: Long.MAX_VALUE; if (gap == 0L) begin() }
                }
            }
        }

        private fun begin() {
            val s = list[i]
            if (s.level !in ZlibDeflate.LEVELS || s.raw <= 0) throw PatchError("增量包坏了")
            z = ZlibDeflate(s.level, ::put); left = s.raw
        }

        fun end() { if (z != null || i < list.size || total != size) throw PatchError("拼出来的大小不对") }
    }

    private class Meta(private val b: ByteArray) {
        private var at = 0
        fun num(): Long {
            var v = 0L; var s = 0
            while (true) {
                if (at >= b.size || s > 56) throw PatchError("增量包坏了")
                val x = b[at++].toInt()
                v = v or ((x and 0x7f).toLong() shl s)
                if (x >= 0) return v
                s += 7
            }
        }
        fun signed(): Long { val v = num(); return (v ushr 1) xor -(v and 1) }
        fun count(): Int { val v = num(); if (v > b.size) throw PatchError("增量包坏了"); return v.toInt() }
    }

    private fun long(b: ByteArray, at: Int): Long { var v = 0L; for (i in 7 downTo 0) v = (v shl 8) or (b[at + i].toLong() and 0xff); return v }
    private fun int(b: ByteArray, at: Int): Int = (long(b, at) and 0xffffffffL).toInt()
}
