package cc.catsuki.nekoplay

import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * 电脑版的 CD 读取：按系统选 Windows / Linux / macOS 的读法，读到的目录按光驱缓存，
 * 光驱里一直是同一张盘时不重复读目录（每几秒看一眼只问「有没有盘」，不让光驱转起来）。
 * 播放地址由 [CdServer] 在本机开出，读到哪儿取到哪儿。
 */
internal object DesktopCd : CdHost {
    private val os = System.getProperty("os.name").lowercase()
    private val win = "win" in os
    private val mac = "mac" in os
    private val cache = ConcurrentHashMap<String, CdDisc>()

    override fun drives(): List<String> = runCatching {
        when {
            win -> CdWin.drives()
            mac -> CdMac.drives()
            else -> CdLinux.drives()
        }
    }.getOrDefault(emptyList())

    override fun read(drive: String): CdDisc? {
        val present = when {
            win -> CdWin.present(drive)
            mac -> drive != CdMac.EMPTY && java.io.File(drive).isDirectory
            else -> CdLinux.present(drive)
        }
        if (!present) { cache.remove(drive); return null }
        cache[drive]?.let { return it }
        val d = when {
            win -> CdWin.read(drive)
            mac -> CdMac.read(drive)
            else -> CdLinux.read(drive)
        } ?: return null
        cache[drive] = d
        return d
    }

    override fun url(drive: String, track: Int): String? {
        val toc = cache[drive]?.toc ?: return null
        if (track !in toc.audio) return null
        val key = URLEncoder.encode(drive, "UTF-8").replace("%", "_") + "-" + track
        return CdServer.url(key) {
            val now = cache[drive]?.toc?.takeIf { it == toc } ?: return@url null
            when {
                win -> CdWin.pcm(drive, now.start(track), now.sectors(track))
                mac -> CdMac.pcm(drive, track)
                else -> CdLinux.pcm(drive, now.start(track), now.sectors(track))
            }
        }
    }

    override fun label(drive: String): String = if (mac) CdMac.label(drive) else drive

    override val canEject: Boolean get() = true

    override fun eject(drive: String): Boolean {
        cache.remove(drive)
        return when {
            win -> CdWin.eject(drive)
            mac -> CdMac.eject(drive)
            else -> CdLinux.eject(drive)
        }
    }
}
