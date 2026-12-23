@file:Suppress("FunctionName", "ktlint:standard:function-naming")

package cc.catsuki.nekoplay

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference

/**
 * Windows 读音乐 CD：用光驱自带的 IOCTL（不用装别的软件）。
 * - 有哪些光驱：GetLogicalDrives + GetDriveType = 光驱
 * - 有没有盘：IOCTL_STORAGE_CHECK_VERIFY2（不让光驱转起来）
 * - 目录：IOCTL_CDROM_READ_TOC；CD-Text：IOCTL_CDROM_READ_TOC_EX（格式 5）
 * - 读音频：IOCTL_CDROM_RAW_READ（CDDA 模式，每扇区 2352 字节）
 */
internal object CdWin {
    private interface K32 : Library {
        fun GetLogicalDrives(): Int
        fun GetDriveTypeW(root: WString): Int
        fun CreateFileW(name: WString, access: Int, share: Int, sec: Pointer?, disposition: Int, flags: Int, template: Pointer?): Pointer?
        fun DeviceIoControl(h: Pointer, code: Int, inBuf: Pointer?, inSize: Int, outBuf: Pointer?, outSize: Int, returned: IntByReference, overlapped: Pointer?): Boolean
        fun CloseHandle(h: Pointer): Boolean
    }

    private val k by lazy { runCatching { Native.load("kernel32", K32::class.java) }.getOrNull() }
    private const val DRIVE_CDROM = 5
    private const val GENERIC_READ = 0x80000000.toInt()
    private const val SHARE_RW = 3
    private const val OPEN_EXISTING = 3
    private const val IOCTL_STORAGE_CHECK_VERIFY2 = 0x2D0800
    private const val IOCTL_STORAGE_EJECT_MEDIA = 0x2D4808
    private const val IOCTL_CDROM_READ_TOC = 0x24000
    private const val IOCTL_CDROM_READ_TOC_EX = 0x24054
    private const val IOCTL_CDROM_RAW_READ = 0x2403E
    private const val CDDA = 2

    fun drives(): List<String> {
        val k = k ?: return emptyList()
        val mask = k.GetLogicalDrives()
        return ('A'..'Z').filterIndexed { i, _ -> mask and (1 shl i) != 0 }.map { "$it:" }.filter { k.GetDriveTypeW(WString("$it\\")) == DRIVE_CDROM }
    }

    private fun open(drive: String, access: Int = GENERIC_READ): Pointer? {
        val h = k?.CreateFileW(WString("\\\\.\\$drive"), access, SHARE_RW, null, OPEN_EXISTING, 0, null) ?: return null
        return h.takeIf { Pointer.nativeValue(it) != -1L && Pointer.nativeValue(it) != 0L }
    }

    private inline fun <T> withHandle(drive: String, access: Int = GENERIC_READ, f: (Pointer) -> T): T? {
        val h = open(drive, access) ?: return null
        try { return f(h) } finally { k?.CloseHandle(h) }
    }

    private fun ioctl(h: Pointer, code: Int, input: Memory?, out: Memory?): Int? {
        val n = IntByReference()
        return if (k!!.DeviceIoControl(h, code, input, input?.size()?.toInt() ?: 0, out, out?.size()?.toInt() ?: 0, n, null)) n.value else null
    }

    /** 光驱里有没有盘（不让光驱转起来） */
    fun present(drive: String): Boolean = (withHandle(drive, 0) { h -> ioctl(h, IOCTL_STORAGE_CHECK_VERIFY2, null, null) } != null).also { if (!it) drop(drive) }

    fun read(drive: String): CdDisc? = withHandle(drive) { h ->
        val out = Memory(804).apply { clear() }
        ioctl(h, IOCTL_CDROM_READ_TOC, null, out) ?: return@withHandle null
        val toc = parseToc(out.getByteArray(0, 804)) ?: return@withHandle null
        CdDisc(drive, toc, runCatching { cdText(h) }.getOrNull())
    }

    /** CDROM_TOC：4 字节头（长度、首轨、末轨）+ 每轨 8 字节（控制位、轨号、MSF 地址），末尾一条是导出区 0xAA */
    internal fun parseToc(b: ByteArray): CdToc? {
        val first = b[2].toInt() and 0xff; val last = b[3].toInt() and 0xff
        if (first !in 1..99 || last !in first..99) return null
        fun entry(i: Int): Pair<Int, Int> {
            val o = 4 + i * 8
            val m = b[o + 5].toInt() and 0xff; val s = b[o + 6].toInt() and 0xff; val f = b[o + 7].toInt() and 0xff
            return (b[o + 1].toInt() and 0x0f) to (m * 60 + s) * 75 + f - CdToc.LEAD_IN
        }
        val n = last - first + 1
        val es = (0..n).map(::entry)
        val data = (0 until n).filter { es[it].first and 0x04 != 0 }.map { first + it }.toSet()
        val toc = CdToc(first, last, es.take(n).map { it.second }, es[n].second, data)
        return toc.takeIf { it.audio.isNotEmpty() }
    }

    private fun cdText(h: Pointer): CdText? {
        val input = Memory(4).apply { clear(); setByte(0, 5) }
        val out = Memory(4 + 18 * 2048).apply { clear() }
        val n = ioctl(h, IOCTL_CDROM_READ_TOC_EX, input, out) ?: return null
        if (n <= 4) return null
        return CdTextParse.parse(out.getByteArray(4, n - 4))
    }

    /** 读一段扇区：RAW_READ_INFO 的偏移按 2048 字节一扇区算 */
    private fun raw(h: Pointer, lba: Int, count: Int, buf: ByteArray): Boolean {
        val info = Memory(16).apply { setLong(0, lba.toLong() * 2048); setInt(8, count); setInt(12, CDDA) }
        val out = Memory(count.toLong() * CdToc.SECTOR_BYTES)
        val n = ioctl(h, IOCTL_CDROM_RAW_READ, info, out) ?: return false
        if (n < count * CdToc.SECTOR_BYTES) return false
        out.read(0, buf, 0, count * CdToc.SECTOR_BYTES)
        return true
    }

    /** 读盘用的句柄：每个光驱开一个一直复用，读失败、盘被取出、弹出时关掉 */
    private val handles = HashMap<String, Pointer>()

    private fun drop(drive: String) = synchronized(handles) { handles.remove(drive)?.let { k?.CloseHandle(it) } }

    /** 一条音轨的 PCM */
    fun pcm(drive: String, start: Int, sectors: Int): CdPcm = object : SectorPcm(start, sectors) {
        override fun sectors(lba: Int, count: Int, buf: ByteArray): Boolean = synchronized(handles) {
            val h = handles[drive] ?: open(drive)?.also { handles[drive] = it } ?: return false
            raw(h, lba, count, buf).also { ok -> if (!ok) drop(drive) }
        }
    }

    fun eject(drive: String): Boolean = drop(drive).let { withHandle(drive) { h -> ioctl(h, IOCTL_STORAGE_EJECT_MEDIA, null, null) != null } == true }
}
