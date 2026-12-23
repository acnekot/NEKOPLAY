package cc.catsuki.nekoplay

import java.io.File
import java.io.RandomAccessFile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * macOS 读音乐 CD：系统把音乐 CD 挂在 /Volumes/某个名字/ 下，每轨是一个「1 Audio Track.aiff」，
 * 目录在隐藏文件 .TOC.plist 里（「Format 0x02 TOC Data」是光驱原样给的完整 TOC）。
 * 播放时把 AIFF 里的大端 PCM 翻成小端，和 Windows / Linux 一样当 WAV 送给播放内核。
 */
internal object CdMac {
    /** 有光驱但没放盘时占位用的「光驱」 */
    const val EMPTY = "optical"

    private val hasDrive: Boolean by lazy {
        runCatching {
            val p = ProcessBuilder("drutil", "list").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText(); p.waitFor()
            out.contains("Vendor", true)
        }.getOrDefault(false)
    }

    private fun volumes(): List<File> = File("/Volumes").listFiles { f -> File(f, ".TOC.plist").isFile }.orEmpty().sortedBy { it.name }

    fun drives(): List<String> = volumes().map { it.path }.ifEmpty { if (hasDrive) listOf(EMPTY) else emptyList() }

    fun label(drive: String): String = if (drive == EMPTY) tr("光驱") else File(drive).name

    fun read(drive: String): CdDisc? {
        if (drive == EMPTY) return null
        val plist = runCatching { File(drive, ".TOC.plist").readText() }.getOrNull() ?: return null
        return parsePlist(plist)?.let { CdDisc(drive, it) }
    }

    /** 优先解析原样的完整 TOC；没有时退回字典里的「Start Block / Leadout Block」 */
    @OptIn(ExperimentalEncodingApi::class)
    internal fun parsePlist(xml: String): CdToc? {
        Regex("""<key>Format 0x02 TOC Data</key>\s*<data>([^<]*)</data>""").find(xml)?.groupValues?.get(1)?.let { b64 ->
            runCatching { fullToc(Base64.Mime.decode(b64.filterNot { it.isWhitespace() })) }.getOrNull()?.let { return it }
        }
        val starts = Regex("""<key>Start Block</key>\s*<integer>(\d+)</integer>""").findAll(xml).map { it.groupValues[1].toInt() }.toList()
        val nums = Regex("""<key>Point</key>\s*<integer>(\d+)</integer>""").findAll(xml).map { it.groupValues[1].toInt() }.toList()
        val datas = Regex("""<key>Data</key>\s*<(true|false)/>""").findAll(xml).map { it.groupValues[1] == "true" }.toList()
        val lead = Regex("""<key>Leadout Block</key>\s*<integer>(\d+)</integer>""").findAll(xml).map { it.groupValues[1].toInt() }.lastOrNull() ?: return null
        if (starts.isEmpty()) return null
        val first = nums.firstOrNull() ?: 1
        // 第一轨从 150 起时说明地址带着引导区，统一减掉
        val shift = if (starts.first() == CdToc.LEAD_IN) CdToc.LEAD_IN else 0
        val data = datas.withIndex().filter { it.value }.map { first + it.index }.toSet()
        return runCatching { CdToc(first, first + starts.size - 1, starts.map { it - shift }, lead - shift, data) }.getOrNull()?.takeIf { it.audio.isNotEmpty() }
    }

    /** 完整 TOC：4 字节头 + 每条 11 字节（区段、ADR/控制、TNO、POINT、时间、0、PMIN、PSEC、PFRAME） */
    internal fun fullToc(b: ByteArray): CdToc? {
        val starts = sortedMapOf<Int, Int>(); val data = HashSet<Int>(); var lead = -1
        var o = 4
        while (o + 11 <= b.size) {
            val ctrl = b[o + 1].toInt() and 0x0f
            val point = b[o + 3].toInt() and 0xff
            val lba = ((b[o + 8].toInt() and 0xff) * 60 + (b[o + 9].toInt() and 0xff)) * 75 + (b[o + 10].toInt() and 0xff) - CdToc.LEAD_IN
            // 多区段盘每个区段都有一条 A2，取最后一条（整张盘的结尾）
            when (point) {
                in 1..99 -> { starts[point] = lba; if (ctrl and 0x04 != 0) data += point }
                0xA2 -> lead = maxOf(lead, lba)
            }
            o += 11
        }
        if (starts.isEmpty() || lead < 0) return null
        val first = starts.firstKey(); val last = starts.lastKey()
        if ((first..last).any { it !in starts }) return null
        return CdToc(first, last, (first..last).map { starts.getValue(it) }, lead, data).takeIf { it.audio.isNotEmpty() }
    }

    /** 这一轨的 AIFF 文件：文件名以「轨号 + 空格」开头 */
    private fun file(drive: String, n: Int): File? = File(drive).listFiles { f -> f.name.startsWith("$n ") && f.extension.lowercase().startsWith("aif") }?.firstOrNull()

    fun pcm(drive: String, n: Int): CdPcm? {
        val f = file(drive, n) ?: return null
        RandomAccessFile(f, "r").use { r ->
            // FORM 头 12 字节，后面一块块找 SSND：块名 4 + 长度 4 + 偏移 4 + 块大小 4，之后才是声音
            var pos = 12L
            while (pos + 8 <= r.length()) {
                r.seek(pos)
                val id = ByteArray(4).also { r.readFully(it) }.decodeToString()
                val size = r.readInt().toLong() and 0xffffffffL
                if (id == "SSND") {
                    val offset = r.readInt().toLong() and 0xffffffffL
                    val dataAt = pos + 16 + offset
                    val len = (size - 8 - offset).coerceAtMost(r.length() - dataAt).coerceAtLeast(0) and 3L.inv()
                    return AiffPcm(f, dataAt, len)
                }
                pos += 8 + size + (size and 1)
            }
        }
        return null
    }

    private class AiffPcm(private val f: File, private val at: Long, override val bytes: Long) : CdPcm {
        override fun read(off: Long, buf: ByteArray, len: Int): Int {
            if (off >= bytes || len <= 0) return -1
            // 按两字节对齐读出来再翻字节序，从奇数字节开始要的时候去掉多读的那一个
            val start = off and 1L.inv()
            val skip = (off - start).toInt()
            val n = (minOf((len + skip + 1).toLong(), bytes - start).toInt()) and 1.inv()
            if (n <= skip) return -1
            val tmp = ByteArray(n)
            RandomAccessFile(f, "r").use { r -> r.seek(at + start); r.readFully(tmp) }
            for (i in 0 until n step 2) { val t = tmp[i]; tmp[i] = tmp[i + 1]; tmp[i + 1] = t }
            val out = minOf(len, n - skip)
            tmp.copyInto(buf, 0, skip, skip + out)
            return out
        }
    }

    fun eject(drive: String): Boolean = drive != EMPTY && runCatching {
        ProcessBuilder("diskutil", "eject", drive).redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)
}
