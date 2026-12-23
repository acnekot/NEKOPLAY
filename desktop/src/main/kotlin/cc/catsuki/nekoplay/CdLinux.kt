package cc.catsuki.nekoplay

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.io.File

/**
 * Linux 读音乐 CD：内核 cdrom 驱动的 ioctl（/dev/sr0 这类设备，用户一般在 cdrom 组里，不用 root）。
 * 目录用 CDROMREADTOCHDR / CDROMREADTOCENTRY，音频用 CDROMREADAUDIO（一次最多 75 帧）。
 */
internal object CdLinux {
    private interface LibC : Library {
        fun open(path: String, flags: Int): Int
        fun close(fd: Int): Int
        fun ioctl(fd: Int, request: NativeLong, arg: Pointer?): Int
        fun ioctl(fd: Int, request: NativeLong, arg: Long): Int
    }

    private val c by lazy { runCatching { Native.load("c", LibC::class.java) }.getOrNull() }
    private const val O_NONBLOCK = 0x800
    private const val READTOCHDR = 0x5305L
    private const val READTOCENTRY = 0x5306L
    private const val EJECT = 0x5309L
    private const val READAUDIO = 0x530eL
    private const val DRIVE_STATUS = 0x5326L
    private const val DISC_OK = 4
    private const val LBA = 1
    private const val LEADOUT = 0xAA

    fun drives(): List<String> = File("/dev").listFiles { f -> f.name.matches(Regex("sr\\d+")) }.orEmpty().map { it.path }.sorted()

    private inline fun <T> withFd(dev: String, f: (Int) -> T): T? {
        val c = c ?: return null
        val fd = c.open(dev, O_NONBLOCK)
        if (fd < 0) return null
        try { return f(fd) } finally { c.close(fd) }
    }

    fun present(dev: String): Boolean = withFd(dev) { fd -> c!!.ioctl(fd, NativeLong(DRIVE_STATUS), Int.MAX_VALUE.toLong()) == DISC_OK } == true

    fun read(dev: String): CdDisc? = withFd(dev) { fd ->
        val c = c!!
        val hdr = Memory(2).apply { clear() }
        if (c.ioctl(fd, NativeLong(READTOCHDR), hdr) != 0) return@withFd null
        val first = hdr.getByte(0).toInt() and 0xff; val last = hdr.getByte(1).toInt() and 0xff
        if (first !in 1..99 || last !in first..99) return@withFd null
        fun entry(track: Int): Pair<Int, Int>? {
            val e = Memory(12).apply { clear(); setByte(0, track.toByte()); setByte(2, LBA.toByte()) }
            if (c.ioctl(fd, NativeLong(READTOCENTRY), e) != 0) return null
            return ((e.getByte(1).toInt() shr 4) and 0x0f) to e.getInt(4)
        }
        val es = (first..last).map { entry(it) ?: return@withFd null }
        val lead = entry(LEADOUT) ?: return@withFd null
        val data = es.indices.filter { es[it].first and 0x04 != 0 }.map { first + it }.toSet()
        CdToc(first, last, es.map { it.second }, lead.second, data).takeIf { it.audio.isNotEmpty() }?.let { CdDisc(dev, it) }
    }

    private val fds = HashMap<String, Int>()

    private fun drop(dev: String) = synchronized(fds) { fds.remove(dev)?.let { c?.close(it) } }

    fun pcm(dev: String, start: Int, sectors: Int): CdPcm = object : SectorPcm(start, sectors) {
        override fun sectors(lba: Int, count: Int, buf: ByteArray): Boolean = synchronized(fds) {
            val c = c ?: return false
            val fd = fds[dev] ?: c.open(dev, O_NONBLOCK).takeIf { it >= 0 }?.also { fds[dev] = it } ?: return false
            val out = Memory(count.toLong() * CdToc.SECTOR_BYTES)
            val req = Memory(24).apply { clear(); setInt(0, lba); setByte(4, LBA.toByte()); setInt(8, count); setPointer(16, out) }
            if (c.ioctl(fd, NativeLong(READAUDIO), req) != 0) { drop(dev); return false }
            out.read(0, buf, 0, count * CdToc.SECTOR_BYTES)
            true
        }
    }

    fun eject(dev: String): Boolean { drop(dev); return withFd(dev) { fd -> c!!.ioctl(fd, NativeLong(EJECT), 0L) == 0 } == true }
}
