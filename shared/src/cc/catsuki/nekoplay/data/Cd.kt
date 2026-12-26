package cc.catsuki.nekoplay

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 一张 CD 的目录（TOC）。
 * - [starts]：第 [first] 到 [last] 轨各自的起始扇区（LBA，从 0 算，不含盘头 150 扇区的引导区）
 * - [leadout]：整张盘的结束扇区（导出区起点）
 * - [data]：数据轨的轨号（增强型 CD 末尾的电脑数据、混合模式 CD 开头的数据轨），不能当音乐放
 */
data class CdToc(val first: Int, val last: Int, val starts: List<Int>, val leadout: Int, val data: Set<Int> = emptySet()) {
    init { require(first in 1..99 && last in first..99 && starts.size == last - first + 1) { "TOC 不完整" } }

    fun start(n: Int): Int = starts[n - first]

    /** 能放的音乐轨 */
    val audio: List<Int> get() = (first..last).filter { it !in data }

    /** 最后一条音乐轨 */
    val lastAudio: Int get() = audio.lastOrNull() ?: last

    /** 一轨的结束扇区：下一轨是数据轨时，前面还隔着 11400 扇区（2.5 分钟）的多区段间隔 */
    fun end(n: Int): Int {
        val next = n + 1
        return when {
            next > last -> leadout
            next in data -> start(next) - GAP
            else -> start(next)
        }
    }

    fun sectors(n: Int): Int = (end(n) - start(n)).coerceAtLeast(0)
    fun durationMs(n: Int): Long = sectors(n) * 1000L / SECTORS_PER_SEC

    /** 音乐部分的结束扇区（算 MusicBrainz 光盘 ID 用） */
    val audioLeadout: Int get() = end(lastAudio)

    companion object {
        const val GAP = 11400
        const val SECTORS_PER_SEC = 75
        /** 一个音频扇区：16 位立体声 44.1kHz，1/75 秒 */
        const val SECTOR_BYTES = 2352
        /** 盘头引导区的扇区数：MusicBrainz 和 CDDB 的偏移都要加上它 */
        const val LEAD_IN = 150
    }
}

/** CD-Text：刻在盘里的专辑名、歌手和每轨歌名（键是轨号） */
data class CdText(val album: String = "", val artist: String = "", val titles: Map<Int, String> = emptyMap(), val performers: Map<Int, String> = emptyMap()) {
    val empty get() = album.isBlank() && artist.isBlank() && titles.values.all { it.isBlank() }
}

/** 光驱里的一张音乐 CD：[drive] 是盘符（Windows「E:」）、设备（Linux「/dev/sr0」）或挂载目录（macOS） */
data class CdDisc(val drive: String, val toc: CdToc, val text: CdText? = null)

/** 平台的光驱读取：电脑版有，手机为 null */
interface CdHost {
    /** 本机的光驱（盘符 / 设备名），没有光驱时为空 */
    fun drives(): List<String>

    /** 光驱里的音乐 CD；没放盘、放的不是音乐 CD 时返回 null（阻塞，放后台线程调） */
    fun read(drive: String): CdDisc?

    /** 这一轨的播放地址（本机的地址，读到哪儿取到哪儿，拖进度条时按需读盘） */
    fun url(drive: String, track: Int): String?

    /** 光驱的显示名（「E:」「/dev/sr0」） */
    fun label(drive: String): String = drive

    /** 能不能用软件弹出光盘 */
    val canEject: Boolean get() = false

    /** 弹出光盘；弹不出来返回 false */
    fun eject(drive: String): Boolean = false
}

/** MusicBrainz 光盘 ID 和查询用的 TOC 串 */
object CdId {
    private fun hex(v: Int, w: Int) = v.toString(16).uppercase().padStart(w, '0')

    /** 算法见 https://musicbrainz.org/doc/Disc_ID_Calculation：SHA-1 后做 URL 安全的 Base64（+ / = 换成 . _ -） */
    @OptIn(ExperimentalEncodingApi::class)
    fun musicBrainz(t: CdToc): String {
        val la = t.lastAudio
        val sb = StringBuilder(hex(t.first, 2)).append(hex(la, 2)).append(hex(t.audioLeadout + CdToc.LEAD_IN, 8))
        for (i in 1..99) sb.append(hex(if (i in t.first..la) t.start(i) + CdToc.LEAD_IN else 0, 8))
        return Base64.encode(Sha.sha1(sb.toString().encodeToByteArray())).replace('+', '.').replace('/', '_').replace('=', '-')
    }

    /** 查不到光盘 ID 时按 TOC 模糊匹配：「首轨 末轨 结束 各轨起点」，用 + 连起来放进地址 */
    fun tocParam(t: CdToc): String {
        val la = t.lastAudio
        return (listOf(t.first, la, t.audioLeadout + CdToc.LEAD_IN) + (t.first..la).map { t.start(it) + CdToc.LEAD_IN }).joinToString("+")
    }
}
