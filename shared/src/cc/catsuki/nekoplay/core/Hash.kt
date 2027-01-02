package cc.catsuki.nekoplay

/** 纯 Kotlin 的 MD5（iOS 也能用），插件的 nk.md5 走这里 */
object Hash {
    private val S = intArrayOf(7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21)
    private val K = IntArray(64) { (kotlin.math.abs(kotlin.math.sin((it + 1).toDouble())) * 4294967296.0).toLong().toInt() }
    fun md5(s: String): String = md5(s.encodeToByteArray())
    fun md5(input: ByteArray): String {
        val bitLen = input.size.toLong() * 8
        val padLen = ((56 - (input.size + 1) % 64) + 64) % 64
        val msg = ByteArray(input.size + 1 + padLen + 8)
        input.copyInto(msg); msg[input.size] = 0x80.toByte()
        for (i in 0 until 8) msg[msg.size - 8 + i] = (bitLen ushr (8 * i)).toByte()
        return State().apply { blocks(msg, msg.size) }.hex()
    }

    /** 整个文件的 MD5：一块一块读，不把文件放进内存 */
    fun md5(file: java.io.File): String {
        val st = State(); val buf = ByteArray(64 * 1024); var total = 0L; var have = 0
        file.inputStream().use { ins ->
            while (true) {
                val n = ins.read(buf, have, buf.size - have); if (n < 0) break
                have += n; total += n
                val full = have / 64 * 64
                st.blocks(buf, full)
                buf.copyInto(buf, 0, full, have); have -= full
            }
        }
        // 结尾：1 位 + 补零 + 总位数，凑成 64 的倍数
        val tail = ByteArray(if (have < 56) 64 else 128)
        buf.copyInto(tail, 0, 0, have); tail[have] = 0x80.toByte()
        for (i in 0 until 8) tail[tail.size - 8 + i] = ((total * 8) ushr (8 * i)).toByte()
        return st.apply { blocks(tail, tail.size) }.hex()
    }

    private class State {
      private var a0 = 0x67452301; private var b0 = 0xefcdab89.toInt(); private var c0 = 0x98badcfe.toInt(); private var d0 = 0x10325476
      private val m = IntArray(16)
      /** 吃掉 msg 开头 [size] 个字节，要是 64 的倍数 */
      fun blocks(msg: ByteArray, size: Int) {
        for (off in 0 until size step 64) {
            for (i in 0 until 16) m[i] = (msg[off + i * 4].toInt() and 0xff) or ((msg[off + i * 4 + 1].toInt() and 0xff) shl 8) or ((msg[off + i * 4 + 2].toInt() and 0xff) shl 16) or ((msg[off +
                i * 4 + 3].toInt() and 0xff) shl 24)
            var a = a0; var b = b0; var c = c0; var d = d0
            for (i in 0 until 64) {
                var f: Int; val g: Int
                when (i / 16) {
                    0 -> { f = (b and c) or (b.inv() and d); g = i }
                    1 -> { f = (d and b) or (d.inv() and c); g = (5 * i + 1) % 16 }
                    2 -> { f = b xor c xor d; g = (3 * i + 5) % 16 }
                    else -> { f = c xor (b or d.inv()); g = (7 * i) % 16 }
                }
                f += a + K[i] + m[g]
                a = d; d = c; c = b
                b += (f shl S[i]) or (f ushr (32 - S[i]))
            }
            a0 += a; b0 += b; c0 += c; d0 += d
        }
      }
      fun hex(): String = buildString { for (v in intArrayOf(a0, b0, c0, d0)) for (i in 0 until 4) { val x = (v ushr (8 * i)) and 0xff; append("0123456789abcdef"[x shr 4])
      append("0123456789abcdef"[x and 15]) } }
    }
}

/**
 * 每个文件一把锁和一个「已落盘版本号」。
 * - 同一文件的原子写入共用「名字.tmp」，多个线程同时写会互相覆盖临时文件写出半截内容，所以在锁里排队
 * - 后台保存协程被取消时可能已经在写（文件 IO 打断不了），晚到的旧快照会盖掉新快照；
 *   带版本号写入时，比已落盘版本旧的直接丢弃
 */
private class FileSlot { var written = 0L }
private val fileSlots = HashMap<String, FileSlot>()
private var writeSeq = 0L

/** 取一个写入版本号：取号顺序就是数据新旧顺序，应在拍下要写的快照的同时取 */
fun nextWriteVersion(): Long = synchronized(fileSlots) { ++writeSeq }

private inline fun <R> java.io.File.withSlot(block: (FileSlot) -> R): R {
    val slot = synchronized(fileSlots) { fileSlots.getOrPut(absolutePath) { FileSlot() } }
    return synchronized(slot) { block(slot) }
}

/**
 * 用写好的临时文件原子地替换目标，成功返回 true。默认 renameTo：安卓、iOS、Linux / macOS 上就是原子替换。
 * Windows 上 renameTo 在目标已存在或正被别人打开时会失败（#49），桌面端换成 MoveFileEx 的实现（见 DesktopPlat）。
 */
var atomicReplace: (tmp: java.io.File, target: java.io.File) -> Boolean = { tmp, target -> tmp.renameTo(target) }

/** 写成功返回 true；目标一直被占着替换不了时返回 false，目标保持原来完整的内容 */
private fun java.io.File.writeAtomicLocked(text: String): Boolean {
    parentFile?.let { if (!it.exists()) it.mkdirs() }
    val tmp = java.io.File(parentFile, "$name.tmp")
    tmp.writeText(text)
    if (atomicReplace(tmp, this)) return true
    // 退路：先删再改名。删不掉（还被别人开着）就放弃这一次，不直接往目标里写，免得读的人看到半截
    if (exists() && !delete() && exists()) { tmp.delete(); return false }
    if (!tmp.renameTo(this)) { writeText(text); tmp.delete() }
    return true
}

/** 原子写入文本（先写同目录 .tmp 再替换目标，兼容 Desktop / Windows / Android / iOS，避免强杀截断损坏 JSON）；写成了就算作最新版本 */
fun java.io.File.writeTextAtomic(text: String) {
    val v = nextWriteVersion()
    withSlot { slot -> if (writeAtomicLocked(text)) slot.written = maxOf(slot.written, v) }
}

/** 只有 [version] 比这个文件上次落盘的版本新才写；返回是否写了 */
fun java.io.File.writeTextAtomicIfNewer(version: Long, text: String): Boolean = withSlot { slot ->
    if (version <= slot.written || !writeAtomicLocked(text)) false else { slot.written = version; true }
}

/** 删除文件并记为最新版本：之前排队中的写入不会再把它写回来 */
fun java.io.File.deleteAsLatest(): Boolean {
    val v = nextWriteVersion()
    return withSlot { slot -> slot.written = maxOf(slot.written, v); delete() || !exists() }
}
