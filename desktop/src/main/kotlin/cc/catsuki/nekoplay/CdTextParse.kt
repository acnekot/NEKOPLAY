package cc.catsuki.nekoplay

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * CD-Text 解析：光驱给出一串 18 字节的包（类型、轨号、序号、块号/双字节标志、12 字节文字、校验）。
 * 同一类型的文字按顺序拼起来，以 0 分隔，依次属于第 n、n+1… 轨（第 0 轨是整张专辑）；文字是一个制表符时表示「同上一轨」。
 * 只读第 0 块（一般是英文或盘的主语言）。
 */
internal object CdTextParse {
    private const val TITLE = 0x80
    private const val PERFORMER = 0x81
    private const val BLOCK_INFO = 0x8F

    fun parse(b: ByteArray): CdText? {
        val packs = (0 until b.size / 18).map { b.copyOfRange(it * 18, it * 18 + 18) }.filter { (it[3].toInt() shr 4) and 7 == 0 }
        if (packs.isEmpty()) return null
        val code = packs.firstOrNull { it[0].toInt() and 0xff == BLOCK_INFO && it[1].toInt() and 0x7f == 0 }?.let { it[4].toInt() and 0xff } ?: 0
        val dbcc = packs.any { it[3].toInt() and 0x80 != 0 }
        fun field(type: Int): Map<Int, String> {
            val ps = packs.filter { it[0].toInt() and 0xff == type }
            if (ps.isEmpty()) return emptyMap()
            val raw = ps.flatMap { it.copyOfRange(4, 16).toList() }.toByteArray()
            val parts = split(raw, dbcc)
            var tn = ps.first()[1].toInt() and 0x7f
            val out = LinkedHashMap<Int, String>()
            var prev = ""
            for (p in parts) {
                if (tn > 99) break
                val tab = p.isNotEmpty() && p[0] == 9.toByte() && (p.size == 1 || (dbcc && p.size == 2))
                val s = if (tab) prev else decode(p, code, dbcc)
                out[tn] = s; prev = s; tn++
            }
            return out
        }
        val titles = field(TITLE); val perf = field(PERFORMER)
        val t = CdText(titles[0].orEmpty(), perf[0].orEmpty(), titles - 0, perf - 0)
        return t.takeIf { !it.empty }
    }

    /** 按 0（双字节时是两个 0）切开；最后一段没有结尾的 0 时丢掉（被截断了） */
    private fun split(raw: ByteArray, dbcc: Boolean): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        val step = if (dbcc) 2 else 1
        var from = 0; var i = 0
        while (i + step - 1 < raw.size) {
            val end = if (dbcc) raw[i] == 0.toByte() && raw[i + 1] == 0.toByte() else raw[i] == 0.toByte()
            if (end) { out += raw.copyOfRange(from, i); from = i + step }
            i += step
        }
        return out
    }

    private fun strict(bytes: ByteArray, cs: String): String? = runCatching {
        Charset.forName(cs).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()

    private fun cjk(c: Char) = c.code < 0x80 || c in '\u3000'..'\u303f' || c in '\u3400'..'\u9fff' || c in '\uff00'..'\uffef' || c in '\u2000'..'\u206f'

    /**
     * 字符集：0x80 日文（Shift-JIS）、0x81 韩文、0x82 中文；标成 0（ISO-8859-1）的盘里也常有直接写 GBK 的华语唱片，
     * 能按 GBK 解成全是中文的就按 GBK，否则按西文解。
     */
    internal fun decode(p: ByteArray, code: Int, dbcc: Boolean): String {
        val s = when (code) {
            0x80 -> strict(p, "Shift_JIS")
            0x81 -> strict(p, "EUC-KR")
            0x82 -> strict(p, "GBK")
            else -> null
        } ?: if (dbcc) strict(p, "Shift_JIS") else null
        if (s != null) return s.trim()
        if (p.all { it >= 0 }) return String(p, Charsets.US_ASCII).trim()
        strict(p, "UTF-8")?.let { return it.trim() }
        strict(p, "GBK")?.takeIf { g -> g.all(::cjk) }?.let { return it.trim() }
        strict(p, "Big5")?.takeIf { g -> g.all(::cjk) }?.let { return it.trim() }
        return String(p, Charsets.ISO_8859_1).trim()
    }
}
